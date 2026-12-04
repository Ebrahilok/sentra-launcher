package com.ebrah.sentra;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * Fastest route on the offline street graph (A*, respecting one-way streets) and its turn-by-turn instructions.
 * All computing happens on the head unit; no internet.
 */
final class Route {
    // ── maneuver types ──
    static final int DEPART = 0, STRAIGHT = 1, SLIGHT_RIGHT = 2, RIGHT = 3, SHARP_RIGHT = 4, SLIGHT_LEFT = 5,
            LEFT = 6, SHARP_LEFT = 7, UTURN = 8, ROUNDABOUT = 9, ARRIVE = 10;

    static final class Step {
        final int type;
        final double at;      // metres from the start of the route
        final String street;  // street you end up on (may be null)
        final int exit;       // roundabout exit number
        Step(int type, double at, String street, int exit) { this.type = type; this.at = at; this.street = street; this.exit = exit; }

        String text() {
            String on = street != null ? street : null;
            switch (type) {
                case DEPART: return on != null ? "Sigue por " + on : "Avanza por la calle";
                case STRAIGHT: return on != null ? "Sigue derecho por " + on : "Sigue derecho";
                case SLIGHT_RIGHT: return "Ligeramente a la derecha" + (on != null ? " por " + on : "");
                case RIGHT: return "Gira a la derecha" + (on != null ? " en " + on : "");
                case SHARP_RIGHT: return "Gira bien cerrado a la derecha" + (on != null ? " en " + on : "");
                case SLIGHT_LEFT: return "Ligeramente a la izquierda" + (on != null ? " por " + on : "");
                case LEFT: return "Gira a la izquierda" + (on != null ? " en " + on : "");
                case SHARP_LEFT: return "Gira bien cerrado a la izquierda" + (on != null ? " en " + on : "");
                case UTURN: return "Da vuelta en U";
                case ROUNDABOUT: return "En la glorieta, toma la " + ordinal(exit) + " salida" + (on != null ? " hacia " + on : "");
                default: return "Llegaste a tu destino";
            }
        }

        /** Short form for the voice right at the turn. */
        String shortText() {
            switch (type) {
                case ROUNDABOUT: return "Toma la " + ordinal(exit) + " salida";
                case ARRIVE: return "Llegaste a tu destino";
                default: { String t = text(); int i = t.indexOf(" en "); if (i < 0) i = t.indexOf(" por "); return i > 0 ? t.substring(0, i) : t; }
            }
        }

        static String ordinal(int n) {
            String[] o = {"primera", "segunda", "tercera", "cuarta", "quinta", "sexta", "séptima", "octava"};
            return n >= 1 && n <= o.length ? o[n - 1] : n + ".ª";
        }
    }

    // polyline
    final double[] lat, lon;
    final double[] cumDist;  // metres from the start to each point
    final double[] cumTime;  // seconds from the start to each point
    final List<Step> steps = new ArrayList<>();
    final double destLat, destLon;
    final String destName;

    double totalMeters() { return cumDist[cumDist.length - 1]; }
    double totalSeconds() { return cumTime[cumTime.length - 1]; }

    private Route(double[] lat, double[] lon, double[] cumDist, double[] cumTime, double destLat, double destLon, String destName) {
        this.lat = lat; this.lon = lon; this.cumDist = cumDist; this.cumTime = cumTime;
        this.destLat = destLat; this.destLon = destLon; this.destName = destName;
    }

    /** Seconds still to drive from a point `meters` along the route. */
    double secondsLeft(double meters) {
        int i = Arrays.binarySearch(cumDist, meters);
        if (i < 0) i = -i - 2;
        if (i < 0) return totalSeconds();
        if (i >= cumDist.length - 1) return 0;
        double seg = cumDist[i + 1] - cumDist[i];
        double f = seg <= 0 ? 0 : (meters - cumDist[i]) / seg;
        return totalSeconds() - (cumTime[i] + f * (cumTime[i + 1] - cumTime[i]));
    }

    static String distanceText(double m) {
        if (m >= 1000) return String.format(Locale.US, m >= 10000 ? "%.0f km" : "%.1f km", m / 1000);
        if (m >= 100) return (Math.round(m / 50) * 50) + " m";
        return Math.max(10, Math.round(m / 10) * 10) + " m";
    }

    /** "300 metros" / "un kilómetro y medio" style for the voice. */
    static String distanceSpoken(double m) {
        if (m >= 950) {
            double km = Math.round(m / 500) / 2.0;
            if (km == 1) return "un kilómetro";
            if (km == 1.5) return "un kilómetro y medio";
            return (km == Math.floor(km) ? String.valueOf((int) km) : String.format(Locale.US, "%.1f", km)) + " kilómetros";
        }
        return (Math.round(m / 50) * 50) + " metros";
    }

    // ───────────────────────── routing ─────────────────────────

    private static double edgeSeconds(NavData d, int e) {
        int spd = d.waySpeed[d.way[e]] & 0xFF;
        return d.len[e] / (Math.max(5, spd) / 3.6);
    }

    private static boolean hasReverse(NavData d, int e) {
        int a = d.from[e], b = d.to[e];
        for (int k = d.off[b]; k < d.off[b + 1]; k++) if (d.to[k] == a && d.way[k] == d.way[e]) return true;
        return false;
    }

    private static int reverseOf(NavData d, int e) {
        int a = d.from[e], b = d.to[e];
        for (int k = d.off[b]; k < d.off[b + 1]; k++) if (d.to[k] == a && d.way[k] == d.way[e]) return k;
        return -1;
    }

    /**
     * Fastest route from a position (with optional heading, -1 if unknown) to a destination.
     * Returns null if either end is off the map or no route exists.
     */
    static Route compute(NavData d, double fromLat, double fromLon, double heading,
                         double toLat, double toLon, String destName) {
        NavData.Snap s = d.snap(fromLat, fromLon, heading, 300);
        NavData.Snap g = d.snap(toLat, toLon, -1, 500);
        if (s == null || g == null) return null;

        int n = d.n;
        float[] cost = new float[n];
        Arrays.fill(cost, Float.MAX_VALUE);
        int[] prevEdge = new int[n];
        Arrays.fill(prevEdge, -1);
        Heap heap = new Heap();
        double vmax = 130 / 3.6; // admissible: no street is faster than this

        // start: drive forward along the snapped edge; if it is two-way, turning around is allowed but costs extra
        int se = s.edge;
        double fwd = (1 - s.t) * edgeSeconds(d, se);
        relaxStart(d, cost, prevEdge, heap, d.to[se], fwd, -2, toLat, toLon, vmax);
        int rev = reverseOf(d, se);
        if (rev >= 0) relaxStart(d, cost, prevEdge, heap, d.from[se], s.t * edgeSeconds(d, se) + (heading >= 0 ? 45 : 0), -3, toLat, toLon, vmax);

        // goal: reach either end of the destination edge and drive the rest
        int ge = g.edge;
        int goalA = d.from[ge], goalB = d.to[ge];
        double goalAextra = g.t * edgeSeconds(d, ge);
        int grev = reverseOf(d, ge);
        double goalBextra = grev >= 0 ? (1 - g.t) * edgeSeconds(d, ge) : Double.MAX_VALUE;

        // same edge, destination ahead: trivial route
        double best = Double.MAX_VALUE;
        int bestEnd = -1; // node where we leave the graph for the destination
        if (ge == se && g.t >= s.t) { best = (g.t - s.t) * edgeSeconds(d, se); bestEnd = -4; }

        while (!heap.isEmpty()) {
            double f = heap.peekKey();
            int v = heap.pop();
            if (f >= best) break;
            double c = cost[v];
            if (v == goalA && c + goalAextra < best) { best = c + goalAextra; bestEnd = v; }
            if (v == goalB && goalBextra != Double.MAX_VALUE && c + goalBextra < best) { best = c + goalBextra; bestEnd = v; }
            int inEdge = prevEdge[v];
            for (int e = d.off[v]; e < d.off[v + 1]; e++) {
                int u = d.to[e];
                if (inEdge >= 0 && u == d.from[inEdge]) continue; // no U-turns in the middle of the street
                double nc = c + edgeSeconds(d, e) + turnPenalty(d, inEdge, e);
                if (nc < cost[u]) {
                    cost[u] = (float) nc;
                    prevEdge[u] = e;
                    heap.push(u, nc + d.dist(d.nodeLat(u), d.nodeLon(u), toLat, toLon) / vmax);
                }
            }
        }
        if (bestEnd == -1) return null;

        // rebuild: list of nodes from the start edge to bestEnd
        List<double[]> pts = new ArrayList<>();
        List<Integer> segEdge = new ArrayList<>(); // edge used to reach each point (-1 = virtual)
        pts.add(new double[]{s.lat, s.lon});
        segEdge.add(-1);
        if (bestEnd == -4) {
            pts.add(new double[]{g.lat, g.lon});
            segEdge.add(se);
        } else {
            List<Integer> chain = new ArrayList<>();
            int v = bestEnd;
            while (prevEdge[v] >= 0) { chain.add(prevEdge[v]); v = d.from[prevEdge[v]]; }
            int firstEdge = prevEdge[v] == -2 ? se : rev; // how we left the start point
            pts.add(new double[]{d.nodeLat(v), d.nodeLon(v)});
            segEdge.add(firstEdge);
            for (int i = chain.size() - 1; i >= 0; i--) {
                int e = chain.get(i);
                pts.add(new double[]{d.nodeLat(d.to[e]), d.nodeLon(d.to[e])});
                segEdge.add(e);
            }
            pts.add(new double[]{g.lat, g.lon});
            segEdge.add(bestEnd == goalA ? ge : grev);
        }

        int m = pts.size();
        double[] la = new double[m], lo = new double[m], cd = new double[m], ct = new double[m];
        int[] edgeOf = new int[m];
        for (int i = 0; i < m; i++) {
            la[i] = pts.get(i)[0]; lo[i] = pts.get(i)[1]; edgeOf[i] = segEdge.get(i);
            if (i > 0) {
                double dd = d.dist(la[i - 1], lo[i - 1], la[i], lo[i]);
                cd[i] = cd[i - 1] + dd;
                int e = edgeOf[i];
                double spd = e >= 0 ? Math.max(5, d.waySpeed[d.way[e]] & 0xFF) / 3.6 : 15 / 3.6;
                ct[i] = ct[i - 1] + dd / spd;
            }
        }
        Route r = new Route(la, lo, cd, ct, toLat, toLon, destName);
        r.buildSteps(d, edgeOf);
        return r;
    }

    private static void relaxStart(NavData d, float[] cost, int[] prevEdge, Heap heap, int v, double c, int marker,
                                   double toLat, double toLon, double vmax) {
        if (c < cost[v]) {
            cost[v] = (float) c;
            prevEdge[v] = marker;
            heap.push(v, c + d.dist(d.nodeLat(v), d.nodeLon(v), toLat, toLon) / vmax);
        }
    }

    /** Left turns across traffic and sharp turns take longer than going straight. */
    private static double turnPenalty(NavData d, int in, int out) {
        if (in < 0) return 0;
        double b1 = d.bearing(d.nodeLat(d.from[in]), d.nodeLon(d.from[in]), d.nodeLat(d.to[in]), d.nodeLon(d.to[in]));
        double b2 = d.bearing(d.nodeLat(d.from[out]), d.nodeLon(d.from[out]), d.nodeLat(d.to[out]), d.nodeLon(d.to[out]));
        double a = angle(b1, b2);
        if (Math.abs(a) < 30) return 0;
        return a < 0 ? 12 : 6; // left / right (driving on the right)
    }

    /** Signed turn angle from bearing b1 to b2, in (-180, 180]; positive = right. */
    static double angle(double b1, double b2) {
        double a = (b2 - b1) % 360;
        if (a > 180) a -= 360;
        if (a <= -180) a += 360;
        return a;
    }

    // ───────────────────────── instructions ─────────────────────────

    /** Point `meters` along the route from point i (forward if dir > 0, backward otherwise). */
    private double[] along(int i, double meters, int dir) {
        double target = cumDist[i] + dir * meters;
        int j = i;
        if (dir > 0) { while (j < cumDist.length - 1 && cumDist[j] < target) j++; }
        else { while (j > 0 && cumDist[j] > target) j--; }
        return new double[]{lat[j], lon[j]};
    }

    private void buildSteps(NavData d, int[] edgeOf) {
        int m = lat.length;
        steps.add(new Step(DEPART, 0, m > 1 && edgeOf[1] >= 0 ? d.edgeName(edgeOf[1]) : null, 0));
        int i = 1;
        while (i < m - 1) {
            int ein = edgeOf[i], eout = edgeOf[i + 1];
            if (ein < 0 || eout < 0) { i++; continue; }
            boolean rin = (d.wayFlags[d.way[ein]] & 2) != 0, rout = (d.wayFlags[d.way[eout]] & 2) != 0;
            if (!rin && rout) {
                // entering a roundabout: count exits until we leave it
                int exits = 0, j = i + 1;
                while (j < m - 1 && edgeOf[j + 1] >= 0 && (d.wayFlags[d.way[edgeOf[j + 1]]] & 2) != 0) {
                    if (hasOtherExit(d, d.to[edgeOf[j]], edgeOf[j + 1])) exits++;
                    j++;
                }
                exits++;
                String street = j + 1 < m && edgeOf[j + 1] >= 0 ? d.edgeName(edgeOf[j + 1]) : null;
                steps.add(new Step(ROUNDABOUT, cumDist[i], street, exits));
                i = j + 1;
                continue;
            }
            String nin = d.edgeName(ein), nout = d.edgeName(eout);
            double[] p0 = along(i, 20, -1), p2 = along(i, 20, 1);
            double a = angle(d.bearing(p0[0], p0[1], lat[i], lon[i]), d.bearing(lat[i], lon[i], p2[0], p2[1]));
            int v = d.to[ein];
            int choices = d.off[v + 1] - d.off[v] - (hasReverse(d, ein) ? 1 : 0);
            boolean nameChange = nout != null && !nout.equals(nin);
            double abs = Math.abs(a);
            int type = -1;
            if (choices >= 2 || nameChange) {
                if (abs >= 150) type = UTURN;
                else if (abs >= 115) type = a > 0 ? SHARP_RIGHT : SHARP_LEFT;
                else if (abs >= 50) type = a > 0 ? RIGHT : LEFT;
                else if (abs >= 22 && choices >= 2) type = a > 0 ? SLIGHT_RIGHT : SLIGHT_LEFT;
                else if (nameChange) type = STRAIGHT;
            }
            if (type >= 0 && !(type == STRAIGHT && !steps.isEmpty() && cumDist[i] - steps.get(steps.size() - 1).at < 30)) {
                steps.add(new Step(type, cumDist[i], nout, 0));
            }
            i++;
        }
        steps.add(new Step(ARRIVE, totalMeters(), destName, 0));
    }

    private static boolean hasOtherExit(NavData d, int v, int nextRoundaboutEdge) {
        for (int e = d.off[v]; e < d.off[v + 1]; e++) {
            if (e == nextRoundaboutEdge) continue;
            if ((d.wayFlags[d.way[e]] & 2) == 0) return true;
        }
        return false;
    }

    /** Minimal binary heap of (key, node). */
    private static final class Heap {
        private double[] k = new double[1024];
        private int[] v = new int[1024];
        private int size;
        boolean isEmpty() { return size == 0; }
        double peekKey() { return k[0]; }
        void push(int node, double key) {
            if (size == k.length) { k = Arrays.copyOf(k, size * 2); v = Arrays.copyOf(v, size * 2); }
            int i = size++;
            while (i > 0) {
                int p = (i - 1) / 2;
                if (k[p] <= key) break;
                k[i] = k[p]; v[i] = v[p]; i = p;
            }
            k[i] = key; v[i] = node;
        }
        int pop() {
            int top = v[0];
            double lk = k[--size];
            int lv = v[size];
            int i = 0;
            while (true) {
                int c = 2 * i + 1;
                if (c >= size) break;
                if (c + 1 < size && k[c + 1] < k[c]) c++;
                if (k[c] >= lk) break;
                k[i] = k[c]; v[i] = v[c]; i = c;
            }
            k[i] = lk; v[i] = lv;
            return top;
        }
    }
}
