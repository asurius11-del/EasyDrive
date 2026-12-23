#!/usr/bin/env bash
set -euo pipefail

work="$(mktemp -d)"
trap 'rm -rf -- "$work"' EXIT
base=https://download.geofabrik.de/europe
curl --fail --location --retry 2 --retry-connrefused --retry-delay 5 --max-time 1200 "$base/germany-latest.osm.pbf" -o "$work/germany-latest.osm.pbf"
curl --fail --location --retry 2 --retry-connrefused --retry-delay 5 "$base/germany-latest.osm.pbf.md5" -o "$work/germany-latest.osm.pbf.md5"
(cd "$work" && md5sum --check germany-latest.osm.pbf.md5)
timestamp="$(osmium fileinfo -g header.option.osmosis_replication_timestamp "$work/germany-latest.osm.pbf")"
source_date="${timestamp:0:10}"
[[ "$source_date" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]]

curl --fail --location --retry 2 --retry-connrefused --retry-delay 5 --max-time 300 https://github.com/graphhopper/graphhopper/releases/download/11.0/graphhopper-web-11.0.jar -o "$work/graphhopper.jar"
echo "b59c024afe172ec6ec85b6327006c3138ec58c7d0bcd26253d0e42853f613def  $work/graphhopper.jar" | sha256sum --check
java -Xmx1g -cp "$work/graphhopper.jar" BuildOsmStationExtract.java "$work/germany-latest.osm.pbf" https://download.geofabrik.de/europe/germany.html "$source_date" "$work/germany"
region=https://download.geofabrik.de/europe/germany/nordrhein-westfalen/detmold-regbez-latest.osm.pbf
curl --fail --location --retry 2 --retry-connrefused --retry-delay 5 --max-time 300 "$region" -o "$work/detmold-regbez-latest.osm.pbf"
curl --fail --location --retry 2 --retry-connrefused --retry-delay 5 "$region.md5" -o "$work/detmold-regbez-latest.osm.pbf.md5"
(cd "$work" && md5sum --check detmold-regbez-latest.osm.pbf.md5)
road_timestamp="$(osmium fileinfo -g header.option.osmosis_replication_timestamp "$work/detmold-regbez-latest.osm.pbf")"
road_date="${road_timestamp:0:10}"
[[ "$road_date" =~ ^[0-9]{4}-[0-9]{2}-[0-9]{2}$ ]]
java -Xmx1g -cp "$work/graphhopper.jar" BuildOsmRoadComfort.java "$work/detmold-regbez-latest.osm.pbf" "$road_date" "$work/roads-detmold.zip"
java -Xmx1g -cp "$work/graphhopper.jar" BuildOsmRoadComfort.java "$work/detmold-regbez-latest.osm.pbf" "$road_date" "$work/roads-detmold-v2.zip" 2
mkdir -p "$work/regions"
java -Xmx9g -cp "$work/graphhopper.jar" BuildOsmRoadComfort.java "$work/germany-latest.osm.pbf" "$source_date" "$work/regions" regions
python3 pack_catalog.py "$work" release
