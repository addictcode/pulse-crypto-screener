#!/usr/bin/env bash
# Runs Pulse on this machine behind a Cloudflare quick tunnel and prints the public address.
#   deploy/home.sh           start or update, then show the address
#   deploy/home.sh deploy    update to the committed version: dump the database, build, restart
#   deploy/home.sh url       only show the current address
#   deploy/home.sh publish   point the permanent link (GitHub Pages) at the current address
#   deploy/home.sh publish https://NAME.duckdns.org   point it at the server after the move
#                            (a domain of your own: name it in OWN_DOMAIN in index.html first)
#   deploy/home.sh watch     keep it online: restart a dead tunnel and republish, until Ctrl+C
#   deploy/home.sh autostart      run watch by itself whenever this user is logged in (macOS)
#   deploy/home.sh autostart-off  undo that
#   deploy/home.sh check     restore the newest dump in a throwaway container and compare the rows
#   deploy/home.sh stop      stop everything (data stays in Docker volumes)
set -euo pipefail
cd "$(dirname "$0")/.."

# The quick tunnel gets a new random address every time it restarts. The permanent link is a
# GitHub Pages page (index.html in the repository root) that reads the current address from
# url.txt on this branch and forwards the visitor there.
LIVE_BRANCH=live
AGENT=dev.pulse.home

compose() {
  docker compose -p pulse -f compose.prod.yaml -f compose.tunnel.yaml "$@"
}

url() {
  # cloudflared also logs its own API, https://api.trycloudflare.com, when a request to it fails:
  # that is not the site's address
  for _ in $(seq 1 30); do
    found=$(compose logs tunnel 2>/dev/null | grep -o 'https://[a-z0-9-]*\.trycloudflare\.com' | grep -v '^https://api\.' | tail -1 || true)
    if [ -n "$found" ]; then
      echo "$found"
      return
    fi
    sleep 2
  done
  echo "tunnel address not found yet; check: docker compose -p pulse logs tunnel" >&2
  return 1
}

# True when the public address answers with Pulse's own API.
alive() {
  curl -fsS -m 10 -o /dev/null "$1/api/status" 2>/dev/null
}

# Uptime monitoring that survives a changing address: a check on healthchecks.io (free) expects a
# ping every minute and alerts by mail or Telegram once they stop, whatever the reason (the Mac
# asleep, Docker down, the tunnel dead). Put its ping URL in .env as PULSE_HEARTBEAT_URL.
heartbeat() {
  local url
  url=$(grep -E '^PULSE_HEARTBEAT_URL=' .env 2>/dev/null | cut -d= -f2- || true)
  [ -n "$url" ] && curl -fsS -m 10 -o /dev/null "$url" 2>/dev/null || true
}

publish() {
  local address=$1 repo sha rule page own
  # The page on GitHub Pages follows only the addresses its own check lets through; anything else
  # would quietly send people to the demo. The rule is read from the page, so a domain of your own
  # is named in one place, OWN_DOMAIN in index.html, and has to be on main before it is published.
  page=$(git show origin/main:index.html)
  own=$(sed -nE "s#^ *const OWN_DOMAIN = '([a-z0-9.-]*)';.*#\\1#p" <<< "$page")
  rule=$(sed -nE 's#.*!/(\^https:.*\$)/\.test\(address\).*#\1#p' <<< "$page" | sed 's#\\/#/#g')
  if [ -z "$rule" ]; then
    echo "the address check in index.html (origin/main) was not found, not published" >&2
    return 1
  fi
  if [ -n "$own" ] && [ "$address" = "https://$own" ]; then
    : # the owner's domain, named exactly
  elif ! [[ "$address" =~ $rule ]] || [[ "$address" == https://api.trycloudflare.com ]]; then
    echo "not an address the permanent link follows: $address" >&2
    echo "index.html on main allows: $rule" >&2
    echo "for a domain of your own, put it in OWN_DOMAIN there, merge, git fetch, and publish again" >&2
    return 1
  fi
  if ! command -v gh >/dev/null || ! repo=$(gh repo view --json nameWithOwner -q .nameWithOwner 2>/dev/null); then
    echo "publish needs the GitHub CLI, signed in, inside the repository (gh auth login)" >&2
    return 1
  fi
  if ! gh api "repos/$repo/branches/$LIVE_BRANCH" >/dev/null 2>&1; then
    gh api -X POST "repos/$repo/git/refs" -f ref="refs/heads/$LIVE_BRANCH" -f sha="$(git rev-parse origin/main)" >/dev/null
  fi
  sha=$(gh api "repos/$repo/contents/url.txt?ref=$LIVE_BRANCH" -q .sha 2>/dev/null || true)
  gh api -X PUT "repos/$repo/contents/url.txt" \
    -f message="Pulse is at $address" \
    -f branch="$LIVE_BRANCH" \
    -f content="$(printf '%s' "$address" | base64)" \
    ${sha:+-f sha="$sha"} >/dev/null
  echo "published: https://${repo%%/*}.github.io/${repo##*/}/ now opens $address"
}

case "${1:-up}" in
  url) url ;;
  stop) compose down ;;
  publish) publish "${2:-$(url)}" ;;
  watch)
    current=$(url)
    failures=0
    if alive "$current"; then
      publish "$current" || true
    else
      # after a night asleep the old tunnel is gone: do not wait three minutes to notice
      echo "$current does not answer, the tunnel will be restarted"
      failures=2
    fi
    echo "watching $current (the link opens the demo while this machine sleeps)"
    while sleep 60; do
      if alive "$current"; then
        failures=0
        heartbeat
        continue
      fi
      failures=$((failures + 1))
      [ "$failures" -lt 3 ] && continue
      echo "$(date '+%H:%M:%S') $current stopped answering, restarting the tunnel"
      compose up -d --force-recreate tunnel >/dev/null 2>&1 || true
      sleep 10
      if next=$(url) && [ "$next" != "$current" ]; then
        current=$next
        publish "$current" || true
      fi
      failures=0
    done
    ;;
  up)
    if [ ! -f .env ]; then
      cat > .env <<ENV
# home hosting through a Cloudflare quick tunnel (see deploy/home.sh)
PULSE_DOMAIN=localhost
PULSE_SITE_ADDRESS=:80
PULSE_HTTP_PORT=8088
PULSE_HTTPS_PORT=8443
# the tunnel address changes on restart, so accept any trycloudflare.com origin
PULSE_PUBLIC_ORIGIN=https://*.trycloudflare.com,http://localhost:8088
POSTGRES_PASSWORD=$(openssl rand -hex 24)
PULSE_TELEGRAM_ENABLED=false
PULSE_TELEGRAM_TOKEN=
PULSE_TELEGRAM_OWNER_CHAT_ID=
ENV
      chmod 600 .env
      echo "created .env"
    fi
    compose up -d --build --remove-orphans
    address=$(url)
    # a tunnel that has been up for days may have lost its address on Cloudflare's side
    if ! alive "$address"; then
      sleep 15
      if ! alive "$address"; then
        compose up -d --force-recreate tunnel
        sleep 8
        address=$(url)
      fi
    fi
    echo "Pulse is at: $address"
    echo "Permanent link: deploy/home.sh publish (once), or deploy/home.sh watch to keep it current"
    ;;
  deploy)
    # What a deploy by hand must do, in one go: the database dumped before a new version can
    # migrate it, and images built from the commit, so half-edited files never reach the site.
    if [ -n "$(git status --porcelain -- backend web)" ]; then
      echo "note: uncommitted changes in backend/ or web/ are not deployed, the images come from $(git rev-parse --short HEAD)"
    fi
    compose up -d postgres
    for _ in $(seq 1 30); do
      [ "$(docker inspect -f '{{.State.Health.Status}}' "$(compose ps -q postgres)" 2>/dev/null)" = healthy ] && break
      sleep 2
    done
    COMPOSE_PROJECT_NAME=pulse COMPOSE_FILE=compose.prod.yaml:compose.tunnel.yaml \
      PULSE_BACKUP_DIR="$HOME/Backups/pulse" PULSE_BACKUP_DAYS=60 deploy/backup.sh pre-deploy
    git archive HEAD:backend | docker build -t pulse-backend:latest -
    git archive HEAD:web | docker build -t pulse-web:latest -
    compose up -d --no-build --remove-orphans
    # healthy means the market feed is alive (MarketHealthIndicator); give the first start time
    state=starting
    for _ in $(seq 1 60); do
      state=$(docker inspect -f '{{.State.Health.Status}}' "$(compose ps -q backend)" 2>/dev/null || echo missing)
      [ "$state" = healthy ] && break
      sleep 5
    done
    echo "backend: $state"
    compose logs --since 10m backend 2>/dev/null | grep -iE 'liquibase.*(error|fail)|changeset.*fail' || echo "Liquibase: no errors"
    curl -fsS -m 10 -o /dev/null http://localhost:8088/api/status && echo "site: answers on http://localhost:8088"
    echo "Pulse is at: $(url)"
    [ "$state" = healthy ]
    ;;
  check)
    # a backup nobody restored is not a backup: the newest dump of ~/Backups/pulse, restored aside
    PULSE_BACKUP_DIR="$HOME/Backups/pulse" deploy/restore-check.sh
    ;;
  autostart)
    # A LaunchAgent of the logged-in user: it has the keychain (for the GitHub CLI) and starts
    # again by itself if Docker was not up yet or the network was down.
    plist="$HOME/Library/LaunchAgents/$AGENT.plist"
    mkdir -p "$HOME/Library/LaunchAgents" "$HOME/Library/Logs"
    cat > "$plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>Label</key><string>$AGENT</string>
  <key>ProgramArguments</key><array><string>/bin/bash</string><string>$PWD/deploy/home.sh</string><string>watch</string></array>
  <key>EnvironmentVariables</key><dict><key>PATH</key><string>/usr/local/bin:/opt/homebrew/bin:/usr/bin:/bin:/usr/sbin:/sbin</string></dict>
  <key>RunAtLoad</key><true/>
  <key>KeepAlive</key><true/>
  <key>ThrottleInterval</key><integer>60</integer>
  <key>StandardOutPath</key><string>$HOME/Library/Logs/pulse-home.log</string>
  <key>StandardErrorPath</key><string>$HOME/Library/Logs/pulse-home.log</string>
</dict></plist>
PLIST
    launchctl bootout "gui/$(id -u)/$AGENT" 2>/dev/null || true
    launchctl bootstrap "gui/$(id -u)" "$plist"
    echo "watch now starts by itself; log: ~/Library/Logs/pulse-home.log; undo: deploy/home.sh autostart-off"
    ;;
  autostart-off)
    launchctl bootout "gui/$(id -u)/$AGENT" 2>/dev/null || true
    rm -f "$HOME/Library/LaunchAgents/$AGENT.plist"
    echo "autostart removed"
    ;;
  *) echo "usage: deploy/home.sh [up|deploy|url|publish|watch|autostart|autostart-off|check|stop]" >&2; exit 2 ;;
esac
