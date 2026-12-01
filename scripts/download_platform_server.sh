#!/usr/bin/env bash
set -euo pipefail
FAMILY="${1:?family}"
OUT="${2:?output}"
mkdir -p "$OUT"
UA='SlimeTinker-Legacy-CI (https://github.com/wickidcow/SF_SlimeTinkerIE2)'
fetch() { curl -fsSL --retry 5 --retry-all-errors --connect-timeout 20 --max-time 180 -H "User-Agent: $UA" "$@"; }
case "$FAMILY" in
  folia)
    fetch "https://fill.papermc.io/v3/projects/folia/versions/26.3/builds" > "$OUT/builds.json"
    jq -e 'first(.[])' "$OUT/builds.json" > "$OUT/server.json"
    URL="$(jq -r '.downloads."server:default".url // empty' "$OUT/server.json")"
    SHA="$(jq -r '.downloads."server:default".checksums.sha256 // empty' "$OUT/server.json")"
    [[ "$URL" == https://fill-data.papermc.io/* && "$SHA" =~ ^[0-9a-f]{64}$ ]]
    fetch "$URL" -o "$OUT/server.jar"
    printf '%s  %s\n' "$SHA" "$OUT/server.jar" | sha256sum --check --strict
    ;;
  purpur)
    fetch 'https://api.purpurmc.org/v2/purpur/26.3' > "$OUT/builds.json"
    BUILD="$(jq -r '.builds.latest // empty' "$OUT/builds.json")"
    [[ "$BUILD" =~ ^[0-9]+$ ]]
    fetch "https://api.purpurmc.org/v2/purpur/26.3/$BUILD" > "$OUT/server.json"
    MD5="$(jq -r '.md5 // empty' "$OUT/server.json")"
    [[ "$MD5" =~ ^[0-9a-fA-F]{32}$ ]]
    fetch "https://api.purpurmc.org/v2/purpur/26.3/$BUILD/download" -o "$OUT/server.jar"
    printf '%s  %s\n' "$MD5" "$OUT/server.jar" | md5sum --check --strict
    ;;
  *) exit 2 ;;
esac
sha256sum "$OUT/server.jar" > "$OUT/server.sha256"
