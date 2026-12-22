#!/usr/bin/env bash
set -euo pipefail

work="$(mktemp -d)"
trap 'rm -rf -- "$work"' EXIT
base=https://download.geofabrik.de/europe
curl --fail --location --retry 2 --max-time 1200 "$base/germany-latest.osm.pbf" -o "$work/germany-latest.osm.pbf"
curl --fail --location --retry 2 "$base/germany-latest.osm.pbf.md5" -o "$work/germany-latest.osm.pbf.md5"
(cd "$work" && md5sum --check germany-latest.osm.pbf.md5)
timestamp="$(osmium fileinfo -g header.option.osmosis_replication_timestamp "$work/germany-latest.osm.pbf")"
source_date="${timestamp:0:10}"
[[ "$source_date" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]]

curl --fail --location --retry 2 --max-time 300 https://github.com/graphhopper/graphhopper/releases/download/11.0/graphhopper-web-11.0.jar -o "$work/graphhopper.jar"
echo "b59c024afe172ec6ec85b6327006c3138ec58c7d0bcd26253d0e42853f613def  $work/graphhopper.jar" | sha256sum --check
java -Xmx1g -cp "$work/graphhopper.jar" BuildOsmStationExtract.java "$work/germany-latest.osm.pbf" https://download.geofabrik.de/europe/germany.html "$source_date" "$work/germany"
python3 pack_catalog.py "$work" release
