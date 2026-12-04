package com.ebrah.sentra;

import android.content.Context;
import android.content.SharedPreferences;
import android.location.Location;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.ToneGenerator;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Turn-by-turn guidance. Lives in the app process and is fed every GPS fix by TripService, so it keeps talking
 * while another app is on screen. Everything is offline: NavData + Route + the system's text-to-speech.
 */
final class Navigator {
    private static final String TAG = "SentraNav";
    static final Navigator I = new Navigator();

    interface Listener { void onNavChanged(); }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final List<Listener> listeners = new ArrayList<>();
    private Context ctx;
    private TextToSpeech tts;
    private boolean ttsReady;
    private ToneGenerator tone;

    // state (main thread)
    Route route;
    double along;            // metres travelled along the route
    int stepIdx;             // next step to announce/show
    double toStep;           // metres to that step
    boolean arrived, rerouting;
    long arrivedAt;
    private int offCount;
    private boolean saidFar, saidNear;
    private String destName;
    private double destLat, destLon;
    boolean muted;

    // last fix, also used by the screens
    double lat = MapTileView.CULIACAN_LAT, lon = MapTileView.CULIACAN_LON;
    float speedKmh, bearing;
    boolean hasBearing;
    long fixAt;

    void init(Context c) {
        if (ctx != null) return;
        ctx = c.getApplicationContext();
        muted = prefs().getBoolean("muted", false);
        NavData.loadAsync(ctx);
        try {
            tts = new TextToSpeech(ctx, status -> {
                if (status != TextToSpeech.SUCCESS) { Log.w(TAG, "TTS not available"); return; }
                int r = tts.setLanguage(new Locale("es", "MX"));
                if (r < 0) r = tts.setLanguage(new Locale("es", "ES"));
                if (r < 0) r = tts.setLanguage(new Locale("es"));
                ttsReady = r >= 0;
                tts.setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
                Log.i(TAG, "TTS spanish=" + ttsReady);
            });
        } catch (Exception e) { Log.w(TAG, "TTS init failed", e); }
    }

    boolean voiceAvailable() { return ttsReady; }

    void addListener(Listener l) { if (!listeners.contains(l)) listeners.add(l); }
    void removeListener(Listener l) { listeners.remove(l); }
    private void notifyChanged() { for (Listener l : new ArrayList<>(listeners)) l.onNavChanged(); }

    boolean active() { return route != null; }
    Route.Step nextStep() { return route == null || stepIdx >= route.steps.size() ? null : route.steps.get(stepIdx); }
    Route.Step stepAfter() { return route == null || stepIdx + 1 >= route.steps.size() ? null : route.steps.get(stepIdx + 1); }
    double metersLeft() { return route == null ? 0 : Math.max(0, route.totalMeters() - along); }
    double secondsLeft() { return route == null ? 0 : route.secondsLeft(along); }

    // ───────────────────────── start / stop ─────────────────────────

    interface RouteCallback { void done(Route r); }

    /** Computes a route in the background (it can take a few hundred ms) and returns it on the main thread. */
    void preview(double toLat, double toLon, String name, RouteCallback cb) {
        final double fLat = lat, fLon = lon, head = hasBearing && speedKmh > 5 ? bearing : -1;
        new Thread(() -> {
            NavData d = NavData.get();
            Route r = d == null ? null : Route.compute(d, fLat, fLon, head, toLat, toLon, name);
            main.post(() -> cb.done(r));
        }, "route").start();
    }

    void start(Route r) {
        route = r;
        destName = r.destName; destLat = r.destLat; destLon = r.destLon;
        along = 0; stepIdx = 1; arrived = false; offCount = 0; saidFar = false; saidNear = false;
        addRecent(destName, destLat, destLon);
        Route.Step first = r.steps.get(0);
        say(first.text() + ". Llegas en " + minutesSpoken(r.totalSeconds()) + ".");
        update();
        notifyChanged();
    }

    void stop() {
        route = null;
        arrived = false;
        if (tts != null) tts.stop();
        notifyChanged();
    }

    void setMuted(boolean m) {
        muted = m;
        prefs().edit().putBoolean("muted", m).apply();
        if (m && tts != null) tts.stop();
        notifyChanged();
    }

    // ───────────────────────── GPS ─────────────────────────

    void onLocation(Location l) {
        main.post(() -> {
            lat = l.getLatitude();
            lon = l.getLongitude();
            speedKmh = l.hasSpeed() ? l.getSpeed() * 3.6f : 0f;
            if (l.hasBearing() && speedKmh > 4) { bearing = l.getBearing(); hasBearing = true; }
            fixAt = SystemClock.elapsedRealtime();
            if (route == null) { notifyChanged(); return; }
            boolean off = update();
            boolean reliable = !l.hasAccuracy() || l.getAccuracy() < 30;
            offCount = off && reliable && speedKmh > 5 ? offCount + 1 : 0;
            if (offCount >= 3 && !rerouting && !arrived) reroute();
            notifyChanged();
        });
    }

    /** Moves the car along the route; returns true if it is far from it. */
    private boolean update() {
        Route r = route;
        NavData d = NavData.get();
        if (r == null || d == null) return false;
        // nearest point of the route, searching ahead of where we were (never far behind)
        double bestD = Double.MAX_VALUE, bestAlong = along;
        for (int i = 0; i < r.lat.length - 1; i++) {
            if (r.cumDist[i + 1] < along - 50) continue;
            if (r.cumDist[i] > along + 3000) break;
            double ax = d.mx(r.lon[i], lon), ay = d.my(r.lat[i], lat);
            double bx = d.mx(r.lon[i + 1], lon), by = d.my(r.lat[i + 1], lat);
            double dx = bx - ax, dy = by - ay, l2 = dx * dx + dy * dy;
            double t = l2 == 0 ? 0 : Math.max(0, Math.min(1, -(ax * dx + ay * dy) / l2));
            double px = ax + t * dx, py = ay + t * dy, dd = Math.sqrt(px * px + py * py);
            if (dd < bestD) { bestD = dd; bestAlong = r.cumDist[i] + t * (r.cumDist[i + 1] - r.cumDist[i]); }
        }
        boolean off = bestD > 45;
        if (!off) along = bestAlong;

        // which step is next
        while (stepIdx < r.steps.size() - 1 && r.steps.get(stepIdx).at < along + 8) {
            stepIdx++;
            saidFar = false;
            saidNear = false;
        }
        Route.Step s = r.steps.get(stepIdx);
        toStep = Math.max(0, s.at - along);

        if (!arrived && metersLeft() < 25) {
            arrived = true;
            arrivedAt = SystemClock.elapsedRealtime();
            say("Llegaste a " + (destName != null ? destName : "tu destino"));
            main.postDelayed(() -> { if (arrived && route == r) stop(); }, 20_000);
            return false;
        }
        if (off || arrived) return off;

        // voice: once far ahead, once right before the turn
        double v = Math.max(speedKmh, 20) / 3.6;
        double near = Math.max(60, v * 7);
        double far = speedKmh > 60 ? 800 : 300;
        if (!saidNear && toStep <= near) {
            saidNear = true;
            saidFar = true;
            Route.Step after = stepAfter();
            String extra = after != null && after.type != Route.ARRIVE && after.at - s.at < 120
                    ? ". Luego, " + lower(after.shortText()) : "";
            say(s.shortText() + extra);
        } else if (!saidFar && toStep <= far && toStep > near + 80 && s.type != Route.ARRIVE) {
            saidFar = true;
            say("En " + Route.distanceSpoken(toStep) + ", " + lower(s.text()));
        }
        return false;
    }

    private void reroute() {
        rerouting = true;
        offCount = 0;
        notifyChanged();
        beep();
        final String name = destName;
        preview(destLat, destLon, name, r -> {
            rerouting = false;
            if (route == null) return; // cancelled meanwhile
            if (r == null) { notifyChanged(); return; }
            route = r;
            along = 0; stepIdx = 1; saidFar = false; saidNear = false;
            say("Nueva ruta. " + r.steps.get(0).text());
            update();
            notifyChanged();
        });
    }

    // ───────────────────────── voice ─────────────────────────

    private static String lower(String s) { return s.isEmpty() ? s : Character.toLowerCase(s.charAt(0)) + s.substring(1); }

    static String minutesSpoken(double s) {
        int min = (int) Math.max(1, Math.round(s / 60));
        if (min < 60) return min == 1 ? "un minuto" : min + " minutos";
        int h = min / 60, mm = min % 60;
        return (h == 1 ? "una hora" : h + " horas") + (mm > 0 ? " y " + mm + " minutos" : "");
    }

    void say(String text) {
        Log.i(TAG, "say: " + text);
        if (muted) return;
        if (ttsReady) tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "nav");
        else beep();
    }

    private void beep() {
        if (muted) return;
        try {
            if (tone == null) tone = new ToneGenerator(AudioManager.STREAM_MUSIC, 90);
            tone.startTone(ToneGenerator.TONE_PROP_BEEP2, 250);
        } catch (Exception ignored) { }
    }

    // ───────────────────────── saved places (on the head unit only, never in the repo) ─────────────────────────

    static final class Saved {
        final String name;
        final double lat, lon;
        Saved(String name, double lat, double lon) { this.name = name; this.lat = lat; this.lon = lon; }
    }

    private SharedPreferences prefs() { return ctx.getSharedPreferences("lugares", Context.MODE_PRIVATE); }

    List<Saved> saved() { return read("saved"); }
    List<Saved> recent() { return read("recent"); }

    void save(String name, double la, double lo) {
        List<Saved> l = saved();
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).name.equalsIgnoreCase(name)) l.remove(i);
        l.add(0, new Saved(name, la, lo));
        write("saved", l);
    }

    void forget(String name) {
        List<Saved> l = saved();
        for (int i = l.size() - 1; i >= 0; i--) if (l.get(i).name.equals(name)) l.remove(i);
        write("saved", l);
    }

    private void addRecent(String name, double la, double lo) {
        if (name == null) name = "Punto en el mapa";
        List<Saved> l = recent();
        for (int i = l.size() - 1; i >= 0; i--) {
            Saved s = l.get(i);
            if (s.name.equals(name) || (Math.abs(s.lat - la) < 1e-4 && Math.abs(s.lon - lo) < 1e-4)) l.remove(i);
        }
        l.add(0, new Saved(name, la, lo));
        while (l.size() > 8) l.remove(l.size() - 1);
        write("recent", l);
    }

    private List<Saved> read(String key) {
        List<Saved> out = new ArrayList<>();
        if (ctx == null) return out;
        try {
            JSONArray a = new JSONArray(prefs().getString(key, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                out.add(new Saved(o.getString("n"), o.getDouble("la"), o.getDouble("lo")));
            }
        } catch (Exception ignored) { }
        return out;
    }

    private void write(String key, List<Saved> l) {
        JSONArray a = new JSONArray();
        try {
            for (Saved s : l) a.put(new JSONObject().put("n", s.name).put("la", s.lat).put("lo", s.lon));
        } catch (Exception ignored) { }
        prefs().edit().putString(key, a.toString()).apply();
    }
}
