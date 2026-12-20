#!/usr/bin/env bash
# Install Hermes Watch on a Wear OS watch over wireless ADB and push the gateway config.
#
# Usage:
#   scripts/install-watch.sh [--pair HOST:PAIR_PORT] [--connect HOST:PORT] [--release] [--no-build]
#                            [--url URL] [--ticket-endpoint URL] [--model ID]
#
# The token is read from $HERMES_TOKEN, or prompted for without echo, so it never lands in shell history.
# Examples:
#   scripts/install-watch.sh --pair 192.168.1.50:37121 --connect 192.168.1.50:41235 \
#       --url https://hermes-api.example.ts.net
#   HERMES_TOKEN=... scripts/install-watch.sh --connect 192.168.1.50:41235 --url https://hermes-api.example.ts.net
set -euo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/../android" && pwd)"
PACKAGE="com.hermes.watch"
ACTION="com.hermes.watch.CONFIGURE"

PAIR=""
CONNECT=""
VARIANT="debug"
BUILD=1
URL=""
TICKET=""
MODEL=""

die() { echo "error: $*" >&2; exit 1; }

while [[ $# -gt 0 ]]; do
  case "$1" in
    --pair) PAIR="$2"; shift 2 ;;
    --connect) CONNECT="$2"; shift 2 ;;
    --release) VARIANT="release"; shift ;;
    --no-build) BUILD=0; shift ;;
    --url) URL="$2"; shift 2 ;;
    --ticket-endpoint) TICKET="$2"; shift 2 ;;
    --model) MODEL="$2"; shift 2 ;;
    -h|--help) sed -n '2,13p' "$0"; exit 0 ;;
    *) die "unknown argument: $1" ;;
  esac
done

if [[ -n "${ANDROID_HOME:-}" && -x "$ANDROID_HOME/platform-tools/adb" ]]; then
  ADB="$ANDROID_HOME/platform-tools/adb"
elif command -v adb >/dev/null 2>&1; then
  ADB="$(command -v adb)"
elif [[ -x "$HOME/Library/Android/sdk/platform-tools/adb" ]]; then
  ADB="$HOME/Library/Android/sdk/platform-tools/adb"
else
  die "adb not found. Install Android platform-tools or set ANDROID_HOME."
fi

# Quote a value for the remote /system/bin/sh that `adb shell` hands its arguments to.
remote_quote() { printf "'%s'" "$(printf '%s' "$1" | sed "s/'/'\\\\''/g")"; }

if [[ -n "$PAIR" ]]; then
  echo "Pairing with $PAIR. Enter the 6-digit code shown under Settings > Developer options > Wireless debugging > Pair new device."
  "$ADB" pair "$PAIR"
fi

if [[ -n "$CONNECT" ]]; then
  "$ADB" connect "$CONNECT"
  export ANDROID_SERIAL="$CONNECT"
fi

"$ADB" get-state >/dev/null 2>&1 || die "no device connected. Pass --connect HOST:PORT or set ANDROID_SERIAL."

if [[ "$VARIANT" == "release" ]]; then TASK="assembleRelease"; else TASK="assembleDebug"; fi
APK="$ROOT/app/build/outputs/apk/$VARIANT/app-$VARIANT.apk"

if [[ "$BUILD" -eq 1 ]]; then
  (cd "$ROOT" && ./gradlew "$TASK")
fi
[[ -f "$APK" ]] || die "APK not found at $APK"

echo "Installing $APK"
"$ADB" install -r -g "$APK"

if [[ -n "$URL" ]]; then
  TOKEN="${HERMES_TOKEN:-}"
  if [[ -z "$TOKEN" ]]; then
    read -r -s -p "Hermes API token (leave empty for none): " TOKEN
    echo
  fi
  CMD="am start -a $ACTION -n $PACKAGE/.ConfigureActivity --es url $(remote_quote "$URL")"
  [[ -n "$TOKEN" ]] && CMD+=" --es token $(remote_quote "$TOKEN")"
  [[ -n "$TICKET" ]] && CMD+=" --es ticket_endpoint $(remote_quote "$TICKET")"
  [[ -n "$MODEL" ]] && CMD+=" --es model $(remote_quote "$MODEL")"
  echo "Pushing gateway config for $URL"
  "$ADB" shell "$CMD" >/dev/null
fi

echo "Launching Hermes Watch"
"$ADB" shell monkey -p "$PACKAGE" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1 || true
echo "Done."
