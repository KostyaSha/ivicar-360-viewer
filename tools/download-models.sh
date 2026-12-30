#!/bin/sh
set -eu
cd "$(dirname "$0")/.."
case "${1:-}" in
    --list|--refresh) [ "$#" -eq 1 ] || exit 2 ;;
    ""|--help) echo "Usage: $0 --list | --refresh | ID [ID ...]"; exit 0 ;;
    *) for id in "$@"; do
        case "$id" in ''|*[!0-9]*) echo "Expected numeric catalog IDs" >&2; exit 2 ;; esac
    done ;;
esac
exec ./gradlew -q :desktopApp:downloadModels --args="$*"
