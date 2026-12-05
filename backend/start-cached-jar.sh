#!/bin/sh
set -eu

delta=$(dirname "$0")
stage=$(mktemp -d "${TMPDIR:-/tmp}/academic-release.XXXXXX")
read -r start length < "$delta/range"
cat "$delta/prefix" > "$stage/app.jar"
tail -c "+$start" "$delta/../app.jar" | head -c "$length" >> "$stage/app.jar"
cat "$delta/suffix" >> "$stage/app.jar"
(cd "$stage" && sha256sum -c "$delta/app.jar.sha256")
exec java -jar "$stage/app.jar" "$@"
