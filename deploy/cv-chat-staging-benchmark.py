"""Opt-in staging HTTP benchmark using synthetic CV fixtures and Python's standard library."""

import argparse
from collections import Counter
from concurrent.futures import ThreadPoolExecutor
from http.cookiejar import CookieJar
import json
import math
import os
import socket
import sys
from time import perf_counter
from urllib.error import HTTPError, URLError
from urllib.request import HTTPCookieProcessor, HTTPRedirectHandler, Request, build_opener
from uuid import UUID

API = "https://staging-api.hr.nevgiuai.com/api"
CONVERSATIONS = "/chat/conversations"
OCR_QUESTION = "Was this CV processed with OCR?"


class NoRedirect(HTTPRedirectHandler):
    def redirect_request(self, *args, **kwargs):
        # Never forward credentials, CSRF headers, or fixture data to a different host.
        return None


class BenchmarkError(Exception):
    pass


class Session:
    def __init__(self):
        self.opener = build_opener(HTTPCookieProcessor(CookieJar()), NoRedirect())
        self.csrf = {}

    def request(self, method, path, body=None):
        headers = {"Accept": "application/json"}
        if method != "GET":
            headers.update(self.csrf)
        data = None
        if body is not None:
            headers["Content-Type"] = "application/json"
            data = json.dumps(body).encode()
        request = Request(API + path, data=data, headers=headers, method=method)
        with self.opener.open(request, timeout=75) as response:
            raw = response.read()
            return response.status, json.loads(raw) if raw else None

    def refresh_csrf(self):
        _, result = self.request("GET", "/auth/csrf")
        self.csrf = {"X-XSRF-TOKEN": result["token"]}


def percentile(values, fraction):
    """Nearest rank; a small sample's p99 is typically its maximum."""
    return sorted(values)[math.ceil(len(values) * fraction) - 1] if values else None


def measure(session, conversation_id, question, expected_kind):
    started = perf_counter()
    try:
        status, response = session.request("POST", f"{CONVERSATIONS}/{conversation_id}/messages",
                                           {"message": question})
        outcome = "ok" if status == 200 and response["kind"] == expected_kind else "unexpected_reply"
    except HTTPError as error:
        outcome = f"http_{error.code}"
        error.close()
    except (TimeoutError, socket.timeout):
        outcome = "client_timeout"
    except URLError as error:
        outcome = "client_timeout" if isinstance(error.reason, TimeoutError) else "transport_error"
    except (ValueError, KeyError, TypeError):
        outcome = "unexpected_reply"
    return outcome, (perf_counter() - started) * 1000


def run_phase(session, candidate_id, question, kind, sample_count, concurrency):
    outcomes = Counter()
    successful_ms = []
    elapsed = 0.0
    with ThreadPoolExecutor(max_workers=concurrency) as pool:
        for offset in range(0, sample_count, concurrency):
            ids = []
            try:
                # Fresh conversations keep the evidence input independent of the previous samples.
                for _ in range(min(concurrency, sample_count - offset)):
                    status, response = session.request("POST", CONVERSATIONS, {"candidateIds": [candidate_id]})
                    if status != 201:
                        raise BenchmarkError("Conversation setup did not return HTTP 201.")
                    ids.append(str(UUID(response["id"])))
                started = perf_counter()
                pending = [pool.submit(measure, session, cid, question, kind) for cid in ids]
                for future in pending:
                    outcome, ms = future.result()
                    outcomes[outcome] += 1
                    if outcome == "ok":
                        successful_ms.append(ms)
                elapsed += perf_counter() - started
            finally:
                cleanup_failures = 0
                for cid in ids:
                    try:
                        session.request("DELETE", f"{CONVERSATIONS}/{cid}")
                    except (OSError, ValueError):
                        cleanup_failures += 1
                if cleanup_failures:
                    raise BenchmarkError("Conversation cleanup failed; check the dedicated account's recent chats.")
            # Avoid amplifying an unhealthy response or provider/rate-limit error. Do not retry paid requests.
            if sum(outcomes.values()) != outcomes["ok"]:
                break
    attempted = sum(outcomes.values())
    print(json.dumps({
        "concurrency": concurrency, "planned": sample_count, "attempted": attempted,
        "outcomes": dict(outcomes), "successful_requests_per_second": round(outcomes["ok"] / elapsed, 3),
        **{f"p{int(p * 100)}_ms": round(percentile(successful_ms, p), 1) if successful_ms else None
           for p in (0.5, 0.95, 0.99)},
    }), flush=True)
    return outcomes["ok"] == sample_count


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--candidate-id", type=int, required=True, help="Synthetic staging candidate ID")
    parser.add_argument("--mode", choices=("ocr", "grounded"), default="ocr")
    parser.add_argument("--samples", type=int, default=20, help="Requests per phase (1–40)")
    parser.add_argument("--concurrency", type=int, choices=(2, 3, 4), default=2)
    parser.add_argument("--confirm-synthetic-staging", action="store_true", required=True)
    args = parser.parse_args()
    if args.candidate_id < 1 or not 1 <= args.samples <= 40:
        parser.error("use a positive candidate ID and 1–40 samples per phase")

    email = os.environ.get("BDD_RECRUITER_EMAIL")
    password = os.environ.get("BDD_RECRUITER_PASSWORD")
    question = OCR_QUESTION if args.mode == "ocr" else os.environ.get("BDD_CANDIDATE_QUESTION")
    if not all((email, password, question)):
        parser.error("set the staging recruiter credentials and, for grounded mode, BDD_CANDIDATE_QUESTION")
    kind = "TOOL_STATUS" if args.mode == "ocr" else "ANSWER"
    session = Session()
    authenticated = False
    try:
        session.refresh_csrf()
        session.request("POST", "/auth/login", {"email": email, "password": password})
        authenticated = True
        session.refresh_csrf()
        _, identity = session.request("GET", "/auth/me")
        if "RECRUITER" not in identity["roles"]:
            raise BenchmarkError("Use a dedicated staging recruiter account.")
        print(json.dumps({"mode": args.mode, "expected_kind": kind}), flush=True)
        for concurrency in (1, args.concurrency):
            if not run_phase(session, args.candidate_id, question, kind, args.samples, concurrency):
                return 1
        return 0
    except HTTPError as error:
        print(f"Benchmark stopped: setup returned HTTP {error.code}.", file=sys.stderr)
        error.close()
        return 1
    except BenchmarkError as error:
        print(f"Benchmark stopped: {error}", file=sys.stderr)
        return 1
    except (OSError, ValueError, KeyError, TypeError):
        print("Benchmark stopped: staging request or setup response was invalid.", file=sys.stderr)
        return 1
    finally:
        if authenticated:
            try:
                session.request("POST", "/auth/logout")
            except (OSError, ValueError):
                print("Staging logout failed.", file=sys.stderr)


if __name__ == "__main__":
    sys.exit(main())
