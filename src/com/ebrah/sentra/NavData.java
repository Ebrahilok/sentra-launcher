package com.ebrah.sentra;

import android.content.Context;
import android.util.Log;

import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.InputStream;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Offline street data of Culiacán (OpenStreetMap), packed by tools/fetch_nav.py into assets/nav/culiacan.nav.
 * Road graph for routing, nearest-street lookup (the street name under the car, without internet) and
 * destination search. Format: docs/especificaciones.md §8.
 */
final class NavData {
    private static final String TAG = "SentraNav";
    static final double M_PER_DEG_LAT = 110_574.0;

    private static volatile NavData instance;
    private static boolean loading;

    // strings
    final String[] str;
    // nodes (micro-degrees)
    final int n;
    final int[] lat, lon;
    // ways
    final int[] wayName;
    final byte[] wayCls, waySpeed, wayFlags;
    // directed edges, grouped by origin node (CSR)
    final int[] off, to, way, from;
    final float[] len;
    // places: colonias (kind 0) and points of interest (kind 1)
    final int[] pName, pCat, pLat, pLon;
    final byte[] pKind;

    // spatial grid over nodes
    private static final int CELL = 2000; // micro-degrees (~200 m)
    private final int gMinLat, gMinLon, gRows, gCols;
    private final int[] gStart, gNodes;
    final double cosLat;

    static NavData get() { return instance; }

    /** Loads the data in the background once; listeners can poll get(). */
    static synchronized void loadAsync(Context c) {
        if (instance != null || loading) return;
        loading = true;
        final Context app = c.getApplicationContext();
        Thread t = new Thread(() -> {
            long t0 = System.currentTimeMillis();
            try (InputStream in = app.getAssets().open("nav/culiacan.nav")) {
                instance = new NavData(new DataInputStream(new BufferedInputStream(in, 1 << 16)));
                Log.i(TAG, "loaded " + instance.n + " nodes in " + (System.currentTimeMillis() - t0) + " ms");
            } catch (Exception e) {
                Log.w(TAG, "no nav data", e);
            } finally {
                synchronized (NavData.class) { loading = false; }
            }
        }, "nav-load");
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    private NavData(DataInputStream d) throws Exception {
        byte[] magic = new byte[4];
        d.readFully(magic);
        if (magic[0] != 'S' || magic[1] != 'N' || magic[2] != 'A' || magic[3] != 'V') throw new IllegalStateException("bad magic");
        if (d.readInt() != 1) throw new IllegalStateException("bad version");
        str = new String[d.readInt()];
        for (int i = 0; i < str.length; i++) {
            byte[] b = new byte[d.readUnsignedShort()];
            d.readFully(b);
            str[i] = new String(b, "UTF-8");
        }
        n = d.readInt();
        lat = ints(d, n);
        lon = ints(d, n);
        int w = d.readInt();
        wayName = new int[w]; wayCls = new byte[w]; waySpeed = new byte[w]; wayFlags = new byte[w];
        for (int i = 0; i < w; i++) {
            wayName[i] = d.readInt(); wayCls[i] = d.readByte(); waySpeed[i] = d.readByte(); wayFlags[i] = d.readByte();
        }
        int m = d.readInt();
        off = ints(d, n + 1);
        to = ints(d, m);
        way = ints(d, m);
        len = new float[m];
        for (int i = 0; i < m; i++) len[i] = d.readFloat();
        int p = d.readInt();
        pName = new int[p]; pKind = new byte[p]; pCat = new int[p]; pLat = new int[p]; pLon = new int[p];
        for (int i = 0; i < p; i++) {
            pName[i] = d.readInt(); pKind[i] = d.readByte(); pCat[i] = d.readInt(); pLat[i] = d.readInt(); pLon[i] = d.readInt();
        }
        from = new int[m];
        for (int v = 0; v < n; v++) for (int e = off[v]; e < off[v + 1]; e++) from[e] = v;

        // grid
        int minLa = Integer.MAX_VALUE, minLo = Integer.MAX_VALUE, maxLa = Integer.MIN_VALUE, maxLo = Integer.MIN_VALUE;
        for (int i = 0; i < n; i++) {
            minLa = Math.min(minLa, lat[i]); maxLa = Math.max(maxLa, lat[i]);
            minLo = Math.min(minLo, lon[i]); maxLo = Math.max(maxLo, lon[i]);
        }
        gMinLat = minLa; gMinLon = minLo;
        gRows = (maxLa - minLa) / CELL + 1;
        gCols = (maxLo - minLo) / CELL + 1;
        gStart = new int[gRows * gCols + 1];
        for (int i = 0; i < n; i++) gStart[cell(lat[i], lon[i]) + 1]++;
        for (int i = 0; i < gRows * gCols; i++) gStart[i + 1] += gStart[i];
        gNodes = new int[n];
        int[] fill = gStart.clone();
        for (int i = 0; i < n; i++) gNodes[fill[cell(lat[i], lon[i])]++] = i;
        cosLat = Math.cos(Math.toRadians((minLa + maxLa) / 2e6));
    }

    private static int[] ints(DataInputStream d, int count) throws Exception {
        int[] a = new int[count];
        for (int i = 0; i < count; i++) a[i] = d.readInt();
        return a;
    }

    private int cell(int la, int lo) { return ((la - gMinLat) / CELL) * gCols + (lo - gMinLon) / CELL; }

    // ───────────────────────── geometry ─────────────────────────

    /** Metres east/north of a reference, good enough inside one city. */
    double mx(double lonDeg, double refLon) { return (lonDeg - refLon) * M_PER_DEG_LAT * cosLat; }
    double my(double latDeg, double refLat) { return (latDeg - refLat) * M_PER_DEG_LAT; }

    double nodeLat(int v) { return lat[v] / 1e6; }
    double nodeLon(int v) { return lon[v] / 1e6; }

    double dist(double la1, double lo1, double la2, double lo2) {
        double x = (lo2 - lo1) * M_PER_DEG_LAT * cosLat, y = (la2 - la1) * M_PER_DEG_LAT;
        return Math.sqrt(x * x + y * y);
    }

    /** Bearing in degrees (0 = north, clockwise). */
    double bearing(double la1, double lo1, double la2, double lo2) {
        double x = (lo2 - lo1) * cosLat, y = la2 - la1;
        double b = Math.toDegrees(Math.atan2(x, y));
        return b < 0 ? b + 360 : b;
    }

    boolean contains(double la, double lo) {
        int a = (int) Math.round(la * 1e6), o = (int) Math.round(lo * 1e6);
        return a >= gMinLat && o >= gMinLon && (a - gMinLat) / CELL < gRows && (o - gMinLon) / CELL < gCols;
    }

    /** Result of snapping a point to the nearest drivable edge. */
    static final class Snap {
        int edge = -1;    // directed edge from[edge] -> to[edge]
        double t;         // 0..1 along the edge
        double meters = Double.MAX_VALUE;
        double lat, lon;  // snapped point
    }

    /**
     * Nearest edge to a point. With a heading (>= 0) edges pointing the other way cost extra, so a car on a
     * two-way street is placed on the side it is driving on.
     */
    Snap snap(double la, double lo, double heading, double maxMeters) {
        Snap best = new Snap();
        double bestScore = Double.MAX_VALUE;
        int a = (int) Math.round(la * 1e6), o = (int) Math.round(lo * 1e6);
        int r0 = (a - gMinLat) / CELL, c0 = (o - gMinLon) / CELL;
        int ring = (int) Math.ceil(maxMeters / 200.0) + 1;
        for (int r = r0 - ring; r <= r0 + ring; r++) {
            if (r < 0 || r >= gRows) continue;
            for (int c = c0 - ring; c <= c0 + ring; c++) {
                if (c < 0 || c >= gCols) continue;
                int cellIdx = r * gCols + c;
                for (int k = gStart[cellIdx]; k < gStart[cellIdx + 1]; k++) {
                    int v = gNodes[k];
                    for (int e = off[v]; e < off[v + 1]; e++) {
                        double ax = mx(nodeLon(v), lo), ay = my(nodeLat(v), la);
                        int u = to[e];
                        double bx = mx(nodeLon(u), lo), by = my(nodeLat(u), la);
                        double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
                        double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / l2));
                        double px = ax + t * dx, py = ay + t * dy;
                        double dd = Math.sqrt(px * px + py * py);
                        if (dd > maxMeters) continue;
                        double score = dd;
                        if (heading >= 0 && l2 > 0) {
                            double eb = Math.toDegrees(Math.atan2(dx, dy));
                            double diff = Math.abs(((eb - heading) % 360 + 540) % 360 - 180);
                            if (diff > 100) score += 40; // driving the other way on this edge
                        }
                        if (score < bestScore) {
                            bestScore = score;
                            best.edge = e; best.t = t; best.meters = dd;
                            best.lat = la + py / M_PER_DEG_LAT;
                            best.lon = lo + px / (M_PER_DEG_LAT * cosLat);
                        }
                    }
                }
            }
        }
        return best.edge < 0 ? null : best;
    }

    String edgeName(int e) {
        int s = wayName[way[e]];
        return s < 0 ? null : str[s];
    }

    /** Street under the point (or null) and the nearest colonia. */
    String[] whereAmI(double la, double lo) {
        Snap s = snap(la, lo, -1, 60);
        String street = s == null ? null : edgeName(s.edge);
        String col = null;
        double best = 4000;
        for (int i = 0; i < pName.length; i++) {
            if (pKind[i] != 0) continue;
            double d = dist(la, lo, pLat[i] / 1e6, pLon[i] / 1e6);
            if (d < best) { best = d; col = str[pName[i]]; }
        }
        return new String[]{street, col};
    }

    // ───────────────────────── search ─────────────────────────

    static final class Place {
        final String name, detail;
        final double lat, lon;
        final boolean street;
        double meters;
        Place(String name, String detail, double lat, double lon, boolean street) {
            this.name = name; this.detail = detail; this.lat = lat; this.lon = lon; this.street = street;
        }
    }

    static String norm(String s) {
        String d = Normalizer.normalize(s.toLowerCase(Locale.ROOT), Normalizer.Form.NFD);
        return d.replaceAll("\\p{M}+", "").replaceAll("[^a-z0-9ñ ]", " ").replaceAll("\\s+", " ").trim();
    }

    private String[] normStr;

    /** Places and streets whose name contains every word of the query, nearest first (max 40). */
    List<Place> search(String query, double fromLat, double fromLon) {
        String q = norm(query);
        List<Place> out = new ArrayList<>();
        if (q.isEmpty()) return out;
        String[] words = q.split(" ");
        if (normStr == null) {
            String[] ns = new String[str.length];
            for (int i = 0; i < str.length; i++) ns[i] = norm(str[i]);
            normStr = ns;
        }
        boolean[] hit = new boolean[str.length];
        for (int i = 0; i < str.length; i++) {
            boolean all = true;
            for (String w : words) if (!normStr[i].contains(w)) { all = false; break; }
            hit[i] = all;
        }
        for (int i = 0; i < pName.length; i++) {
            if (!hit[pName[i]]) continue;
            Place p = new Place(str[pName[i]], str[pCat[i]], pLat[i] / 1e6, pLon[i] / 1e6, false);
            p.meters = dist(fromLat, fromLon, p.lat, p.lon);
            out.add(p);
        }
        // streets: the point of each matching street that is nearest to the car
        Map<Integer, Integer> bestNode = new HashMap<>();
        Map<Integer, Double> bestD = new HashMap<>();
        for (int e = 0; e < to.length; e++) {
            int s = wayName[way[e]];
            if (s < 0 || !hit[s]) continue;
            int v = from[e];
            double d = dist(fromLat, fromLon, nodeLat(v), nodeLon(v));
            Double prev = bestD.get(s);
            if (prev == null || d < prev) { bestD.put(s, d); bestNode.put(s, v); }
        }
        for (Map.Entry<Integer, Integer> en : bestNode.entrySet()) {
            int v = en.getValue();
            String[] where = whereAmI(nodeLat(v), nodeLon(v));
            Place p = new Place(str[en.getKey()], where[1] != null ? "Calle · " + where[1] : "Calle",
                    nodeLat(v), nodeLon(v), true);
            p.meters = bestD.get(en.getKey());
            out.add(p);
        }
        final String first = words[0];
        Collections.sort(out, (x, y) -> {
            boolean xs = norm(x.name).startsWith(first), ys = norm(y.name).startsWith(first);
            if (xs != ys) return xs ? -1 : 1;
            return Double.compare(x.meters, y.meters);
        });
        return out.size() > 40 ? new ArrayList<>(out.subList(0, 40)) : out;
    }
}
