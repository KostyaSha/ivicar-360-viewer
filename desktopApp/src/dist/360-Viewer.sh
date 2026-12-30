#!/bin/sh
set -eu

app_dir=$(CDPATH= cd -P "$(dirname "$0")" && pwd)
if [ ! -f "$app_dir/360-Viewer.jar" ] || [ ! -d "$app_dir/lib" ]; then
    echo "Extract the full 360 Viewer ZIP, including the lib folder." >&2
    exit 1
fi

java=java
if [ -n "${JAVA_HOME:-}" ] && [ -x "$JAVA_HOME/bin/java" ]; then
    java="$JAVA_HOME/bin/java"
fi
if ! command -v "$java" >/dev/null 2>&1; then
    echo "360 Viewer requires Java 21. Install a desktop JDK and set JAVA_HOME or PATH." >&2
    exit 1
fi
exec "$java" -jar "$app_dir/360-Viewer.jar" "$@"
