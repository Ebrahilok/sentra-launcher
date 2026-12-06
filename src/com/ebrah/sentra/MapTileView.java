package com.ebrah.sentra;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.util.LruCache;
import android.view.View;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.ByteArrayOutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Minimal slippy map: Esri Canvas tiles (light gray by day, dark gray by night) + street labels, cached on disk,
 * centred on the car with a heading arrow.
 */
public class MapTileView extends View {
    public static final double CULIACAN_LAT = 24.8091, CULIACAN_LON = -107.3940;
    private static final int TILE = 256;

    private double lat = CULIACAN_LAT, lon = CULIACAN_LON;      // target
    private double showLat = lat, showLon = lon;                 // animated
    private float bearing = 0f;
    private boolean fix = false, hasBearing = false;
    private int zoom = 15;
    private boolean traffic;
    private Double destLat, destLon; private boolean follow = true;
    public void destination(double la, double lo) { destLat = la; destLon = lo; follow = false; showLat = la; showLon = lo; invalidate(); }
    public void centerCar() { follow = true; invalidate(); }
    private final java.util.Map<String, Long> attempts = new java.util.concurrent.ConcurrentHashMap<>();
    private final java.util.Map<String, Long> trafficTimes = new java.util.concurrent.ConcurrentHashMap<>();
    private String trafficKey = "";
    public void setTraffic(boolean enabled) { traffic = enabled; if (enabled) { trafficKey = ""; try { File f = new File(getContext().getExternalFilesDir(null), "tomtom.key"); if (f.isFile() && f.length() < 4096) { byte[] data = new byte[(int) f.length()]; try (java.io.FileInputStream in = new java.io.FileInputStream(f)) { int n = in.read(data); trafficKey = n > 0 ? new String(data, 0, n, java.nio.charset.StandardCharsets.UTF_8).trim() : ""; } } } catch (Exception ignored) {} } invalidate(); }


    private final LruCache<String, Bitmap> mem = new LruCache<>(48);
    private final Set<String> pending = Collections.synchronizedSet(new HashSet<String>());
    private final ExecutorService pool = Executors.newFixedThreadPool(3);
    private final File cacheDir;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Path arrow = new Path();
    private long pulseStart = System.currentTimeMillis();

    public MapTileView(Context c) {
        super(c);
        // external app dir so pre-downloaded offline tiles can be pushed with adb
        File ext = c.getExternalFilesDir("tiles");
        cacheDir = ext != null ? ext : new File(c.getCacheDir(), "tiles");
        cacheDir.mkdirs();
    }

    public void setLocation(double lat, double lon, float bearing, boolean hasBearing, boolean fix) {
        boolean first = !this.fix && fix;
        this.lat = lat; this.lon = lon; this.fix = fix;
        if (hasBearing) { this.bearing = bearing; this.hasBearing = true; }
        if (first) { showLat = lat; showLon = lon; }
        invalidate();
    }

    public void zoomBy(int d) {
        zoom = Math.max(11, Math.min(18, zoom + d));
        invalidate();
    }

    private static double worldX(double lon, int z) { return (lon + 180) / 360 * TILE * (1 << z); }

    private static double worldY(double lat, int z) {
        double r = Math.toRadians(lat);
        return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * TILE * (1 << z);
    }

    @Override
    protected void onDraw(Canvas c) {
        Theme t = Theme.T;
        int w = getWidth(), h = getHeight();
        c.drawColor(t.day ? 0xFFF2EFE9 : 0xFF1E1F23);

        // smooth follow
        if (follow) showLat += (lat - showLat) * 0.15;
        if (follow) showLon += (lon - showLon) * 0.15;
        boolean moving = follow && (Math.abs(lat - showLat) > 1e-7 || Math.abs(lon - showLon) > 1e-7);

        String[] layers = t.day ? new String[]{"World_Light_Gray_Base", "World_Light_Gray_Reference"}
                : new String[]{"World_Dark_Gray_Base", "World_Dark_Gray_Reference"};
        double cx = worldX(showLon, zoom), cy = worldY(showLat, zoom);
        double left = cx - w / 2.0, top = cy - h / 2.0;
        int n = 1 << zoom;
        int tx0 = (int) Math.floor(left / TILE), tx1 = (int) Math.floor((left + w) / TILE);
        int ty0 = (int) Math.floor(top / TILE), ty1 = (int) Math.floor((top + h) / TILE);
        for (int ty = ty0; ty <= ty1; ty++) {
            if (ty < 0 || ty >= n) continue;
            for (int tx = tx0; tx <= tx1; tx++) {
                int wx = ((tx % n) + n) % n;
                float dx = (float) (tx * TILE - left), dy = (float) (ty * TILE - top);
                for (String layer : layers) {
                    Bitmap b = tile(layer, zoom, wx, ty);
                    if (b != null) c.drawBitmap(b, null, new android.graphics.RectF(dx, dy, dx + TILE, dy + TILE), paint);
                }
                if (traffic && !trafficKey.isEmpty()) { Bitmap b = tile("traffic", zoom, wx, ty); if (b != null) c.drawBitmap(b, null, new android.graphics.RectF(dx, dy, dx + TILE, dy + TILE), paint); }
            }
        }

        // position marker
        if (destLat != null) { float dx = (float)(worldX(destLon, zoom) - left), dy = (float)(worldY(destLat, zoom) - top); paint.setColor(0xFFE34D42); paint.setStyle(Paint.Style.FILL); c.drawCircle(dx, dy, 12, paint); paint.setColor(0xFFFFFFFF); c.drawCircle(dx, dy, 5, paint); }
        float mx = (float)(worldX(lon, zoom) - left), my = (float)(worldY(lat, zoom) - top);
        long now = System.currentTimeMillis();
        float ph = ((now - pulseStart) % 2000) / 2000f;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor((((int) (90 * (1 - ph))) << 24) | (t.accent & 0xFFFFFF));
        c.drawCircle(mx, my, 14 + 26 * ph, paint);
        paint.setColor(0xFFFFFFFF);
        c.drawCircle(mx, my, 15, paint);
        paint.setColor(fix ? t.accent : 0xFF9CA3AF);
        c.save();
        c.rotate(hasBearing ? bearing : 0, mx, my);
        arrow.reset();
        arrow.moveTo(mx, my - 11);
        arrow.lineTo(mx + 8, my + 9);
        arrow.lineTo(mx, my + 4);
        arrow.lineTo(mx - 8, my + 9);
        arrow.close();
        c.drawPath(arrow, paint);
        c.restore();

        // attribution (required by OSM/CARTO)
        paint.setTextSize(10f);
        paint.setColor(t.day ? 0x99000000 : 0x99FFFFFF);
        paint.setTextAlign(Paint.Align.RIGHT);
        c.drawText(traffic && !trafficKey.isEmpty() ? "© Esri · HERE · OpenStreetMap · TomTom" : "© Esri · HERE · OpenStreetMap", w - 8, h - 6, paint);

        if (moving) postInvalidateOnAnimation(); else postInvalidateDelayed(80);
    }

    private Bitmap tile(String style, int z, int x, int y) {
        final String key = style + "/" + z + "/" + x + "/" + y;
        boolean flow = "traffic".equals(style);
        Bitmap b = mem.get(key);
        if (flow && b != null && System.currentTimeMillis() - (trafficTimes.containsKey(key) ? trafficTimes.get(key) : 0) >= 180000) { mem.remove(key); b = null; }
        if (b != null) return b;
        if (flow && attempts.containsKey(key) && System.currentTimeMillis() - attempts.get(key) < 15000) return null;
        if (pending.add(key)) {
            if (flow) attempts.put(key, System.currentTimeMillis());
            pool.execute(() -> {
                try {
                    File f = new File(cacheDir, key.replace('/', '_') + ".img");
                    Bitmap bm = f.exists() && (!flow || System.currentTimeMillis() - f.lastModified() < 180000) ? BitmapFactory.decodeFile(f.getAbsolutePath()) : null;
                    if (bm == null) {
                        URL u = new URL(flow ? "https://api.tomtom.com/traffic/map/4/tile/flow/relative0/" + z + "/" + x + "/" + y + ".png?key=" + java.net.URLEncoder.encode(trafficKey, "UTF-8") : "https://services.arcgisonline.com/ArcGIS/rest/services/Canvas/" + style + "/MapServer/tile/" + z + "/" + y + "/" + x);
                        java.net.Proxy proxy = CompanionServer.proxy();
                        HttpURLConnection con = (HttpURLConnection) (proxy == null ? u.openConnection() : u.openConnection(proxy));
                        con.setRequestProperty("User-Agent", "SentraLauncher/1.0");
                        con.setConnectTimeout(8000);
                        con.setReadTimeout(10000);
                        if (con.getResponseCode() == 200) {
                            InputStream in = con.getInputStream();
                            ByteArrayOutputStream bos = new ByteArrayOutputStream();
                            byte[] buf = new byte[8192];
                            int r;
                            while ((r = in.read(buf)) > 0) bos.write(buf, 0, r);
                            in.close();
                            byte[] data = bos.toByteArray();
                            bm = BitmapFactory.decodeByteArray(data, 0, data.length);
                            if (bm != null) {
                                FileOutputStream out = new FileOutputStream(f);
                                out.write(data);
                                out.close();
                            }
                        }
                        con.disconnect();
                    }
                    if (bm != null) { if (flow) trafficTimes.put(key, f.lastModified()); mem.put(key, bm); postInvalidate(); }
                } catch (Exception ignored) {
                } finally {
                    pending.remove(key);
                }
            });
        }
        // fallback: scale up the parent tile while loading
        if (!flow && z > 1) {
            Bitmap parent = mem.get(style + "/" + (z - 1) + "/" + (x / 2) + "/" + (y / 2));
            if (parent != null) {
                int hx = (x % 2) * 128, hy = (y % 2) * 128;
                return Bitmap.createBitmap(parent, hx, hy, 128, 128);
            }
        }
        return null;
    }
}
