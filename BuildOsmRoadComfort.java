import com.graphhopper.reader.ReaderElement;
import com.graphhopper.reader.ReaderNode;
import com.graphhopper.reader.ReaderWay;
import com.graphhopper.reader.osm.OSMInputFile;
import com.graphhopper.reader.osm.SkipOptions;
import com.carrotsearch.hppc.LongHashSet;
import com.carrotsearch.hppc.LongLongHashMap;
import java.io.*;
import java.time.LocalDate;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;
import java.util.zip.*;

/** Regional road geometry and comfort attributes, derived solely from OSM. */
class BuildOsmRoadComfort {
    private static final Set<String> ROADS = Set.of("motorway", "motorway_link", "trunk", "trunk_link", "primary", "primary_link", "secondary", "secondary_link", "tertiary", "tertiary_link", "unclassified", "residential", "living_street", "service", "track", "road");
    private static final int GRID = 10_000; // 0.01 degree in microdegrees
    private static final int REGION_TILES = 50;
    private record Road(long[] nodes, int attributes, int widthCm, int roadType) {}
    private static double number(String value) {
        try { return Double.parseDouble(value.trim().replace(',', '.').replaceAll("\\s*m$", "")); }
        catch (NumberFormatException ignored) { return Double.NaN; }
    }
    private static int attributes(ReaderWay way) {
        String highway = way.getTag("highway", ""), one = way.getTag("oneway", "");
        boolean oneWay = Set.of("yes", "1", "-1", "true").contains(one) || highway.equals("motorway") || way.getTag("junction", "").equals("roundabout");
        double width = number(way.getTag("width:effective", ""));
        if (!Double.isFinite(width)) width = number(way.getTag("width:carriageway", ""));
        if (!Double.isFinite(width)) width = number(way.getTag("width", ""));
        double minimum = oneWay ? 3.0 : 4.5;
        int size = 0; // 0 unknown, 1 recorded narrow, 2 estimated narrow, 3 recorded adequate, 4 inferred adequate
        if (way.getTag("narrow", "").equals("yes")) size = 1;
        else if (Double.isFinite(width) && width > 0) size = width < minimum ? 1 : 3;
        else {
            double estimated = number(way.getTag("est_width", ""));
            double lanes = number(way.getTag("lanes", ""));
            if (estimated > 0) size = estimated < minimum ? 2 : 4;
            else if (!oneWay && lanes == 1) size = 2;
            else if (lanes >= 2 || highway.startsWith("motorway") || highway.startsWith("trunk")) size = 4;
        }
        String lit = way.getTag("lit", "");
        int light = Set.of("yes", "24/7", "automatic").contains(lit) ? 1 : Set.of("no", "disused").contains(lit) ? 2 : 0;
        if (!way.getTag("lit:times", "").isBlank() && !way.getTag("lit:times", "").equals("24/7")) light = 0;
        boolean motorway = highway.startsWith("motorway");
        return size | (light << 3) | (motorway ? 32 : 0);
    }
    private static Road road(ReaderWay way, long[] nodes) {
        String highway = way.getTag("highway", ""), one = way.getTag("oneway", "");
        boolean oneWay = Set.of("yes", "1", "-1", "true").contains(one) || highway.equals("motorway") || way.getTag("junction", "").equals("roundabout");
        int roadClass = switch (highway.replace("_link", "")) {
            case "motorway" -> 1;
            case "trunk", "primary" -> 2;
            case "secondary" -> 3;
            case "tertiary" -> 4;
            case "residential", "unclassified", "living_street", "road" -> 5;
            case "service", "track" -> 6;
            default -> 0;
        };
        int attributes = attributes(way);
        double width = number(way.getTag("width:effective", ""));
        if (!Double.isFinite(width) || width <= 0) width = number(way.getTag("width:carriageway", ""));
        if (!Double.isFinite(width) || width <= 0) width = number(way.getTag("width", ""));
        boolean measured = Double.isFinite(width) && width > 0;
        if (!measured) {
            width = number(way.getTag("est_width", ""));
            if (!Double.isFinite(width) || width <= 0) {
                double lanes = number(way.getTag("lanes", ""));
                if (Double.isFinite(lanes) && lanes >= 1 && lanes <= 10) width = lanes * 2.8;
            }
        }
        int cm = Double.isFinite(width) && width > 0 && width <= 30 ? (int)Math.round(width * 100) : 0;
        if (way.getTag("narrow", "").equals("yes")) { cm = 0; attributes = (attributes & ~7) | 1; }
        else if (cm > 0) attributes = (attributes & ~7) | (measured ? 3 : 4);
        else attributes &= ~7;
        return new Road(nodes, attributes, cm, roadClass | (oneWay ? 128 : 0));
    }
    private static OSMInputFile open(File file, SkipOptions skip) throws Exception {
        return new OSMInputFile(file).setWorkerThreads(2).setSkipOptions(skip).open();
    }
    private static long pack(int lat, int lon) { return ((long) lat << 32) | (lon & 0xFFFFFFFFL); }
    private static String region(int y, int x) {
        return "r" + Math.floorDiv(y, REGION_TILES) + "_" + Math.floorDiv(x, REGION_TILES);
    }
    private static void writeSegment(DataOutputStream out, int y1, int x1, int y2, int x2, Road road, int version) throws IOException {
        out.writeInt(y1); out.writeInt(x1); out.writeInt(y2); out.writeInt(x2); out.writeByte(road.attributes);
        if (version == 2) { out.writeShort(road.widthCm); out.writeByte(road.roadType); }
    }
    private static void writeZip(Path path, String region, LocalDate date, int version, Map<String, ByteArrayOutputStream> tiles) throws IOException {
        try(var zip=new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(path)))) {
            zip.putNextEntry(new ZipEntry("catalog.txt"));
            zip.write((version+"\n"+region+"\n"+date+"\n© OpenStreetMap-Mitwirkende, ODbL 1.0\nhttps://www.openstreetmap.org/copyright\n").getBytes(java.nio.charset.StandardCharsets.UTF_8)); zip.closeEntry();
            for(var tile:tiles.entrySet()) { zip.putNextEntry(new ZipEntry("tiles/"+tile.getKey()+".bin")); tile.getValue().writeTo(zip); zip.closeEntry(); }
        }
    }
    public static void main(String[] args) throws Exception {
        if (args.length < 3 || args.length > 4) throw new IllegalArgumentException("input.pbf source-date output.zip-or-directory [1|2|regions]");
        boolean regions = args.length == 4 && args[3].equals("regions");
        int version = regions ? 2 : args.length == 4 ? Integer.parseInt(args[3]) : 1;
        if (version != 1 && version != 2) throw new IllegalArgumentException("Unsupported catalog version");
        File pbf = new File(args[0]); LocalDate date = LocalDate.parse(args[1]);
        var roads = new ArrayList<Road>(); var needed = new LongHashSet();
        try (var reader = open(pbf, new SkipOptions(true, false, true))) {
            ReaderElement element;
            while ((element = reader.getNext()) != null) {
                if (!(element instanceof ReaderWay way) || !ROADS.contains(way.getTag("highway", ""))) continue;
                long[] nodes = way.getNodes().toArray(); if (nodes.length < 2) continue;
                roads.add(version == 2 ? road(way, nodes) : new Road(nodes, attributes(way), 0, 0));
                for (long id : nodes) needed.add(id);
            }
        }
        var points = new LongLongHashMap();
        try (var reader = open(pbf, new SkipOptions(false, true, true))) {
            ReaderElement element;
            while ((element = reader.getNext()) != null) if (element instanceof ReaderNode node && needed.contains(node.getId()))
                points.put(node.getId(), pack((int)Math.round(node.getLat()*1e6), (int)Math.round(node.getLon()*1e6)));
        }
        needed = null;
        System.out.printf("Loaded %,d road ways and %,d road nodes%n", roads.size(), points.size());
        var tiles = new TreeMap<String, ByteArrayOutputStream>(); long segments = 0;
        Path output = Path.of(args[2]);
        Path spool = regions ? Files.createTempDirectory(output.toAbsolutePath().getParent(), "road-spool-") : null;
        var regionStreams = new TreeMap<String, DataOutputStream>();
        try {
        for (Road road : roads) for (int i=1; i<road.nodes.length; i++) {
            if (!points.containsKey(road.nodes[i-1]) || !points.containsKey(road.nodes[i])) continue;
            long a = points.get(road.nodes[i-1]), b = points.get(road.nodes[i]);
            if (a == b) continue;
            int y1=(int)(a>>32), x1=(int)a, y2=(int)(b>>32), x2=(int)b;
            int minY=Math.floorDiv(Math.min(y1,y2)-300,GRID), maxY=Math.floorDiv(Math.max(y1,y2)+300,GRID);
            int minX=Math.floorDiv(Math.min(x1,x2)-500,GRID), maxX=Math.floorDiv(Math.max(x1,x2)+500,GRID);
            if ((long)(maxY-minY+1)*(maxX-minX+1)>1000) continue;
            for(int y=minY;y<=maxY;y++) for(int x=minX;x<=maxX;x++) {
                if (regions) {
                    if (y < 4700 || y >= 5600 || x < 500 || x >= 1600) continue;
                    String id = region(y,x);
                    var out = regionStreams.get(id);
                    if (out == null) {
                        out = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(spool.resolve(id+".bin")), 65536));
                        regionStreams.put(id,out);
                    }
                    out.writeInt(y); out.writeInt(x);
                    writeSegment(out,y1,x1,y2,x2,road,version);
                } else {
                    var out = new DataOutputStream(tiles.computeIfAbsent(y+"_"+x, k->new ByteArrayOutputStream()));
                    writeSegment(out,y1,x1,y2,x2,road,version);
                }
            }
            segments++;
        }
        } finally {
            for (var stream : regionStreams.values()) stream.close();
        }
        int wayCount=roads.size();
        roads=null; points=null;
        if (!regions) {
            writeZip(output,"detmold",date,version,tiles);
            System.out.printf("%d ways, %d segments, %d tiles%n", wayCount,segments,tiles.size());
            return;
        }
        Files.createDirectories(output);
        int totalTiles=0;
        for (String id : regionStreams.keySet()) {
            Path file=spool.resolve(id+".bin");
            try(var in=new DataInputStream(new BufferedInputStream(Files.newInputStream(file),65536))) {
                byte[] record=new byte[20];
                for (long count=Files.size(file)/28; count>0; count--) {
                    String key=in.readInt()+"_"+in.readInt();
                    in.readFully(record);
                    tiles.computeIfAbsent(key,k->new ByteArrayOutputStream()).write(record);
                }
                if (in.read()!=-1) throw new IOException("Incomplete road record");
            }
            writeZip(output.resolve("roads-"+id+".zip"),id,date,2,tiles);
            totalTiles+=tiles.size(); tiles.clear();
            Files.delete(file);
        }
        Files.delete(spool);
        System.out.printf("%d ways, %d segments, %d tiles, %d regional packages%n",wayCount,segments,totalTiles,regionStreams.size());
    }
}
