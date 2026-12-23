#!/usr/bin/env bash
# Puts a dump back as the database of the stack in this checkout.
#   deploy/restore.sh file.dump
# The dump is restored next to the live database first and its rows compared with the counts
# deploy/backup.sh wrote; only then the backend is stopped for a moment and the two change places.
# The database that was there is kept under another name, so nothing is lost by a wrong dump.
# Same compose settings as deploy/backup.sh (COMPOSE_PROJECT_NAME, COMPOSE_FILE on the Mac).
set -euo pipefail

dump=${1:?usage: deploy/restore.sh file.dump}
[ -f "$dump" ] || { echo "no such file: $dump" >&2; exit 1; }
dump=$(cd "$(dirname "$dump")" && pwd)/$(basename "$dump")
cd "$(dirname "$0")/.."
compose() {
  if [ -n "${COMPOSE_FILE:-}" ]; then
    docker compose "$@"
  else
    docker compose -f compose.prod.yaml "$@"
  fi
}
sql() { # database, statement; stdin stays with the caller
  compose exec -T postgres psql -U pulse -d "$1" -v ON_ERROR_STOP=1 -At -c "$2" < /dev/null
}

if [ -z "$(compose ps -q --status running postgres)" ]; then
  echo "postgres is not running; start it: docker compose -f compose.prod.yaml up -d --wait postgres" >&2
  exit 1
fi
aside=pulse_restoring
kept=pulse_before_$(date -u +%Y%m%d_%H%M%S)
stopped=
cleanup() {
  status=$?
  if [ "$status" -ne 0 ]; then
    sql postgres "drop database if exists $aside" > /dev/null 2>&1 || true
    [ -z "$stopped" ] || compose start backend > /dev/null 2>&1 || true
    echo "NOT RESTORED" >&2
  fi
}
trap cleanup EXIT

echo "restoring $dump next to the live database"
sql postgres "drop database if exists $aside" > /dev/null
sql postgres "create database $aside" > /dev/null
compose exec -T postgres pg_restore -U pulse -d "$aside" --no-owner --no-privileges --exit-on-error < "$dump"

if [ -f "$dump.counts" ]; then
  while read -r table expected; do
    [ -n "$table" ] || continue
    got=$(sql "$aside" "select count(*) from \"$table\"" 2>/dev/null || echo 0)
    if [ "$got" -lt "$expected" ]; then
      echo "$table: $got rows restored, $expected at the time of the dump" >&2
      exit 1
    fi
  done < "$dump.counts"
fi
echo "signals in it: $(sql "$aside" "select count(*) from signal")"

if [ -n "$(compose ps -q --status running backend)" ]; then
  stopped=1
  compose stop backend
fi
# both renames or none
compose exec -T postgres psql -U pulse -d postgres -v ON_ERROR_STOP=1 -q <<SQL
select pg_terminate_backend(pid) from pg_stat_activity where datname in ('pulse', '$aside') \g /dev/null
begin;
alter database pulse rename to $kept;
alter database $aside rename to pulse;
commit;
SQL
if [ -n "$stopped" ]; then
  compose start backend
fi
echo "restored. The database from before is kept as $kept; once all is well:"
echo "  docker compose -f compose.prod.yaml exec postgres dropdb -U pulse $kept"
