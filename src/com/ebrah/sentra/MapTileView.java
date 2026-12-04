package com.ebrah.sentra;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.io.File;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Offline slippy map: Esri Canvas tiles downloaded beforehand by tools/fetch_tiles.py (light gray by day, dark
 * gray by night) + street labels. Never touches the network: a missing tile is drawn by enlarging a lower zoom
 * level. Shows the car, the route and a destination pin; can turn with the car (heading up) while navigating.
 */
public class MapTileView extends View {
    public static final double CULIACAN_LAT = 24.8091, CULIACAN_LON = -107.3940;
    private static final int TILE = 256;
    static final int MIN_ZOOM = 11, MAX_ZOOM = 18;

    interface MapListener {
        void onLongPress(double lat, double lon);
        void onFollowChanged(boolean follow);
    }

    // car
    private double lat = CULIACAN_LAT, lon = CULIACAN_LON;      // target
    private double showLat = lat, showLon = lon;                 // animated
    private float bearing = 0f;
    private boolean fix = false, hasBearing = false;
    // view
    private int zoom = 15;
    private boolean follow = true, headingUp = false, interactive = false;
    private double viewLat = lat, viewLon = lon;                 // centre when not following the car
    private float markerY = 0.5f;                                // where the car sits vertically while following
    private float rot = 0f;                                      // current map rotation (animated)
    // overlays
    private Route route;
    private double routeAlong;
    private double pinLat = Double.NaN, pinLon;
    private MapListener listener;

    private final LruCache<String, Bitmap> mem = new LruCache<String, Bitmap>(40 * 1024 * 1024) {
        @Override protected int sizeOf(String k, Bitmap b) { return b.getByteCount(); }
    };
    private final Set<String> pending = Collections.synchronizedSet(new HashSet<String>());
    private final Set<String> absent = Collections.synchronizedSet(new HashSet<String>()); // not on disk
    private static final ExecutorService pool = Executors.newFixedThreadPool(2);
    private final File cacheDir;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path arrow = new Path(), path = new Path();
    private final Rect src = new Rect();
    private final RectF dst = new RectF();
    private final long pulseStart = System.currentTimeMillis();

    public MapTileView(Context c) {
        super(c);
        File ext = c.getExternalFilesDir("tiles");
        cacheDir = ext != null ? ext : new File(c.getFilesDir(), "tiles");
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        touchSlop = ViewConfiguration.get(c).getScaledTouchSlop();
    }

    // ───────────────────────── public API ─────────────────────────

    public void setLocation(double lat, double lon, float bearing, boolean hasBearing, boolean fix) {
        boolean first = !this.fix && fix;
        this.lat = lat; this.lon = lon; this.fix = fix;
        if (hasBearing) { this.bearing = bearing; this.hasBearing = true; }
        if (first) { showLat = lat; showLon = lon; }
        invalidate();
    }

    public void zoomBy(int d) { setZoom(zoom + d); }

    public void setZoom(int z) {
        z = Math.max(MIN_ZOOM, Math.min(MAX_ZOOM, z));
        if (z != zoom) { zoom = z; invalidate(); }
    }

    public int getZoom() { return zoom; }

    void setInteractive(boolean on, MapListener l) { interactive = on; listener = l; }

    void setHeadingUp(boolean on, float carAtY) { headingUp = on; markerY = carAtY; invalidate(); }

    void setRoute(Route r, double along) { route = r; routeAlong = along; invalidate(); }

    void setPin(double la, double lo) { pinLat = la; pinLon = lo; invalidate(); }

    void clearPin() { pinLat = Double.NaN; invalidate(); }

    boolean isFollowing() { return follow; }

    void recenter() {
        if (!follow) { follow = true; if (listener != null) listener.onFollowChanged(true); }
        invalidate();
    }

    /** Centres the map on a point (stops following the car). */
    void showPoint(double la, double lo) {
        viewLat = la; viewLon = lo;
        if (follow) { follow = false; if (listener != null) listener.onFollowChanged(false); }
        invalidate();
    }

    // ───────────────────────── projection ─────────────────────────

    private static double worldX(double lon, int z) { return (lon + 180) / 360 * TILE * (1 << z); }

    private static double worldY(double lat, int z) {
        double r = Math.toRadians(lat);
        return (1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * TILE * (1 << z);
    }

    private static double lonOf(double wx, int z) { return wx / (TILE * (double) (1 << z)) * 360 - 180; }

    private static double latOf(double wy, int z) {
        double n = Math.PI * (1 - 2 * wy / (TILE * (double) (1 << z)));
        return Math.toDegrees(Math.atan(Math.sinh(n)));
    }

    private float anchorX() { return getWidth() / 2f; }
    private float anchorY() { return follow ? getHeight() * markerY : getHeight() / 2f; }
    private double centerLat() { return follow ? showLat : viewLat; }
    private double centerLon() { return follow ? showLon : viewLon; }

    /** Screen point -> lat/lon, undoing the rotation. */
    private double[] toLatLon(float sx, float sy) {
        float ax = anchorX(), ay = anchorY();
        double a = Math.toRadians(-rot);
        double dx = sx - ax, dy = sy - ay;
        double rx = dx * Math.cos(a) - dy * Math.sin(a), ry = dx * Math.sin(a) + dy * Math.cos(a);
        double wx = worldX(centerLon(), zoom) + rx, wy = worldY(centerLat(), zoom) + ry;
        return new double[]{latOf(wy, zoom), lonOf(wx, zoom)};
    }

    // ───────────────────────── touch ─────────────────────────

    private final int touchSlop;
    private float downX, downY, lastX, lastY;
    private boolean dragging, longPressed;
    private final Handler h = new Handler(Looper.getMainLooper());
    private final Runnable longPress = () -> {
        longPressed = true;
        if (listener != null) {
            double[] p = toLatLon(downX, downY);
            performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
            listener.onLongPress(p[0], p[1]);
        }
    };

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        if (!interactive) return super.onTouchEvent(e);
        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = lastX = e.getX(); downY = lastY = e.getY();
                dragging = false; longPressed = false;
                h.postDelayed(longPress, 600);
                return true;
            case MotionEvent.ACTION_MOVE:
                if (!dragging && Math.hypot(e.getX() - downX, e.getY() - downY) > touchSlop) {
                    dragging = true;
                    h.removeCallbacks(longPress);
                    if (follow) {
                        // free mode is centred on the screen: start from the point that is there now
                        double[] p = toLatLon(getWidth() / 2f, getHeight() / 2f);
                        viewLat = p[0]; viewLon = p[1];
                        follow = false;
                        if (listener != null) listener.onFollowChanged(false);
                    }
                }
                if (dragging) {
                    double a = Math.toRadians(-rot);
                    double dx = e.getX() - lastX, dy = e.getY() - lastY;
                    double rx = dx * Math.cos(a) - dy * Math.sin(a), ry = dx * Math.sin(a) + dy * Math.cos(a);
                    double wx = worldX(viewLon, zoom) - rx, wy = worldY(viewLat, zoom) - ry;
                    viewLat = latOf(wy, zoom); viewLon = lonOf(wx, zoom);
                    lastX = e.getX(); lastY = e.getY();
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
                h.removeCallbacks(longPress);
                if (!dragging && !longPressed) performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                h.removeCallbacks(longPress);
                return true;
        }
        return true;
    }

    @Override public boolean performClick() { return super.performClick(); }

    // ───────────────────────── drawing ─────────────────────────

    @Override
    protected void onDraw(Canvas c) {
        Theme t = Theme.T;
        int w = getWidth(), hgt = getHeight();
        c.drawColor(t.day ? 0xFFF2EFE9 : 0xFF1E1F23);

        // smooth follow + rotation
        showLat += (lat - showLat) * 0.15;
        showLon += (lon - showLon) * 0.15;
        boolean moving = Math.abs(lat - showLat) > 1e-7 || Math.abs(lon - showLon) > 1e-7;
        float targetRot = headingUp && follow && hasBearing ? -bearing : 0f;
        float dr = (float) Route.angle(rot, targetRot);
        if (Math.abs(dr) > 0.3f) { rot += dr * 0.12f; moving = true; } else rot = targetRot;

        float ax = anchorX(), ay = anchorY();
        double cx = worldX(centerLon(), zoom), cy = worldY(centerLat(), zoom);
        c.save();
        c.rotate(rot, ax, ay);

        // tiles covering the (possibly rotated) screen
        String[] layers = t.day ? new String[]{"World_Light_Gray_Base", "World_Light_Gray_Reference"}
                : new String[]{"World_Dark_Gray_Base", "World_Dark_Gray_Reference"};
        double r = rot == 0 ? 0 : Math.hypot(Math.max(ax, w - ax), Math.max(ay, hgt - ay));
        double left = cx - (rot == 0 ? ax : r), top = cy - (rot == 0 ? ay : r);
        double right = cx + (rot == 0 ? w - ax : r), bottom = cy + (rot == 0 ? hgt - ay : r);
        int n = 1 << zoom;
        int tx0 = (int) Math.floor(left / TILE), tx1 = (int) Math.floor(right / TILE);
        int ty0 = (int) Math.floor(top / TILE), ty1 = (int) Math.floor(bottom / TILE);
        for (int ty = ty0; ty <= ty1; ty++) {
            if (ty < 0 || ty >= n) continue;
            for (int tx = tx0; tx <= tx1; tx++) {
                int wx = ((tx % n) + n) % n;
                float dx = (float) (tx * TILE - cx + ax), dy = (float) (ty * TILE - cy + ay);
                for (String layer : layers) drawTile(c, layer, wx, ty, dx, dy);
            }
        }

        // route
        Route ro = route;
        if (ro != null && ro.lat.length > 1) {
            float wTrav = 9f, wRoute = 13f;
            path.reset();
            boolean started = false;
            int split = 0;
            while (split < ro.cumDist.length - 1 && ro.cumDist[split + 1] < routeAlong) split++;
            for (int i = 0; i <= split; i++) {
                float px = (float) (worldX(ro.lon[i], zoom) - cx + ax), py = (float) (worldY(ro.lat[i], zoom) - cy + ay);
                if (!started) { path.moveTo(px, py); started = true; } else path.lineTo(px, py);
            }
            line.setColor(t.day ? 0x80777777 : 0x80999999);
            line.setStrokeWidth(wTrav);
            c.drawPath(path, line);
            path.reset();
            for (int i = split; i < ro.lat.length; i++) {
                float px = (float) (worldX(ro.lon[i], zoom) - cx + ax), py = (float) (worldY(ro.lat[i], zoom) - cy + ay);
                if (i == split) path.moveTo(px, py); else path.lineTo(px, py);
            }
            line.setColor(t.day ? 0xFF4A3410 : 0xFF0E0E11);
            line.setStrokeWidth(wRoute + 5);
            c.drawPath(path, line);
            line.setColor(t.accent);
            line.setStrokeWidth(wRoute);
            c.drawPath(path, line);
        }

        // destination pin
        if (!Double.isNaN(pinLat)) {
            float px = (float) (worldX(pinLon, zoom) - cx + ax), py = (float) (worldY(pinLat, zoom) - cy + ay);
            c.save();
            c.rotate(-rot, px, py); // keep the pin upright
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0x40000000);
            c.drawOval(px - 10, py - 4, px + 10, py + 4, paint);
            paint.setColor(0xFFD9442B);
            Path pin = new Path();
            pin.moveTo(px, py);
            pin.cubicTo(px - 6, py - 14, px - 18, py - 24, px - 18, py - 36);
            pin.arcTo(px - 18, py - 54, px + 18, py - 18, 180, 180, false);
            pin.cubicTo(px + 18, py - 24, px + 6, py - 14, px, py);
            c.drawPath(pin, paint);
            paint.setColor(0xFFFFFFFF);
            c.drawCircle(px, py - 36, 7, paint);
            c.restore();
        }

        // car
        float mx = (float) (worldX(showLon, zoom) - cx + ax), my = (float) (worldY(showLat, zoom) - cy + ay);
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
        c.restore();

        paint.setTextSize(10f);
        paint.setColor(t.day ? 0x99000000 : 0x99FFFFFF);
        paint.setTextAlign(Paint.Align.RIGHT);
        c.drawText("© Esri · HERE · OpenStreetMap", w - 8, hgt - 6, paint);

        // only animate while something moves; the pulse runs at a calm 12 fps
        if (moving) postInvalidateOnAnimation(); else postInvalidateDelayed(80);
    }

    /** Draws one tile, or the matching part of a lower zoom tile if this one is not downloaded. */
    private void drawTile(Canvas c, String layer, int x, int y, float dx, float dy) {
        for (int up = 0; up <= 4 && zoom - up >= 0; up++) {
            int z = zoom - up, px = x >> up, py = y >> up;
            Bitmap b = tile(layer, z, px, py);
            if (b == null) continue;
            int size = TILE >> up;
            int sx = (x - (px << up)) * size, sy = (y - (py << up)) * size;
            src.set(sx, sy, sx + Math.max(1, size), sy + Math.max(1, size));
            dst.set(dx, dy, dx + TILE, dy + TILE);
            c.drawBitmap(b, src, dst, paint);
            return;
        }
    }

    /** Memory cache, else disk (loaded in the background). Never the network. */
    private Bitmap tile(String style, int z, int x, int y) {
        final String key = style + "/" + z + "/" + x + "/" + y;
        Bitmap b = mem.get(key);
        if (b != null || absent.contains(key)) return b;
        if (pending.add(key)) {
            pool.execute(() -> {
                try {
                    File f = new File(cacheDir, key.replace('/', '_') + ".img");
                    Bitmap bm = f.exists() ? BitmapFactory.decodeFile(f.getAbsolutePath()) : null;
                    if (bm != null) { mem.put(key, bm); postInvalidate(); }
                    else absent.add(key);
                } catch (Throwable ignored) {
                    absent.add(key);
                } finally {
                    pending.remove(key);
                }
            });
        }
        return null;
    }
}
