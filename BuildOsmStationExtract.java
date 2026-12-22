import com.fasterxml.jackson.databind.ObjectMapper;
import com.graphhopper.reader.ReaderElement;
import com.graphhopper.reader.ReaderNode;
import com.graphhopper.reader.ReaderRelation;
import com.graphhopper.reader.ReaderWay;
import com.graphhopper.reader.osm.OSMInputFile;
import com.graphhopper.reader.osm.SkipOptions;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Extracts station POIs and service-area geometry without shipping the full routing graph. */
class BuildOsmStationExtract {
    private static final Set<String> STATION_AMENITIES = Set.of("fuel", "charging_station");
    private static final Set<String> SERVICE_AREAS = Set.of("services", "rest_area");
    private static final List<String> TAGS = List.of("amenity", "highway", "name", "brand", "operator", "access",
            "motor_vehicle", "motorcar", "vehicle", "motorway", "addr:street", "addr:housenumber", "addr:city");

    private record Point(double lat, double lon) {}
    private record Area(String type, long id, Map<String, String> tags, List<Long> outerWays) {}

    private static boolean station(ReaderElement element) {
        return STATION_AMENITIES.contains(element.getTag("amenity", "")) || SERVICE_AREAS.contains(element.getTag("highway", ""));
    }

    private static Map<String, String> tags(ReaderElement element) {
        var result = new LinkedHashMap<String, String>();
        for (String tag : TAGS) {
            String value = element.getTag(tag, "");
            if (!value.isBlank()) result.put(tag, value);
        }
        return result;
    }

    private static Map<String, Object> feature(String type, long id, Map<String, String> tags) {
        var result = new LinkedHashMap<String, Object>();
        result.put("type", type);
        result.put("id", id);
        result.put("tags", tags);
        return result;
    }

    private static Point center(List<Point> points) {
        double south = 90, north = -90, west = 180, east = -180;
        for (Point point : points) {
            south = Math.min(south, point.lat()); north = Math.max(north, point.lat());
            west = Math.min(west, point.lon()); east = Math.max(east, point.lon());
        }
        return new Point((south + north) / 2, (west + east) / 2);
    }

    private static OSMInputFile input(File file, SkipOptions skip) throws Exception {
        return new OSMInputFile(file).setWorkerThreads(2).setSkipOptions(skip).open();
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 4) throw new IllegalArgumentException("Usage: input.osm.pbf source-url source-date output-prefix");
        var source = new File(args[0]);
        var areas = new ArrayList<Area>();
        var neededWays = new HashSet<Long>();
        try (var reader = input(source, new SkipOptions(true, true, false))) {
            ReaderElement element;
            while ((element = reader.getNext()) != null) {
                if (!(element instanceof ReaderRelation relation) || !station(relation)) continue;
                var outerWays = relation.getMembers().stream()
                        .filter(member -> member.getType() == ReaderElement.Type.WAY &&
                                (member.getRole().isEmpty() || member.getRole().equals("outer")))
                        .map(ReaderRelation.Member::getRef).toList();
                if (outerWays.isEmpty()) continue;
                neededWays.addAll(outerWays);
                areas.add(new Area("relation", relation.getId(), tags(relation), outerWays));
            }
        }

        var ways = new HashMap<Long, long[]>();
        var neededNodes = new HashSet<Long>();
        try (var reader = input(source, new SkipOptions(true, false, true))) {
            ReaderElement element;
            while ((element = reader.getNext()) != null) {
                if (!(element instanceof ReaderWay way)) continue;
                if (station(way)) {
                    neededWays.add(way.getId());
                    areas.add(new Area("way", way.getId(), tags(way), List.of(way.getId())));
                }
                if (!neededWays.contains(way.getId())) continue;
                long[] nodeIds = way.getNodes().toArray();
                ways.put(way.getId(), nodeIds);
                for (long id : nodeIds) neededNodes.add(id);
            }
        }

        var points = new HashMap<Long, Point>();
        var elements = new ArrayList<Map<String, Object>>();
        try (var reader = input(source, new SkipOptions(false, true, true))) {
            ReaderElement element;
            while ((element = reader.getNext()) != null) {
                if (!(element instanceof ReaderNode node)) continue;
                var point = new Point(node.getLat(), node.getLon());
                if (neededNodes.contains(node.getId())) points.put(node.getId(), point);
                if (!station(node)) continue;
                var feature = feature("node", node.getId(), tags(node));
                feature.put("lat", point.lat());
                feature.put("lon", point.lon());
                elements.add(feature);
            }
        }

        int missingAreas = 0;
        for (Area area : areas) {
            var geometry = new ArrayList<Point>();
            boolean complete = true;
            for (long wayId : area.outerWays()) {
                long[] nodeIds = ways.get(wayId);
                if (nodeIds == null || nodeIds.length < 2) { complete = false; break; }
                for (long nodeId : nodeIds) {
                    Point point = points.get(nodeId);
                    if (point == null) { complete = false; break; }
                    geometry.add(point);
                }
                if (!complete) break;
            }
            if (!complete || geometry.isEmpty()) { missingAreas++; continue; }
            var feature = feature(area.type(), area.id(), area.tags());
            feature.put("center", center(geometry));
            if (area.outerWays().size() == 1 && geometry.size() >= 4 && geometry.getFirst().equals(geometry.getLast()) &&
                    SERVICE_AREAS.contains(area.tags().getOrDefault("highway", ""))) {
                feature.put("geometry", geometry);
            }
            elements.add(feature);
        }

        elements.sort((left, right) -> {
            int type = ((String) left.get("type")).compareTo((String) right.get("type"));
            return type == 0 ? Long.compare((Long) left.get("id"), (Long) right.get("id")) : type;
        });
        var mapper = new ObjectMapper();
        for (String kind : List.of("fuel", "charge", "rest")) {
            var selected = elements.stream().filter(element -> {
                @SuppressWarnings("unchecked")
                var tags = (Map<String, String>) element.get("tags");
                boolean serviceArea = SERVICE_AREAS.contains(tags.getOrDefault("highway", ""));
                return switch (kind) {
                    case "fuel" -> "fuel".equals(tags.get("amenity")) || (serviceArea && element.containsKey("geometry"));
                    case "charge" -> "charging_station".equals(tags.get("amenity")) || (serviceArea && element.containsKey("geometry"));
                    case "rest" -> serviceArea;
                    default -> throw new IllegalStateException("Unbekannte Stoppart");
                };
            }).toList();
            mapper.writeValue(new File(args[3] + "-" + kind + ".json"), Map.of("schema", 1, "kind", kind,
                    "source", args[1], "sourceDate", args[2], "attribution", "© OpenStreetMap-Mitwirkende, ODbL 1.0",
                    "license", "https://www.openstreetmap.org/copyright", "elements", selected));
            System.out.printf("%s: %d Objekte einschließlich Rastflächen%n", kind, selected.size());
        }
        System.out.printf("Stationsobjekte: %d; Flächen mit fehlenden Geometriedaten: %d%n", elements.size(), missingAreas);
    }
}
