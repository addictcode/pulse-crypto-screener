#!/usr/bin/env bash
# One-time setup of a fresh Ubuntu 24.04 server that is not Oracle's. From your machine:
#   ssh root@HOST 'bash -s' < deploy/server-setup.sh
# Everything is done by deploy/oracle/setup.sh, the same as there: Docker, firewall, keys-only SSH,
# automatic updates, swap, the pulse user, .env, and the nightly dump, weekly restore check and
# uptime ping in cron. This only fetches it, and does not start the stack: .env comes first.
set -euo pipefail

export REPO=${REPO:-https://github.com/addictcode/pulse-crypto-screener.git}
export BRANCH=${BRANCH:-main}
APP_DIR=/opt/pulse

export DEBIAN_FRONTEND=noninteractive
apt-get update -q
apt-get -y -q install git
if [ ! -d "$APP_DIR/.git" ]; then
  git clone --branch "$BRANCH" "$REPO" "$APP_DIR"
fi
# not from this script's own stdin: that is the rest of this file
PULSE_START=0 bash "$APP_DIR/deploy/oracle/setup.sh" < /dev/null

echo "Server ready. Set PULSE_DOMAIN (and the Telegram settings) in $APP_DIR/.env, then run deploy/deploy.sh pulse@HOST from your machine."
