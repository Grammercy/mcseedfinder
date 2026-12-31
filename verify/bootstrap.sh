#!/usr/bin/env bash
set -euo pipefail

VERSION=26.4.1
VERSION_JSON_URL=https://piston-meta.mojang.com/v1/packages/9e644161ef390571bf01f72f722d6a428aedbbfd/26.4.1.json
VERSION_JSON_SHA1=9e644161ef390571bf01f72f722d6a428aedbbfd
SERVER_SHA1=20079a472e74225dc17f924ae69eb7710b372f58
CACHE=${MCSEEDFINDER_CACHE:-$HOME/.cache/mcseedfinder}

die() { echo "bootstrap: $*" >&2; exit 1; }
for tool in curl jq unzip sha1sum sha256sum; do command -v "$tool" >/dev/null || die "missing $tool"; done

fetch() {
  local url=$1 dest=$2 sha1=$3
  if [[ -f $dest ]] && echo "$sha1  $dest" | sha1sum -c --status; then return; fi
  curl -fsSL -o "$dest.part" "$url"
  echo "$sha1  $dest.part" | sha1sum -c --status || die "sha1 mismatch for $url"
  mv "$dest.part" "$dest"
}

mkdir -p "$CACHE"
fetch "$VERSION_JSON_URL" "$CACHE/$VERSION.json" "$VERSION_JSON_SHA1"
[[ $(jq -r .id "$CACHE/$VERSION.json") == "$VERSION" ]] || die "version json is not $VERSION"
[[ $(jq -r .downloads.server.sha1 "$CACHE/$VERSION.json") == "$SERVER_SHA1" ]] || die "version json names another server jar"
fetch "$(jq -r .downloads.server.url "$CACHE/$VERSION.json")" "$CACHE/server.jar" "$SERVER_SHA1"

dest=$CACHE/java
mkdir -p "$dest"
unzip -q -o "$CACHE/server.jar" 'META-INF/versions/*' 'META-INF/libraries/*' \
  META-INF/classpath-joined META-INF/versions.list META-INF/libraries.list -d "$dest"
(cd "$dest/META-INF" && awk '{print $1 "  versions/" $3}' versions.list && awk '{print $1 "  libraries/" $3}' libraries.list) \
  | (cd "$dest/META-INF" && sha256sum -c --quiet) || die "bundled jar checksum mismatch"
echo "bootstrap: Minecraft $VERSION jars verified in $dest"
