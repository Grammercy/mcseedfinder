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
  draw-tables) class=DrawTables; tables=${2:-$CACHE/draw-tables}; tables=${tables%/}; mkdir -p "$(dirname "$tables")"
    if [[ -n $(ls -A "$tables" 2>/dev/null) && ! -f $tables/state_turns.bin ]]; then
      echo "$tables holds other files. Choose a new folder." >&2; exit 1
    fi ;;
  *) class=TerrainMask ;;
esac
src=("$here/src/$class.java")
[[ $class != DrawTables ]] || src+=("$here/src/DrawStructures.java")
hash=$(cat "${src[@]}" "$here/src/OpenClass.java" | sha256sum | cut -d' ' -f1)
build=$CACHE/verify/$class-$hash
if [[ ! -f $build/$class.jar ]]; then
  mkdir -p "$CACHE/verify"
  tmp=$(mktemp -d "$CACHE/verify/build.XXXXXX")
  trap 'rm -rf "$tmp"' EXIT
  mkdir "$tmp/classes"
  java "$here/src/OpenClass.java" "$lib"/versions/*/server-*.jar \
    net.minecraft.world.level.levelgen.NoiseBasedChunkGenerator "$tmp/server.jar"
  javac -nowarn -cp "$tmp/server.jar:$classpath" -d "$tmp/classes" "${src[@]}"
  jar --create --file "$tmp/$class.jar" -C "$tmp/classes" .
  rm -rf "$tmp/classes"
  mv -T "$tmp" "$build" 2>/dev/null || [[ -f $build/$class.jar ]]
  rm -rf "$tmp"
  trap - EXIT
fi
if [[ $class == DrawTables ]]; then
  # Write beside the target, then swap it in, so a failed run leaves no half-written tables.
  rm -rf "$tables.new"
  for class in DrawTables DrawStructures; do
    java --sun-misc-unsafe-memory-access=allow -Dlog4j2.configurationFile="$here/log4j2.xml" \
      -cp "$build/DrawTables.jar:$build/server.jar:$classpath" "$class" "$lib"/versions/*/server-*.jar "$tables.new"
  done
  rm -rf "$tables"
  mv "$tables.new" "$tables"
  echo "Tables written to $tables"
  exit
fi
exec java ${JAVA_OPTS:-} --sun-misc-unsafe-memory-access=allow --enable-native-access=ALL-UNNAMED \
  -Dlog4j2.configurationFile="$here/log4j2.xml" -cp "$build/$class.jar:$build/server.jar:$classpath" "$class" "$@"
