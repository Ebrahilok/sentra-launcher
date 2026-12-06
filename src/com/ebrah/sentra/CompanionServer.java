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
        super.onCreate();
        getSystemService(NotificationManager.class).createNotificationChannel(
                new NotificationChannel("companion_server", "Teléfono", NotificationManager.IMPORTANCE_MIN));
        startForeground(23, new Notification.Builder(this, "companion_server")
                .setSmallIcon(R.drawable.ic_launcher).setContentTitle("Esperando al teléfono").setOngoing(true).build());
        new Thread(this::serve, "companion-server").start();
    }
    @Override public int onStartCommand(Intent i, int flags, int id) { return START_STICKY; }
    @Override public IBinder onBind(Intent i) { return null; }
    @Override public void onDestroy() {
        try { if (server != null) server.close(); } catch (Exception ignored) { }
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
        if (length < 0 || length > 2 * 1024 * 1024) throw new Exception("tamaño inválido");
        byte[] body = new byte[length]; int off = 0, n;
        while (off < length && (n = in.read(body, off, length - off)) > 0) off += n;
        if (off != length) throw new Exception("cuerpo incompleto");
        String response;
        if (request.startsWith("POST /now ")) {
            JSONObject json = new JSONObject(new String(body, StandardCharsets.UTF_8));
            artist = json.optString("artist", ""); title = json.optString("title", "");
            String key = ArtCache.key(artist, title);
            if (key.isEmpty()) throw new Exception("título vacío");
            latest = new Snapshot(key, artist, title, json.optString("album", ""), Math.max(0, json.optLong("durationMs")), Math.max(0, json.optLong("positionMs")), json.optBoolean("playing"));
            response = new JSONObject().put("needArt", ArtCache.get(this, artist, title) == null).toString();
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
