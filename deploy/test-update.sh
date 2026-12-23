#!/usr/bin/env bash
# Tries what must not fail for the first time on the server: an update, an update that is broken
# and goes back by itself, a rollback by hand, a refused deploy without a dump, and a restore.
# Runs the real scripts and compose.prod.yaml in a copy of the committed checkout under its own
# project name, with a small stand-in for the backend and the site; the database is real.
#   deploy/test-update.sh
set -euo pipefail

root=$(cd "$(dirname "$0")/.." && pwd)
work=$(mktemp -d)
export COMPOSE_PROJECT_NAME=pulse-update-test
export PULSE_BACKUP_DIR=$work/backups PULSE_DEPLOY_WAIT=20
unset COMPOSE_FILE
backend=pulse-update-test-backend web=pulse-update-test-web
cleanup() {
  (cd "$work/pulse" && docker compose -f compose.prod.yaml down -v --remove-orphans) > /dev/null 2>&1 || true
  for image in $backend $web; do
    docker images "$image" --format '{{.Repository}}:{{.Tag}}' | xargs -r docker rmi -f > /dev/null 2>&1 || true
  done
  rm -rf "$work"
}
trap cleanup EXIT
fail() { echo "FAIL: $*"; tail -30 "$work/log"; exit 1; }

git -c safe.directory='*' clone -q "$root" "$work/pulse"
cd "$work/pulse"
git config user.name test
git config user.email test@example.com
cat > .env <<ENV
PULSE_DOMAIN=example.test
POSTGRES_PASSWORD=test
PULSE_HTTP_PORT=18088
PULSE_HTTPS_PORT=18443
PULSE_BACKEND_IMAGE=$backend
PULSE_WEB_IMAGE=$web
ENV
postgres=$(sed -n 's/^ *image: *\(postgres:.*\)/\1/p' compose.prod.yaml)
# a commit whose backend answers with its version, or with an error when it is broken
version() { # name, http status
  cat > backend/Dockerfile <<DOCKER
FROM $postgres
RUN printf '#!/bin/sh\nread -r line\nprintf "HTTP/1.0 $2\\\\r\\\\n\\\\r\\\\n$1"\n' > /reply && chmod +x /reply
ENTRYPOINT ["nc", "-lk", "-p", "8080", "-e", "/reply"]
DOCKER
  printf 'FROM %s\nENTRYPOINT ["nc", "-lk", "-p", "80", "-e", "cat"]\nLABEL version=%s\n' "$postgres" "$1" > web/Dockerfile
  git commit -qam "$1"
}
compose() { docker compose -f compose.prod.yaml "$@"; }
running() {
  compose exec -T backend bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080 && printf "GET / HTTP/1.0\r\n\r\n" >&3 && tail -1 <&3'
}
db() { compose exec -T postgres psql -U pulse -d "${2:-pulse}" -At -c "$1"; }
expect() { # what, wanted, got
  [ "$2" = "$3" ] || fail "$1: expected '$2', got '$3'"
  echo "ok: $1"
}

version one "200 OK"
deploy/update.sh > "$work/log" 2>&1 || fail "the first deploy"
expect "the first deploy starts" one "$(running)"
db "create table signal(id int); insert into signal select generate_series(1, 100)" > /dev/null

version two "200 OK"
deploy/update.sh > "$work/log" 2>&1 || fail "an update"
expect "an update replaces the version" two "$(running)"
expect "it dumped the database first" 1 "$(find "$PULSE_BACKUP_DIR" -name '*pre-deploy.dump' | wc -l)"

version broken "500 Broken"
if deploy/update.sh > "$work/log" 2>&1; then fail "a broken version was called a success"; fi
expect "a broken version is taken back by itself" two "$(running)"
expect "the data is still there" 100 "$(db "select count(*) from signal")"

version three "200 OK"
deploy/update.sh > "$work/log" 2>&1 || fail "an update after a failed one"
expect "the next update goes through" three "$(running)"
deploy/update.sh --rollback > "$work/log" 2>&1 || fail "a rollback by hand"
expect "a rollback by hand returns the version before" two "$(running)"
expect "only the needed images are kept" "latest rollback $(git rev-parse HEAD)" \
  "$(docker images $backend --format '{{.Tag}}' | sort -r | grep -v "$(git rev-parse HEAD)" | sort | xargs) $(git rev-parse HEAD)"

dump=$(find "$PULSE_BACKUP_DIR" -name '*pre-deploy.dump' | sort | tail -1)
db "delete from signal where id > 10" > /dev/null
deploy/restore.sh "$dump" > "$work/log" 2>&1 || fail "a restore"
expect "a restore brings the rows back" 100 "$(db "select count(*) from signal")"
kept=$(db "select datname from pg_database where datname like 'pulse_before_%'")
expect "the database from before it is kept" 10 "$(db "select count(*) from signal" "$kept")"
expect "the backend runs again" two "$(running)"
head -c "$(($(stat -c %s "$dump") / 2))" "$dump" > "$work/cut.dump"
if deploy/restore.sh "$work/cut.dump" > "$work/log" 2>&1; then fail "a cut dump was restored"; fi
expect "a cut dump changes nothing" 100 "$(db "select count(*) from signal")"
deploy/restore-check.sh "$dump" > "$work/log" 2>&1 || fail "the restore check"
echo "ok: the restore check passes"

compose stop postgres > /dev/null 2>&1
if deploy/backup.sh > "$work/log" 2>&1; then fail "no dump, yet backup.sh was satisfied"; fi
echo "ok: a stopped database is an error, not an empty backup"
echo "all checks passed"
