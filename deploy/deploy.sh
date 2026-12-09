#!/bin/sh
set -eu

mode=deploy
if [ "$#" -ge 2 ] && [ "$1" = "--staging-image-cleanup" ]; then
  mode=cleanup
  shift
  apply_cleanup=false
  if [ "$1" = "--apply" ]; then
    apply_cleanup=true
    shift
  fi
  if [ "$#" -eq 0 ]; then
    echo "Supply at least one explicit application image tag" >&2
    exit 2
  fi
elif [ "$#" -eq 1 ] && [ "$1" = "--rollback" ]; then
  mode=rollback
elif [ "$#" -ne 2 ]; then
  echo "Usage: $0 <backend-image> <frontend-image> | --rollback" >&2
  echo "       $0 --staging-image-cleanup [--apply] <image-tag>..." >&2
  exit 2
fi

deploy_dir=$(CDPATH= cd -- "$(dirname -- "$0")" && pwd)
cd "$deploy_dir"

if [ "${HR_AI_STAGING_DISK_POLICY:-}" = true ]; then
  # A kernel lock is released on exit, including when a deploy is interrupted.
  exec 9>>.staging-deploy.lock
  if ! flock -n 9; then
    echo "Cannot acquire staging deployment/cleanup lock; retry when staging is idle" >&2
    exit 1
  fi
elif [ "$mode" = cleanup ]; then
  echo "Image cleanup is staging-only; HR_AI_STAGING_DISK_POLICY=true is required" >&2
  exit 2
fi

if [ ! -r .env ]; then
  echo "Missing readable $deploy_dir/.env" >&2
  exit 1
fi

check_pull_space() {
  docker_root=$(docker info --format '{{.DockerRootDir}}')
  # Staging uses containerd's image store. Check both stores in case they
  # are on different filesystems. df -Pk reports available 1 KiB blocks.
  for store in "$docker_root" /var/lib/containerd; do
    stats=$(LC_ALL=C df -Pk -- "$store") || return 1
    available=$(printf '%s\n' "$stats" | awk 'NR == 2 { print $4 }')
    case "$available" in
      ''|*[!0-9]*) echo "Cannot determine free space for $store" >&2; return 1 ;;
    esac
    if [ "$available" -lt 4194304 ]; then
      echo "Staging pull blocked: $store has $available KiB available; need at least 4194304 KiB (4 GiB). See staging runbook." >&2
      return 1
    fi
  done
}

cleanup_images() {
  protected_refs=
  protected_ids=
  for manifest in .images.env .images.env.previous; do
    # These manifests are written by this script. Never source them as shell.
    refs=$(awk -F= '
      $1 == "BACKEND_IMAGE" && NF == 2 && $2 != "" { backend = $2; b++ }
      $1 == "FRONTEND_IMAGE" && NF == 2 && $2 != "" { frontend = $2; f++ }
      END { if (b != 1 || f != 1) exit 1; print backend; print frontend }
    ' "$manifest") || { echo "Cannot read both image references from $manifest" >&2; return 1; }
    for ref in $refs; do
      id=$(docker image inspect --format '{{.Id}}' "$ref") || return 1
      protected_refs="$protected_refs $ref"
      protected_ids="$protected_ids $id"
    done
  done
  containers=$(docker ps -aq) || return 1
  for container in $containers; do
    id=$(docker inspect --format '{{.Image}}' "$container") || return 1
    protected_ids="$protected_ids $id"
  done

  # Validate the entire batch before any deletion. Also protect aliases
  # that resolve to an image ID used by a container or rollback manifest.
  for ref do
    if ! printf '%s\n' "$ref" | grep -Eq '^ghcr\.io/nevgiu-ai/hr-ai/hr-ai-(backend|frontend):[0-9a-f]{40}$'; then
      echo "Not an immutable HR AI application image tag: $ref" >&2
      return 1
    fi
    id=$(docker image inspect --format '{{.Id}}' "$ref") || return 1
    case " $protected_refs " in *" $ref "*) echo "Protected manifest reference: $ref" >&2; return 1 ;; esac
    case " $protected_ids " in *" $id "*) echo "Protected image ID: $ref" >&2; return 1 ;; esac
  done

  if [ "$apply_cleanup" = false ]; then
    printf 'Would remove local image tag: %s\n' "$@"
    return
  fi
  # No --force, no parent pruning, and no container or volume operations.
  docker image rm --no-prune "$@" || return 1
  df -h /var/lib/containerd
}

if [ "$mode" = cleanup ]; then
  cleanup_images "$@"
  exit $?
fi

compose() {
  docker compose --env-file .env --env-file .images.env "$@"
}

rollback() {
  if [ ! -r .images.env.previous ]; then
    echo "No previous application image manifest is available for rollback" >&2
    return 1
  fi

  cp .images.env.previous .images.env.rollback
  chmod 600 .images.env.rollback
  mv .images.env.rollback .images.env

  if ! compose up -d --remove-orphans; then
    echo "Rollback startup failed; manual intervention is required" >&2
    return 1
  fi

  if wait_for_stack; then
    echo "Rollback completed" >&2
    compose ps
    return 0
  fi

  echo "Rollback health validation failed; manual intervention is required" >&2
  compose logs --tail 100 >&2 || true
  return 1
}

service_state() {
  container_id=$(compose ps -q "$1")
  if [ -z "$container_id" ]; then
    echo "missing"
    return
  fi

  docker inspect --format '{{if .State.Health}}{{.State.Health.Status}}{{else}}{{.State.Status}}{{end}}' "$container_id"
}

wait_for_stack() {
  attempts=36
  while [ "$attempts" -gt 0 ]; do
    db_state=$(service_state db)
    redis_state=$(service_state redis)
    backend_state=$(service_state backend)
    frontend_state=$(service_state frontend)
    caddy_state=$(service_state caddy)

    if [ "$db_state" = "healthy" ] \
      && [ "$redis_state" = "healthy" ] \
      && [ "$backend_state" = "healthy" ] \
      && [ "$frontend_state" = "healthy" ] \
      && [ "$caddy_state" = "running" ]; then
      return 0
    fi

    attempts=$((attempts - 1))
    sleep 5
  done

  return 1
}

if [ "$mode" = rollback ]; then
  rollback
  exit $?
fi

backend_image=$1
frontend_image=$2

if [ "${HR_AI_STAGING_DISK_POLICY:-}" = true ]; then
  check_pull_space
fi

if [ ! -r .images.env ]; then
  printf 'BACKEND_IMAGE=%s\nFRONTEND_IMAGE=%s\n' "$backend_image" "$frontend_image" > .images.env
  chmod 600 .images.env
fi

previous_backend_id=$(compose ps -q backend)
previous_frontend_id=$(compose ps -q frontend)
previous_backend=$(docker inspect --format '{{.Config.Image}}' "$previous_backend_id" 2>/dev/null || true)
previous_frontend=$(docker inspect --format '{{.Config.Image}}' "$previous_frontend_id" 2>/dev/null || true)

new_images=.images.env.new
printf 'BACKEND_IMAGE=%s\nFRONTEND_IMAGE=%s\n' "$backend_image" "$frontend_image" > "$new_images"
chmod 600 "$new_images"

docker compose --env-file .env --env-file "$new_images" config --quiet
docker pull "$backend_image"
docker pull "$frontend_image"

if [ -n "$previous_backend" ] && [ -n "$previous_frontend" ]; then
  printf 'BACKEND_IMAGE=%s\nFRONTEND_IMAGE=%s\n' "$previous_backend" "$previous_frontend" > .images.env.previous.new
  chmod 600 .images.env.previous.new
  mv .images.env.previous.new .images.env.previous
fi

mv "$new_images" .images.env

if ! compose up -d --remove-orphans; then
  echo "Deployment startup failed; attempting application rollback" >&2
  rollback || true
  exit 1
fi

if wait_for_stack; then
  compose ps
  exit 0
fi

echo "Deployment failed health validation; attempting application rollback" >&2
compose logs --tail 100 >&2 || true

rollback || true

exit 1
