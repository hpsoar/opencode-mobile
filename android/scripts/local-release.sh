#!/usr/bin/env bash
# Builds a release APK signed with the persistent local keystore so it installs over the
# OpenCode app already on the phone. The keystore and password live outside the repo:
# /Users/agent/opencode-mobile-signing (override with OPENCODE_SIGNING_DIR).
#
# Usage: scripts/local-release.sh [output.apk]
set -euo pipefail
REPO="$(cd "$(dirname "$0")/../.." && pwd)"
SIGNING_DIR="${OPENCODE_SIGNING_DIR:-$HOME/opencode-mobile-signing}"
if [ ! -x "$SIGNING_DIR/build-release.sh" ]; then
  echo "Missing $SIGNING_DIR/build-release.sh — the persistent signing directory is not there." >&2
  echo "See issue ODYS-657: it holds the keystore that signed the installed APKs." >&2
  exit 1
fi
exec "$SIGNING_DIR/build-release.sh" "$REPO" "$@"
