#!/usr/bin/env bash
# How the server copes right now: viewers, stream delay, memory, errors. For the owner, on the
# server (or on the Mac with COMPOSE_PROJECT_NAME=pulse); nothing of this is reachable from outside.
#   deploy/stats.sh            once
#   deploy/stats.sh watch      again every ten seconds, until Ctrl+C
set -euo pipefail
cd "$(dirname "$0")/.."

compose() { docker compose -f compose.prod.yaml "$@"; }
# the image has neither curl nor wget, so bash speaks HTTP itself, as its health check does
show() {
  compose exec -T backend bash -c 'exec 3<>/dev/tcp/127.0.0.1/8080 && printf "GET /actuator/pulse HTTP/1.0\r\nAccept: application/json\r\n\r\n" >&3 && cat <&3' \
    | tail -1 | python3 -c '
import json, sys
r = json.load(sys.stdin); s = r["stream"]; n = s["recent"]
age = "нет данных" if r["feedAgeMs"] is None else "%.1f с" % (r["feedAgeMs"] / 1000)
print("работает       %d мин" % r["upMinutes"])
print("смотрят сейчас %d из %d, больше всего было %d" % (s["watching"], s["limit"], s["peak"]))
print("не пустили     %d, отключили медленных %d" % (s["refused"], s["dropped"]))
print("задержка       в среднем %d мс, худшая %d мс (последние %d мин)" % (n["averageDelayMs"], n["maxDelayMs"], n["sinceMs"] // 60000))
print("отдаём         %d КБ/с до сжатия" % n["kilobytesPerSecond"])
print("запросов       %d, из них с ошибкой сервера %d" % (r["requests"], r["serverErrors"]))
print("память Java    %d из %d МБ" % (r["heapUsedMb"], r["heapMaxMb"]))
print("рынок          %d пар, данным %s" % (r["pairs"], age))'
  compose ps -q | xargs docker stats --no-stream --format '{{.Name}}: процессор {{.CPUPerc}}, память {{.MemUsage}}'
}
if [ "${1:-}" = watch ]; then
  while true; do clear; date '+%H:%M:%S'; show; sleep 10; done
fi
show
