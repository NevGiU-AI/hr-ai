import { AsyncPipe, DatePipe, DecimalPipe, DOCUMENT, PercentPipe } from '@angular/common';
import { HttpClient } from '@angular/common/http';
import { Component, inject } from '@angular/core';
import { RouterLink } from '@angular/router';
import {
  BehaviorSubject, Subject, catchError, distinctUntilChanged, exhaustMap, fromEvent, map, merge,
  of, scan, startWith, switchMap, timeout, timer,
} from 'rxjs';
import { environment } from '../../../environments/environments';
import { CvIngestionService } from '../cv-ingestion/services/cv-ingestion.service';

type Group = 'CANDIDATE' | 'PAIR';
interface Summary {
  approvedJobs: number;
  candidateRecords: number;
  candidatesWithCurrentEvaluation: number;
  currentCandidateJobPairs: number;
}
interface SummaryState {
  data: Summary | null;
  failed: boolean;
  updatedAt: number | null;
}
const INITIAL_SUMMARY: SummaryState = { data: null, failed: false, updatedAt: null };
const REFRESH_MS = 30_000;
const STALE_MS = 60_000;
interface EvaluationPage {
  total: number;
  page: number;
  size: number;
  items: {
    candidateId: number; jobId: number; evaluationId: number;
    candidateName?: string | null; jobTitle?: string | null; evaluatedAt?: string | null;
  }[];
}
interface CoveragePage {
  total: number;
  page: number;
  size: number;
  items: { candidateId: number; candidateName: string | null }[];
}
interface JobActivity {
  jobId: number;
  jobTitle: string | null;
  evaluatedCandidates: number;
}

@Component({
  selector: 'app-dashboard',
  standalone: true,
  imports: [AsyncPipe, DatePipe, DecimalPipe, PercentPipe, RouterLink],
  templateUrl: './dashboard.component.html',
  styleUrl: './dashboard.component.scss',
})
export class DashboardComponent {
  private readonly http = inject(HttpClient);
  private readonly document = inject(DOCUMENT);
  private readonly base = `${environment.apiUrl}/dashboard`;
  // Keep the current selection for new subscribers and drill-down clicks. Manual refresh is an event,
  // not state: replaying a previous click would trigger a request in a newly selected job scope.
  private readonly filter = new BehaviorSubject('');
  private readonly refreshRequests = new Subject<void>();
  private readonly automaticRefresh = fromEvent(this.document, 'visibilitychange').pipe(
    startWith(null),
    map(() => !this.document.hidden),
    distinctUntilChanged(),
    // Hide stops future automatic ticks, not an already-started HTTP request. Return starts a new
    // polling cycle immediately; the request guard below still applies if a refresh is in flight.
    switchMap(visible => visible ? timer(0, REFRESH_MS) : of()),
  );
  private readonly drillDown = new BehaviorSubject<{ group: Group; jobId: string; page: number } | null>(null);
  private readonly coverageSelection = new BehaviorSubject<{ jobId: string; page: number } | null>(null);
  readonly coverage$ = this.coverageSelection.pipe(switchMap(selection => {
    if (!selection) return of(null);
    return this.http.get<CoveragePage>(`${this.base}/unevaluated-candidates`, { params: selection }).pipe(
      map(data => ({ data, failed: false })),
      catchError(() => of({ data: null, failed: true })),
      startWith({ data: null, failed: false }),
    );
  }));
  readonly jobs$ = inject(CvIngestionService).getJobs().pipe(catchError(() => of(null)));

  showJobActivity = false;
  // Load on demand, independently of summary polling and the selected job filter.
  readonly jobActivity$ = this.http.get<JobActivity[]>(`${this.base}/job-activity`).pipe(
    timeout(15_000),
    map(items => ({ items, max: Math.max(1, ...items.map(item => item.evaluatedCandidates)), failed: false })),
    catchError(() => of({ items: [], max: 1, failed: true })),
  );

  // Reset the snapshot on filter changes so an old job's counts are never shown as the new job's.
  readonly summary$ = this.filter.pipe(switchMap(jobId =>
    merge(this.automaticRefresh, this.refreshRequests).pipe(
      // Repeated refreshes do not queue or overlap; switchMap above still cancels when the job changes.
      exhaustMap(() => this.http.get<Summary>(`${this.base}/summary`, { params: jobId ? { jobId } : {} }).pipe(
        timeout(15_000),
        map(data => ({ data, failed: false, updatedAt: Date.now() } satisfies SummaryState)),
        catchError(() => of({ ...INITIAL_SUMMARY, failed: true })),
      )),
      // Retain both the prior counts and their success timestamp on error. Marking failure must not
      // make the same snapshot look fresh, and a first-load error must not look like zero counts.
      scan((previous: SummaryState, next: SummaryState) => next.failed ? { ...previous, failed: true } : next,
        INITIAL_SUMMARY),
      startWith(INITIAL_SUMMARY),
      // Staleness can change even if no request completes (for example while the tab is hidden).
      switchMap(state => {
        const remaining = state.updatedAt === null ? null : STALE_MS - (Date.now() - state.updatedAt);
        if (remaining === null || remaining <= 0) return of({ ...state, stale: remaining !== null });
        return timer(remaining).pipe(map(() => ({ ...state, stale: true })), startWith({ ...state, stale: false }));
      }),
    ),
  ));

  refresh(): void {
    this.refreshRequests.next();
  }

  readonly evaluations$ = this.drillDown.pipe(switchMap(selection => {
    if (!selection) return of(null);
    const { group, jobId, page } = selection;
    const params: Record<string, string | number> = { groupBy: group, page };
    if (jobId) params['jobId'] = jobId;
    return this.http.get<EvaluationPage>(`${this.base}/evaluations`, { params }).pipe(
      map(data => ({ group, data, failed: false })),
      catchError(() => of({ group, data: null, failed: true })),
      startWith({ group, data: null, failed: false }),
    );
  }));

  setJob(jobId: string): void {
    this.coverageSelection.next(null);
    this.drillDown.next(null);
    this.filter.next(jobId);
  }

  openEvaluations(group: Group): void {
    this.coverageSelection.next(null);
    this.drillDown.next({ group, jobId: this.filter.value, page: 0 });
  }

  openCoverage(page = 0): void {
    const jobId = this.filter.value;
    if (!jobId || page < 0) return;
    this.drillDown.next(null);
    this.coverageSelection.next({ jobId, page });
  }

  closeCoverage(): void {
    this.coverageSelection.next(null);
  }

  changePage(page: number): void {
    const selection = this.drillDown.value;
    if (selection && page >= 0) this.drillDown.next({ ...selection, page });
  }

  closeEvaluations(): void {
    // The results are inline, not modal. This removes the panel without explicitly moving focus.
    this.drillDown.next(null);
  }
}
