#!/usr/bin/env bash
# Prints the journal of the background search for income from Asanee Next on a connected iPhone: when it looked, what it
# found, and what iOS did with the notice. Only for a build installed by device.sh. The copy of the ledger is deleted
# afterwards.
# Usage: journal.sh [device UDID]   (default: the first connected physical device)
set -euo pipefail
DEVICE=${1:-$(xcrun devicectl list devices 2>/dev/null | awk '/physical/ && $0 !~ /unavailable/ { for (i = 1; i <= NF; i++) if ($i ~ /^[0-9A-F]{8}-[0-9A-F]{16}$/) { print $i; exit } }')}
[ -n "$DEVICE" ] || { echo "journal.sh: no connected device. Plug in the phone and unlock it." >&2; exit 1; }
COPY=$(mktemp -d); trap 'rm -rf "$COPY"' EXIT
# The newest lines may still be in the -wal file. Without one there is nothing to fetch.
for f in asanee.db asanee.db-wal; do
  xcrun devicectl device copy from --device "$DEVICE" --domain-type appDataContainer --domain-identifier com.krittakrub.asanee.dev \
    --source "Library/Application Support/$f" --destination "$COPY/$f" >"$COPY/log" 2>&1 || [ "$f" = asanee.db-wal ] || { cat "$COPY/log" >&2; exit 1; }
done
sqlite3 "$COPY/asanee.db" "SELECT datetime(at, 'unixepoch', 'localtime') || '  ' || what FROM journal ORDER BY id"
