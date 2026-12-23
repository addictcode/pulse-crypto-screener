#!/usr/bin/env bash
# Brings the stack on the server to the version checked out here. Run from /opt/pulse after
# `git pull` (the CI deploy and deploy/deploy.sh do both):
#   deploy/update.sh              dump the database, start the new version, check that it answers
#   deploy/update.sh --rollback   go back to the version that ran before the last update
#
# A new version that does not answer within PULSE_DEPLOY_WAIT seconds (default 240) is replaced by
# the previous one, whose images are kept under the tag "rollback", and the deploy fails. The
# database is not touched by that: migrations only add to it, so the previous version runs on it.
# If data has to go back too, deploy/restore.sh takes the dump made here.
#
# With PULSE_BACKEND_IMAGE and PULSE_WEB_IMAGE in .env (ghcr.io/<owner>/pulse-backend and
# .../pulse-web) it pulls the images CI built for exactly this commit instead of building Java on
# the server's two cores. An image that is not there (CI still running, or the build failed) is
# built here instead, so the server never runs an older image under a newer checkout.
set -euo pipefail
cd "$(dirname "$0")/.."

compose() {
  docker compose -f compose.prod.yaml "$@"
}
setting() {
  { sed -n "s/^$1=//p" .env 2>/dev/null || true; } | tail -1
}

# what Compose calls the images when .env names none
backend_name=$(setting PULSE_BACKEND_IMAGE)
backend_name=${backend_name:-pulse-backend}
web_name=$(setting PULSE_WEB_IMAGE)
web_name=${web_name:-pulse-web}

# The backend's own API, not its health check: that one also needs the exchange, and an exchange
# that is down is no reason to refuse or undo a deploy.
answers() {
  # shellcheck disable=SC2016
  compose exec -T backend bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080 && printf "GET /api/status HTTP/1.0\r\n\r\n" >&3 && head -1 <&3 | grep -q " 200"' 2>/dev/null \
    && compose exec -T web nc -z 127.0.0.1 80 2>/dev/null
}
wait_for_answer() {
  local until=$((SECONDS + ${PULSE_DEPLOY_WAIT:-240}))
  while [ "$SECONDS" -lt "$until" ]; do
    answers && return
    sleep 3
  done
  return 1
}
roll_back() {
  docker image inspect "$backend_name:rollback" "$web_name:rollback" > /dev/null 2>&1 || {
    echo "there is no earlier version to go back to" >&2
    return 1
  }
  PULSE_IMAGE_TAG=rollback compose up -d --no-build
  # plain `docker compose` commands afterwards mean the version that runs
  docker tag "$backend_name:rollback" "$backend_name:latest"
  docker tag "$web_name:rollback" "$web_name:latest"
  wait_for_answer
}

if [ "${1:-}" = --rollback ]; then
  roll_back || { echo "the earlier version does not answer either: docker compose -f compose.prod.yaml logs backend" >&2; exit 1; }
  echo "back on the version before the last update; the next deploy starts the new one again"
  exit 0
fi

# a deploy may carry a migration: the database is dumped first, and without a dump nothing goes on
deploy/backup.sh pre-deploy

# only a version that works is worth going back to
previous=
if answers; then
  docker tag "$(docker inspect -f '{{.Image}}' "$(compose ps -q backend)")" "$backend_name:rollback"
  docker tag "$(docker inspect -f '{{.Image}}' "$(compose ps -q web)")" "$web_name:rollback"
  previous=1
elif docker image inspect "$backend_name:rollback" "$web_name:rollback" > /dev/null 2>&1; then
  previous=1
fi

backend_image=$(setting PULSE_BACKEND_IMAGE)
web_image=$(setting PULSE_WEB_IMAGE)
if [ -n "$backend_image" ] && [ -n "$web_image" ]; then
  PULSE_IMAGE_TAG=$(git rev-parse HEAD)
  export PULSE_IMAGE_TAG
  missing=()
  for service in backend web; do
    compose pull "$service" || missing+=("$service")
  done
  if [ ${#missing[@]} -gt 0 ]; then
    # only what is not there: a pulled image is not built again
    echo "no ready image of ${missing[*]} for $PULSE_IMAGE_TAG, building it here"
    compose build "${missing[@]}"
  fi
  compose up -d --no-build --remove-orphans
  # plain `docker compose` commands afterwards (no tag given) mean this same version
  docker tag "$backend_image:$PULSE_IMAGE_TAG" "$backend_image:latest"
  docker tag "$web_image:$PULSE_IMAGE_TAG" "$web_image:latest"
else
  compose up -d --build --remove-orphans
fi

if ! wait_for_answer; then
  echo "THE NEW VERSION DOES NOT ANSWER, its last lines:" >&2
  compose logs --tail 40 backend >&2 || true
  if [ -n "$previous" ]; then
    echo "going back to the previous version" >&2
    if roll_back; then
      echo "the previous version is running; the deploy failed" >&2
    else
      echo "the previous version does not answer either: the site is down" >&2
    fi
  fi
  exit 1
fi

if [ -n "$backend_image" ] && [ -n "$web_image" ]; then
  # earlier versions are not dangling, so prune would keep them all; the registry still has them
  for image in "$backend_image" "$web_image"; do
    old=$(docker images "$image" --format '{{.Tag}}' | grep -vxE "latest|rollback|$PULSE_IMAGE_TAG" || true)
    for tag in $old; do
      docker rmi "$image:$tag" > /dev/null || true
    done
  done
fi
docker image prune -f > /dev/null
compose ps
