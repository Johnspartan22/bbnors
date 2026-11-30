package org.bbnors.api.web;

import org.bbnors.api.model.Tile;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * The walking web: a graph of waypoints laid along roads, plus "transports" (stairs, ladders,
 * gates) that need an object interaction to cross.
 *
 * <p>Waypoints only need to be roughly on the road and 15-30 tiles apart: between two waypoints
 * the local A* pathfinder does the real routing around fences, trees and buildings. So the web
 * is cheap to author and forgiving of small coordinate errors.
 *
 * <h3>File format ({@code f2p.web})</h3>
 * <pre>
 * # comment
 * road x,y x,y x,y ...            consecutive points are linked both ways; ",plane" optional (default 0)
 * link x,y x,y                    one extra two-way link
 * transport x,y,p -> x,y,p | Object name | Action      one-way; e.g. a staircase "Climb-up"
 * </pre>
 * Points closer than 3 tiles (same plane) are merged, so roads join where they meet.
 *
 * <p>Thread-safe after construction (immutable).
 */
public final class WebGraph {

    /** An object interaction that moves the player from {@code from} to {@code to}. */
    public record Transport(Tile from, Tile to, String object, String action) {
        @Override
        public String toString() {
            return action + " " + object + " " + from + " -> " + to;
        }
    }

    /** One hop of a route: walk to {@code tile}, or, if {@code via} is set, use that transport to get there. */
    public record Step(Tile tile, Transport via) { }

    private record Edge(int to, double cost, Transport transport) { }

    private static final int MERGE_DISTANCE = 3;
    private static final double TRANSPORT_COST = 6;

    private final List<Tile> nodes = new ArrayList<>();
    private final List<List<Edge>> edges = new ArrayList<>();
    private final List<Transport> transports = new ArrayList<>();

    private WebGraph() { }

    // ---------------------------------------------------------------- loading

    /** Loads the bundled F2P starter web. */
    public static WebGraph defaultWeb() {
        try (InputStream in = WebGraph.class.getResourceAsStream("f2p.web")) {
            if (in == null) {
                return new WebGraph();
            }
            return parse(new InputStreamReader(in, StandardCharsets.UTF_8));
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    public static WebGraph parse(Reader reader) throws IOException {
        WebGraph g = new WebGraph();
        BufferedReader br = new BufferedReader(reader);
        String line;
        int lineNo = 0;
        while ((line = br.readLine()) != null) {
            lineNo++;
            int hash = line.indexOf('#');
            if (hash >= 0) line = line.substring(0, hash);
            line = line.trim();
            if (line.isEmpty()) continue;
            try {
                g.parseLine(line);
            } catch (RuntimeException e) {
                throw new IllegalArgumentException("web line " + lineNo + ": " + e.getMessage() + " -> '" + line + "'", e);
            }
        }
        return g;
    }

    private void parseLine(String line) {
        String[] parts = line.split("\\s+", 2);
        String kind = parts[0].toLowerCase();
        String rest = parts.length > 1 ? parts[1] : "";
        switch (kind) {
            case "road" -> {
                List<Tile> pts = Arrays.stream(rest.split("\\s+")).map(WebGraph::tile).toList();
                for (int i = 1; i < pts.size(); i++) {
                    link(node(pts.get(i - 1)), node(pts.get(i)));
                }
                if (pts.size() == 1) node(pts.get(0));
            }
            case "link" -> {
                String[] p = rest.split("\\s+");
                if (p.length != 2) throw new IllegalArgumentException("link needs two points");
                link(node(tile(p[0])), node(tile(p[1])));
            }
            case "transport" -> {
                String[] f = rest.split("\\|");
                if (f.length != 3) throw new IllegalArgumentException("transport needs 'a -> b | Object | Action'");
                String[] ab = f[0].split("->");
                if (ab.length != 2) throw new IllegalArgumentException("transport needs 'a -> b'");
                Transport t = new Transport(tile(ab[0].trim()), tile(ab[1].trim()), f[1].trim(), f[2].trim());
                int a = node(t.from());
                int b = node(t.to());
                edges.get(a).add(new Edge(b, TRANSPORT_COST, t));
                transports.add(t);
            }
            default -> throw new IllegalArgumentException("unknown keyword '" + kind + "'");
        }
    }

    private static Tile tile(String s) {
        String[] c = s.split(",");
        if (c.length < 2 || c.length > 3) throw new IllegalArgumentException("bad point '" + s + "'");
        return new Tile(Integer.parseInt(c[0].trim()), Integer.parseInt(c[1].trim()),
                c.length == 3 ? Integer.parseInt(c[2].trim()) : 0);
    }

    private int node(Tile t) {
        for (int i = 0; i < nodes.size(); i++) {
            Tile n = nodes.get(i);
            if (n.plane() == t.plane() && n.steps(t) < MERGE_DISTANCE) {
                return i;
            }
        }
        nodes.add(t);
        edges.add(new ArrayList<>());
        return nodes.size() - 1;
    }

    private void link(int a, int b) {
        if (a == b) return;
        double c = nodes.get(a).distance(nodes.get(b));
        edges.get(a).add(new Edge(b, c, null));
        edges.get(b).add(new Edge(a, c, null));
    }

    // ---------------------------------------------------------------- queries

    public List<Tile> nodes() {
        return Collections.unmodifiableList(nodes);
    }

    public List<Transport> transports() {
        return Collections.unmodifiableList(transports);
    }

    /**
     * Plans a route from {@code start} to {@code dest}: walk to a nearby web node, follow the web,
     * leave it at the node closest to the destination. Returns the steps <i>after</i> the start
     * (the last step is {@code dest} itself). Empty if no node is near the start or the
     * destination's plane cannot be reached.
     *
     * @param entryRadius only web nodes within this many tiles of {@code start} / {@code dest} are used to join / leave the web
     */
    public List<Step> route(Tile start, Tile dest, int entryRadius) {
        int n = nodes.size();
        if (n == 0) return List.of();
        double[] dist = new double[n];
        int[] prev = new int[n];
        Transport[] prevVia = new Transport[n];
        Arrays.fill(dist, Double.POSITIVE_INFINITY);
        Arrays.fill(prev, -1);
        PriorityQueue<double[]> pq = new PriorityQueue<>((x, y) -> Double.compare(x[0], y[0]));
        for (int i = 0; i < n; i++) {
            Tile t = nodes.get(i);
            if (t.plane() == start.plane() && start.distance(t) <= entryRadius) {
                // Off-web walking is a bit more expensive than on-web: prefer joining nearby.
                dist[i] = start.distance(t) * 1.3;
                pq.add(new double[]{dist[i], i});
            }
        }
        if (pq.isEmpty()) return List.of();
        while (!pq.isEmpty()) {
            double[] top = pq.poll();
            int u = (int) top[1];
            if (top[0] > dist[u]) continue;
            for (Edge e : edges.get(u)) {
                double nd = dist[u] + e.cost();
                if (nd < dist[e.to()]) {
                    dist[e.to()] = nd;
                    prev[e.to()] = u;
                    prevVia[e.to()] = e.transport();
                    pq.add(new double[]{nd, e.to()});
                }
            }
        }
        int best = -1;
        double bestCost = Double.POSITIVE_INFINITY;
        for (int i = 0; i < n; i++) {
            Tile t = nodes.get(i);
            if (dist[i] == Double.POSITIVE_INFINITY || t.plane() != dest.plane() || t.distance(dest) > entryRadius) continue;
            double c = dist[i] + t.distance(dest) * 1.3;
            if (c < bestCost) {
                bestCost = c;
                best = i;
            }
        }
        if (best < 0) return List.of();
        List<Step> out = new ArrayList<>();
        for (int v = best; v != -1; v = prev[v]) {
            out.add(new Step(nodes.get(v), prevVia[v]));
        }
        Collections.reverse(out);
        if (!out.get(out.size() - 1).tile().equals(dest)) {
            out.add(new Step(dest, null));
        }
        return out;
    }

    /** Route cost in tiles (roughly), or +inf if unreachable. */
    public double cost(Tile start, Tile dest, int entryRadius) {
        List<Step> r = route(start, dest, entryRadius);
        if (r.isEmpty()) return Double.POSITIVE_INFINITY;
        double c = start.distance(r.get(0).tile());
        for (int i = 1; i < r.size(); i++) {
            c += r.get(i).via() != null ? TRANSPORT_COST : r.get(i - 1).tile().distance(r.get(i).tile());
        }
        return c;
    }

    /** Debug: node count, edge count, transport count. */
    public Map<String, Integer> stats() {
        Map<String, Integer> m = new HashMap<>();
        m.put("nodes", nodes.size());
        m.put("edges", edges.stream().mapToInt(List::size).sum());
        m.put("transports", transports.size());
        return m;
    }
}
