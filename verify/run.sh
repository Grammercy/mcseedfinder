#!/usr/bin/env bash
set -euo pipefail
here=$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)
CACHE=${MCSEEDFINDER_CACHE:-$HOME/.cache/mcseedfinder}
lib=$CACHE/java/META-INF
[[ -f $lib/classpath-joined ]] || { echo "run $here/bootstrap.sh first" >&2; exit 1; }
java -version 2>&1 | grep -q 'version "2[5-9]' || { echo "need JDK 25+" >&2; exit 1; }
classpath=$(tr ';' '\n' < "$lib/classpath-joined" | sed "s|^|$lib/|" | paste -sd:)
case "${1:-}" in
  film-seeds|film-maps|surface|surface-maps|save|reopen|filled-maps|gallery) export SURVEY_PARENT="$PPID"; class=SurfaceSurvey ;;
  *) class=TerrainMask ;;
esac
src=$here/src/$class.java
hash=$(sha256sum "$src" | cut -d' ' -f1)
build=$CACHE/verify/$class-$hash
if [[ ! -f $build/$class.class ]]; then
  mkdir -p "$CACHE/verify"
  tmp=$(mktemp -d "$CACHE/verify/build.XXXXXX")
  trap 'rm -rf "$tmp"' EXIT
  javac -cp "$classpath" -d "$tmp" "$src"
  mv -T "$tmp" "$build" 2>/dev/null || [[ -f $build/$class.class ]]
  rm -rf "$tmp"
  trap - EXIT
fi
exec java ${JAVA_OPTS:-} --sun-misc-unsafe-memory-access=allow --enable-native-access=ALL-UNNAMED \
  -Dlog4j2.configurationFile="$here/log4j2.xml" -cp "$classpath:$build" "$class" "$@"
