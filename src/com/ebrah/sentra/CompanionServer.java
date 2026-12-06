package com.ebrah.sentra;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.Inet4Address;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/** Receives local phone metadata; no commands are sent to the car's Bluetooth module. */
public class CompanionServer extends Service {
    private static volatile Snapshot latest;
    private volatile ServerSocket server;
    private static volatile String proxyHost; private static volatile int proxyPort; private static volatile long proxyAt;
    private final android.os.Handler timer = new android.os.Handler();
    private final Runnable expiry = new Runnable() { public void run() { if (proxyHost != null && SystemClock.elapsedRealtime() - proxyAt >= 30000) setProxy(null, 0); timer.postDelayed(this, 1000); } };
    static java.net.Proxy proxy() { String h = proxyHost; int p = proxyPort; return h != null && p > 0 && SystemClock.elapsedRealtime() - proxyAt < 30000 ? new java.net.Proxy(java.net.Proxy.Type.HTTP, new java.net.InetSocketAddress(h, p)) : null; }
    private synchronized void setProxy(String host, int port) {
        boolean change = !java.util.Objects.equals(host, proxyHost) || port != proxyPort; proxyHost = host; proxyPort = port;
        if (!change && host != null) return;
        try { android.provider.Settings.Global.putString(getContentResolver(), android.provider.Settings.Global.HTTP_PROXY, host == null ? ":0" : host + ":" + port); if (host == null) android.provider.Settings.Global.putString(getContentResolver(), android.provider.Settings.Global.HTTP_PROXY, null); Log.i("SentraNet", host == null ? "Proxy quitado" : "Proxy puesto " + host + ":" + port); }
        catch (RuntimeException e) { Log.w("SentraNet", "No se pudo cambiar proxy; permiso: adb shell pm grant com.ebrah.sentra android.permission.WRITE_SECURE_SETTINGS"); }
    }
    private static JSONObject pending, place;
    private static final java.util.ArrayList<JSONObject> notices = new java.util.ArrayList<>();
    static synchronized void destination(JSONObject j) { pending = j; }
    static synchronized JSONObject takePlace() { JSONObject p = place; place = null; return p; }
    static synchronized java.util.List<JSONObject> notices() { return new java.util.ArrayList<>(notices); }
    static final class Nav { final String title, text, subText, eta; final long at; Nav(JSONObject j) { title=j.optString("title"); text=j.optString("text"); subText=j.optString("subText"); eta=j.optString("eta"); at=SystemClock.elapsedRealtime(); } }
    private static volatile Nav navigation; private static volatile android.graphics.Bitmap navIcon;
    static Nav navigation() { Nav n = navigation; return n != null && SystemClock.elapsedRealtime() - n.at < 20000 ? n : null; }
    static android.graphics.Bitmap navIcon() { return navIcon; }
    static final class Snapshot {
        final String key, artist, title, album; final long duration, position, arrived; final boolean playing;
        Snapshot(String k, String a, String t, String al, long d, long p, boolean play) {
            key = k; artist = a; title = t; album = al; duration = d; position = p; playing = play; arrived = SystemClock.elapsedRealtime();
        }
    }
    static Snapshot current(String artist, String title) {
        Snapshot s = latest;
        return s != null && !s.key.isEmpty() && s.key.equals(ArtCache.key(artist, title))
                && SystemClock.elapsedRealtime() - s.arrived < 15000 ? s : null;
    }
    static void start(Context c) {
        try { c.startForegroundService(new Intent(c, CompanionServer.class)); }
        catch (RuntimeException e) { Log.w("SentraCompanion", "No se inició el servidor", e); }
    }
    @Override public void onCreate() {
        super.onCreate(); proxyHost = null; proxyPort = 0; setProxy(null, 0); timer.post(expiry);
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("companion_server", "Teléfono", NotificationManager.IMPORTANCE_MIN));
        startForeground(23, new Notification.Builder(this, "companion_server")
                .setSmallIcon(R.drawable.ic_launcher).setContentTitle("Esperando al teléfono").setOngoing(true).build());
        new Thread(this::serve, "companion-server").start();
    }
    @Override public int onStartCommand(Intent i, int flags, int id) { return START_STICKY; }
    @Override public IBinder onBind(Intent i) { return null; }
    @Override public void onDestroy() {
        timer.removeCallbacksAndMessages(null); setProxy(null, 0); try { if (server != null) server.close(); } catch (Exception ignored) { }
        super.onDestroy();
    }
    private void serve() {
        try (ServerSocket listener = new ServerSocket(8765)) {
            server = listener;
            while (!listener.isClosed()) {
                final Socket socket;
                try { socket = listener.accept(); } catch (Exception e) { if (!listener.isClosed()) Log.w("SentraCompanion", "accept", e); continue; }
                if (!privateAddress(socket)) { try { socket.close(); } catch (Exception ignored) { } continue; }
                // one thread per request: a stalled phone connection must not delay the next song
                new Thread(() -> {
                    try (Socket s = socket) { s.setSoTimeout(4000); handle(s); }
                    catch (Exception e) { Log.w("SentraCompanion", "Solicitud inválida: " + e); }
                }, "companion-req").start();
            }
        } catch (Exception e) { Log.w("SentraCompanion", "Servidor detenido", e); }
    }
    private static boolean privateAddress(Socket s) {
        if (!(s.getInetAddress() instanceof Inet4Address)) return false;
        byte[] a = s.getInetAddress().getAddress(); int x = a[0] & 255, y = a[1] & 255;
        return x == 10 || (x == 192 && y == 168) || (x == 172 && y >= 16 && y <= 31);
    }
    private static String line(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream(); int n;
        while ((n = in.read()) != -1 && n != '\n') { if (b.size() >= 8192) throw new Exception("cabecera larga"); if (n != '\r') b.write(n); }
        if (n == -1) throw new Exception("fin prematuro");
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }
    private void handle(Socket socket) throws Exception {
        InputStream in = socket.getInputStream(); String request = line(in); int length = -1; String artist = "", title = "";
        for (int count = 0; ; count++) {
            if (count > 50) throw new Exception("demasiadas cabeceras");
            String h = line(in); if (h.isEmpty()) break;
            int colon = h.indexOf(':'); if (colon < 0) throw new Exception("cabecera inválida");
            String name = h.substring(0, colon).toLowerCase(Locale.ROOT), value = h.substring(colon + 1).trim();
            if (name.equals("content-length")) length = Integer.parseInt(value);
            if (name.equals("x-artist")) artist = URLDecoder.decode(value, "UTF-8");
            if (name.equals("x-title")) title = URLDecoder.decode(value, "UTF-8");
        }
        if (length < 0 && request.startsWith("GET ")) length = 0;
        if (length < 0 || length > 2 * 1024 * 1024) throw new Exception("tamaño inválido");
        byte[] body = new byte[length]; int off = 0, n;
        while (off < length && (n = in.read(body, off, length - off)) > 0) off += n;
        if (off != length) throw new Exception("cuerpo incompleto");
        String response;
        if (request.startsWith("GET /pending ")) { synchronized (CompanionServer.class) { response = pending == null ? "{}" : pending.toString(); }
        } else if (request.startsWith("POST /pending/ack ")) { JSONObject j = new JSONObject(new String(body, StandardCharsets.UTF_8)); synchronized (CompanionServer.class) { if (pending != null && pending.optString("id").equals(j.optString("id"))) pending = null; } response = "{}";
        } else if (request.startsWith("POST /place ")) { JSONObject j = new JSONObject(new String(body, StandardCharsets.UTF_8)); synchronized (CompanionServer.class) { place = j; } response = "{}";
        } else if (request.startsWith("POST /notify ")) { JSONObject j = new JSONObject(new String(body, StandardCharsets.UTF_8)); for (String key : new String[]{"app", "appName", "title", "text", "key"}) { String v = j.optString(key); j.put(key, v.substring(0, Math.min(200, v.length()))); } synchronized (CompanionServer.class) { notices.add(j); while (notices.size() > 20) notices.remove(0); } sendBroadcast(new Intent("com.ebrah.sentra.NOTICE").setPackage(getPackageName())); response = "{}";
        } else if (request.startsWith("POST /now ")) {
            JSONObject json = new JSONObject(new String(body, StandardCharsets.UTF_8));
            artist = json.optString("artist", ""); title = json.optString("title", "");
            String key = ArtCache.key(artist, title);
            int port = json.optInt("proxyPort", 0); if (port != 8766) port = 0; proxyAt = SystemClock.elapsedRealtime(); setProxy(port > 0 ? socket.getInetAddress().getHostAddress() : null, port);
            if (!key.isEmpty()) latest = new Snapshot(key, artist, title, json.optString("album", ""), Math.max(0, json.optLong("durationMs")), Math.max(0, json.optLong("positionMs")), json.optBoolean("playing"));
            response = new JSONObject().put("needArt", !key.isEmpty() && ArtCache.get(this, artist, title) == null).toString();
        } else if (request.startsWith("POST /nav ")) {
            JSONObject json = new JSONObject(new String(body, StandardCharsets.UTF_8)); navigation = json.optBoolean("active") ? new Nav(json) : null; if (navigation == null) navIcon = null; response = "{}";
        } else if (request.startsWith("POST /navicon ")) {
            if (length > 128 * 1024) throw new Exception("icono grande");
            android.graphics.BitmapFactory.Options opt = new android.graphics.BitmapFactory.Options(); opt.inJustDecodeBounds = true; android.graphics.BitmapFactory.decodeByteArray(body, 0, length, opt);
            if (length > 0 && (opt.outWidth < 1 || opt.outHeight < 1 || opt.outWidth > 128 || opt.outHeight > 128)) throw new Exception("icono inválido");
            navIcon = length == 0 ? null : android.graphics.BitmapFactory.decodeByteArray(body, 0, length); response = "{}";
        } else if (request.startsWith("POST /art ")) {
            ArtCache.put(this, artist, title, body);
            sendBroadcast(new Intent("com.ebrah.sentra.COMPANION_ART").setPackage(getPackageName()));
            response = "{}";
        } else { reply(socket, 404, "{}"); return; }
        reply(socket, 200, response);
    }
    private static void reply(Socket s, int status, String body) throws Exception {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8); OutputStream out = s.getOutputStream();
        out.write(("HTTP/1.1 " + status + " " + (status == 200 ? "OK" : "Not Found") + "\r\nContent-Type: application/json\r\nContent-Length: " + bytes.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(bytes); out.flush();
    }
}
