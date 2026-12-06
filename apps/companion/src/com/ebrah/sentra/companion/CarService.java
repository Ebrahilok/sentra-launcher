package com.ebrah.sentra.companion;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.PlaybackState;
import android.net.ConnectivityManager;
import android.net.LinkProperties;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.RouteInfo;
import android.net.Uri;
import android.net.wifi.WifiNetworkSpecifier;
import android.os.Handler;
import android.os.IBinder;
import android.os.SystemClock;
import android.util.Log;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class CarService extends Service {
    static final String CONNECT = "connect", DISCONNECT = "disconnect";
    private static volatile CarService instance;
    private final Handler handler = new Handler();
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private ConnectivityManager cm; private ConnectivityManager.NetworkCallback callback;
    private volatile Network network; private volatile String gateway = "192.168.43.1";
    private final java.util.concurrent.atomic.AtomicInteger sendSeq = new java.util.concurrent.atomic.AtomicInteger();
    private volatile PhoneProxy proxy; private long previousBytes; private LinkProperties links;
    static void proxyChanged() { CarService s = instance; if (s != null) s.handler.post(() -> { s.updateProxy(); s.send(); }); }
    static String traffic() { CarService s = instance; long n = s == null ? 0 : s.previousBytes + (s.proxy == null ? 0 : s.proxy.bytes.get()); return n < 1048576 ? (n / 1024) + " KB" : String.format(java.util.Locale.ROOT, "%.1f MB", n / 1048576.0); }
    private void updateProxy() { if (proxy != null) { proxy.close(); previousBytes += proxy.bytes.get(); proxy = null; } if (network == null || links == null || !getSharedPreferences("config", MODE_PRIVATE).getBoolean("shareInternet", true)) return; for (android.net.LinkAddress a : links.getLinkAddresses()) if (a.getAddress() instanceof Inet4Address && !a.getAddress().isLoopbackAddress()) { try { proxy = new PhoneProxy(cm, network, a); } catch (Exception e) { Log.w("SentraCompanion", "No se pudo iniciar proxy", e); } break; } }
    private volatile String lastKey = "";
    private final Runnable tick = new Runnable() { public void run() { MediaController c = MusicListener.selected; PlaybackState p = c == null ? null : c.getPlaybackState(); send(); sendNav(); pollPending(); handler.postDelayed(this, 5000); } };
    static void start(Context c, String action) {
        try { c.startForegroundService(new Intent(c, CarService.class).setAction(action)); }
        catch (RuntimeException e) { Log.w("SentraCompanion", "No se pudo iniciar la conexión", e); }
    }
    static void musicChanged() { CarService s = instance; if (s != null) s.handler.post(s::send); }
    @Override public void onCreate() {
        super.onCreate(); instance = this; cm = getSystemService(ConnectivityManager.class);
        getSystemService(NotificationManager.class).createNotificationChannel(new NotificationChannel("car", "Conexión al carro", NotificationManager.IMPORTANCE_MIN));
        foreground("Conectando al carro"); handler.post(tick);
    }
    private void foreground(String text) {
        Notification n = new Notification.Builder(this, "car").setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle(text).setOngoing(true).build(); startForeground(24, n);
    }
    @Override public int onStartCommand(Intent i, int flags, int id) {
        if (i != null && DISCONNECT.equals(i.getAction())) { disconnect(); stopSelf(); }
        else if (i != null && CONNECT.equals(i.getAction())) connect();
        return START_NOT_STICKY;
    }
    private void connect() {
        if (callback != null) return;
        String pass = getSharedPreferences("config", MODE_PRIVATE).getString("password", "");
        if (pass.length() < 8 || pass.length() > 63) { status("network", "guarda una contraseña WPA2 válida"); stopSelf(); return; }
        try {
            WifiNetworkSpecifier spec = new WifiNetworkSpecifier.Builder().setSsid("SentraCarro").setWpa2Passphrase(pass).build();
            NetworkRequest request = new NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).setNetworkSpecifier(spec).build();
            callback = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { handler.post(() -> { if (callback != this) return; network = n; lastIcon = null; iconSent = false; links = cm.getLinkProperties(n); updateProxy(); status("network", "conectada"); foreground("Conectado al carro"); send(); }); }
                @Override public void onLinkPropertiesChanged(Network n, LinkProperties lp) {
                    String found = "192.168.43.1";
                    for (RouteInfo route : lp.getRoutes()) if (route.isDefaultRoute() && route.getGateway() instanceof Inet4Address) { found = route.getGateway().getHostAddress(); break; }
                    final String address = found; handler.post(() -> { if (callback == this) { gateway = address; links = lp; if (network != null) { updateProxy(); send(); sendNav(); } } });
                }
                @Override public void onLost(Network n) { handler.post(() -> { if (callback == this) { network = null; links = null; updateProxy(); status("network", "desconectada"); foreground("Buscando al carro"); } }); }
                @Override public void onUnavailable() { handler.post(() -> { if (callback == this) { disconnect(); status("network", "no disponible o autorización rechazada"); stopSelf(); } }); }
            };
            status("network", "solicitando conexión"); cm.requestNetwork(request, callback);
        } catch (RuntimeException e) { Log.w("SentraCompanion", "No se pudo solicitar Wi-Fi", e); disconnect(); status("network", "revisa Wi-Fi, ubicación y contraseña"); stopSelf(); }
    }
    private void disconnect() {
        network = null; links = null; updateProxy(); ConnectivityManager.NetworkCallback old = callback; callback = null;
        if (old != null) try { cm.unregisterNetworkCallback(old); } catch (RuntimeException ignored) { }
        status("network", "desconectada");
    }
    private void status(String key, String value) { getSharedPreferences("status", MODE_PRIVATE).edit().putString(key, value).apply(); }
    private void send() {
        final Network n = network; final String host = gateway; final MediaController c = MusicListener.selected;
        if (n == null) return;
        final MediaMetadata m = c == null ? null : c.getMetadata(); final PlaybackState state = c == null ? null : c.getPlaybackState();
        if (m == null || state == null) { sendHeartbeat(n, host); return; }
        final String title = str(m, MediaMetadata.METADATA_KEY_TITLE), artist = str(m, MediaMetadata.METADATA_KEY_ARTIST), album = str(m, MediaMetadata.METADATA_KEY_ALBUM);
        if (title.isEmpty()) { sendHeartbeat(n, host); return; }
        final boolean playing = state.getState() == PlaybackState.STATE_PLAYING;
        long pos = Math.max(0, state.getPosition());
        if (playing && state.getLastPositionUpdateTime() > 0) pos += (long) ((SystemClock.elapsedRealtime() - state.getLastPositionUpdateTime()) * state.getPlaybackSpeed());
        final long position = Math.max(0, pos), duration = Math.max(0, m.getLong(MediaMetadata.METADATA_KEY_DURATION));
        final int seq = sendSeq.incrementAndGet();
        worker.execute(() -> {
            // only the newest state matters: skip sends that were queued behind a slow one
            if (network != n || seq != sendSeq.get()) return;
            try {
                JSONObject json = new JSONObject().put("title", title).put("artist", artist).put("album", album).put("durationMs", duration)
                        .put("positionMs", position).put("playing", playing).put("app", c.getPackageName()).put("sentAt", System.currentTimeMillis()).put("proxyPort", proxy == null ? 0 : 8766);
                String key = artist + "|" + title;
                boolean newSong = !key.equals(lastKey);
                // new song: push the cover right away instead of waiting for the stereo to ask
                byte[] art = newSong ? artwork(m, n) : null;
                if (art != null) { post(n, host, "/art", art, "image/jpeg", artist, title); lastKey = key; }
                byte[] response = post(n, host, "/now", json.toString().getBytes(StandardCharsets.UTF_8), "application/json", null, null);
                status("song", title + (artist.isEmpty() ? "" : " — " + artist));
                if (art == null && new JSONObject(new String(response, StandardCharsets.UTF_8)).optBoolean("needArt") && network == n) {
                    art = artwork(m, n); if (art != null) { post(n, host, "/art", art, "image/jpeg", artist, title); lastKey = key; }
                } else if (art == null) lastKey = key;
            } catch (Exception e) { Log.w("SentraCompanion", "No se pudo enviar al carro", e); }
        });
    }
    static void sendNotice(JSONObject j) { CarService s = instance; if (s != null) s.sendJson("/notify", j); }
    static boolean sendPlace(JSONObject j) { CarService s = instance; if (s == null || s.network == null) return false; final Network n = s.network; final String host = s.gateway; s.worker.execute(() -> { try { if (s.network != n) throw new java.io.IOException(); post(n, host, "/place", j.toString().getBytes(StandardCharsets.UTF_8), "application/json", null, null); s.handler.post(() -> android.widget.Toast.makeText(s, "Destino enviado al carro", android.widget.Toast.LENGTH_SHORT).show()); } catch (Exception e) { s.handler.post(() -> android.widget.Toast.makeText(s, "No se pudo enviar: comparte otra vez", android.widget.Toast.LENGTH_LONG).show()); } }); return true; }
    private void sendJson(String path, JSONObject j) { final Network n = network; final String host = gateway; if (n == null) return; worker.execute(() -> { try { if (network == n) post(n, host, path, j.toString().getBytes(StandardCharsets.UTF_8), "application/json", null, null); } catch (Exception e) { Log.w("SentraCompanion", "No se pudo enviar " + path); } }); }
    private void pollPending() { final Network n = network; final String host = gateway; if (n == null) return; worker.execute(() -> { try {
        HttpURLConnection c = (HttpURLConnection)n.openConnection(new URL("http://" + host + ":8765/pending")); c.setConnectTimeout(2500); c.setReadTimeout(4000); JSONObject j; try { if (c.getResponseCode()!=200) return; ByteArrayOutputStream out = new ByteArrayOutputStream(); try (InputStream in=c.getInputStream()) { byte[] b=new byte[1024]; int count; while ((count=in.read(b))!=-1) { if (out.size()+count>8192) return; out.write(b,0,count); } } j=new JSONObject(new String(out.toByteArray(), StandardCharsets.UTF_8)); } finally { c.disconnect(); }
        String id=j.optString("id"), name=j.optString("name"); if (id.isEmpty() || !j.has("lat") || !j.has("lon")) return;
        if (android.os.Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != android.content.pm.PackageManager.PERMISSION_GRANTED) return;
        double lat=j.getDouble("lat"), lon=j.getDouble("lon"); String coords=lat+","+lon;
        NotificationManager manager=getSystemService(NotificationManager.class); manager.createNotificationChannel(new NotificationChannel("destinations", "Destinos", NotificationManager.IMPORTANCE_HIGH));
        Intent maps=new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q="+coords)).setPackage("com.google.android.apps.maps"); Intent waze=new Intent(Intent.ACTION_VIEW, Uri.parse("https://waze.com/ul?ll="+coords+"&navigate=yes")).setPackage("com.waze");
        int flags=android.app.PendingIntent.FLAG_UPDATE_CURRENT | (android.os.Build.VERSION.SDK_INT >= 23 ? android.app.PendingIntent.FLAG_IMMUTABLE : 0);
        Notification notice=new Notification.Builder(this, "destinations").setSmallIcon(android.R.drawable.ic_dialog_map).setContentTitle("Navegar a " + name).setAutoCancel(true).setPriority(Notification.PRIORITY_HIGH).addAction(new Notification.Action.Builder(null, "Google Maps", android.app.PendingIntent.getActivity(this, 101, maps, flags)).build()).addAction(new Notification.Action.Builder(null, "Waze", android.app.PendingIntent.getActivity(this, 102, waze, flags)).build()).build();
        manager.notify(25, notice); post(n, host, "/pending/ack", new JSONObject().put("id", id).toString().getBytes(StandardCharsets.UTF_8), "application/json", null, null);
    } catch (Exception e) { Log.d("SentraCompanion", "Destino pendiente no disponible"); } }); }
    private void sendHeartbeat(Network n, String host) { worker.execute(() -> { if (network != n) return; try { JSONObject j = new JSONObject().put("proxyPort", proxy == null ? 0 : 8766); post(n, host, "/now", j.toString().getBytes(StandardCharsets.UTF_8), "application/json", null, null); } catch (Exception ignored) {} }); }
    static void navChanged() { CarService s = instance; if (s != null) s.handler.post(s::sendNav); }
    private byte[] lastIcon; private boolean iconSent;
    private void sendNav() { final Network n = network; final String host = gateway; final MusicListener.Nav nav = MusicListener.nav; if (n == null) return; worker.execute(() -> { if (network != n) return; try {
        JSONObject j = new JSONObject().put("active", nav != null); if (nav != null) { j.put("app", nav.app).put("title", nav.title).put("text", nav.text).put("subText", nav.subText); }
        post(n, host, "/nav", j.toString().getBytes(StandardCharsets.UTF_8), "application/json", null, null);
        byte[] icon = nav == null ? null : nav.icon; if (!iconSent || !java.util.Arrays.equals(icon, lastIcon)) { post(n, host, "/navicon", icon == null ? new byte[0] : icon, "image/png", null, null); lastIcon = icon; iconSent = true; }
    } catch (Exception e) { Log.d("SentraCompanion", "No se pudo enviar navegación"); } }); }
    private static String str(MediaMetadata m, String key) { String v = m.getString(key); return v == null ? "" : v; }
    private byte[] artwork(MediaMetadata m, Network network) {
        Bitmap bitmap = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
        if (bitmap == null) bitmap = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
        if (bitmap == null) {
            String uri = m.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI);
            if (uri != null) try {
                Uri u = Uri.parse(uri);
                if ("content".equals(u.getScheme()) || "android.resource".equals(u.getScheme())) {
                    try (InputStream in = getContentResolver().openInputStream(u)) { if (in != null) bitmap = BitmapFactory.decodeStream(in); }
                } else if ("https".equals(u.getScheme()) || "http".equals(u.getScheme())) {
                    HttpURLConnection image = (HttpURLConnection) network.openConnection(new URL(uri));
                    try {
                        image.setConnectTimeout(4000); image.setReadTimeout(4000);
                        if (image.getResponseCode() == 200 && image.getContentLength() <= 2 * 1024 * 1024) {
                            try (InputStream in = image.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                                byte[] chunk = new byte[8192]; int count;
                                while ((count = in.read(chunk)) != -1) {
                                    if (out.size() + count > 2 * 1024 * 1024) throw new java.io.IOException("portada grande");
                                    out.write(chunk, 0, count);
                                }
                                byte[] data = out.toByteArray(); bitmap = BitmapFactory.decodeByteArray(data, 0, data.length);
                            }
                        }
                    } finally { image.disconnect(); }
                }
            } catch (Exception e) { Log.w("SentraCompanion", "No se pudo leer la portada", e); }
        }
        if (bitmap == null) return null;
        int side = Math.max(bitmap.getWidth(), bitmap.getHeight());
        Bitmap scaled = side <= 600 ? bitmap : Bitmap.createScaledBitmap(bitmap, Math.max(1, Math.round(bitmap.getWidth() * 600f / side)), Math.max(1, Math.round(bitmap.getHeight() * 600f / side)), true);
        ByteArrayOutputStream out = new ByteArrayOutputStream(); boolean ok = scaled.compress(Bitmap.CompressFormat.JPEG, 85, out);
        if (scaled != bitmap) scaled.recycle(); return ok ? out.toByteArray() : null;
    }
    private static byte[] post(Network network, String host, String path, byte[] bytes, String type, String artist, String title) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) network.openConnection(new URL("http://" + host + ":8765" + path));
        try {
            conn.setConnectTimeout(2500); conn.setReadTimeout(4000); conn.setRequestMethod("POST"); conn.setDoOutput(true); conn.setFixedLengthStreamingMode(bytes.length); conn.setRequestProperty("Content-Type", type);
            if (artist != null) { conn.setRequestProperty("X-Artist", URLEncoder.encode(artist, "UTF-8")); conn.setRequestProperty("X-Title", URLEncoder.encode(title, "UTF-8")); }
            try (OutputStream out = conn.getOutputStream()) { out.write(bytes); }
            if (conn.getResponseCode() != 200) throw new java.io.IOException("HTTP " + conn.getResponseCode());
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[1024]; int count; while ((count = in.read(buffer)) != -1) { if (out.size() + count > 8192) throw new java.io.IOException("respuesta larga"); out.write(buffer, 0, count); } return out.toByteArray();
            }
        } finally { conn.disconnect(); }
    }
    @Override public void onDestroy() { instance = null; handler.removeCallbacksAndMessages(null); if (callback != null) disconnect(); worker.shutdownNow(); super.onDestroy(); }
    @Override public IBinder onBind(Intent i) { return null; }
}
