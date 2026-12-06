package com.ebrah.sentra;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.LruCache;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Locale;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;

final class ArtCache {
    private static final String TAG = "SentraArt";
    private static final int MAX_BYTES = 2 * 1024 * 1024;
    private static final int MAX_SIDE = 600;
    private static final long MISS_TTL = TimeUnit.DAYS.toMillis(7);
    private static final LruCache<String, Bitmap> MEMORY = new LruCache<>(8);
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(
            1, 1, 0L, TimeUnit.MILLISECONDS, new LinkedBlockingQueue<>());
    private static long generation;

    private ArtCache() { }

    private static String normalize(String value) {
        if (value == null) return "";
        return Normalizer.normalize(value, Normalizer.Form.NFD)
                .toLowerCase(Locale.ROOT)
                .replaceAll("\\p{M}+", "")
                .replaceAll("\\([^)]*\\)|\\[[^]]*\\]", " ")
                .replaceFirst("\\s+[-–—]\\s*remaster.*$", "")
                .replaceFirst("\\b(?:feat\\.?|ft\\.?|featuring)(?=\\s|$).*$", "")
                .replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
    }

    static String key(String artist, String title) {
        String track = normalize(title);
        return track.isEmpty() ? "" : normalize(artist) + "|" + track;
    }

    private static File file(Context c, String key) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-1").digest(key.getBytes(StandardCharsets.UTF_8));
            StringBuilder name = new StringBuilder();
            for (byte b : hash) {
                name.append(Character.forDigit((b & 0xff) >>> 4, 16));
                name.append(Character.forDigit(b & 0xf, 16));
            }
            return new File(new File(c.getFilesDir(), "art"), name + ".jpg");
        } catch (NoSuchAlgorithmException e) {
            throw new AssertionError(e);
        }
    }

    static Bitmap get(Context c, String artist, String title) {
        String key = key(artist, title);
        if (key.isEmpty()) return null;
        Bitmap bitmap = MEMORY.get(key);
        if (bitmap == null) {
            File file = file(c, key);
            if (file.length() > 0) {
                bitmap = BitmapFactory.decodeFile(file.getPath());
                if (bitmap != null) MEMORY.put(key, bitmap);
            }
        }
        Log.d(TAG, bitmap == null ? "miss" : "hit");
        return bitmap;
    }

    static synchronized void put(Context c, String artist, String title, byte[] jpeg) throws IOException {
        String k = key(artist, title);
        if (k.isEmpty() || jpeg == null || jpeg.length > MAX_BYTES) throw new IOException("portada inválida");
        Bitmap bitmap = decode(jpeg);
        File target = file(c, k);
        File dir = target.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("caché no disponible");
        File temp = File.createTempFile("received-", ".tmp", dir);
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                if (!bitmap.compress(Bitmap.CompressFormat.JPEG, 85, out)) throw new IOException("JPEG inválido");
            }
            if (!temp.renameTo(target)) throw new IOException("no se pudo guardar la portada");
            MEMORY.put(k, bitmap);
            // Invalidates an in-flight internet lookup so it cannot overwrite the phone image.
            discardPending();
        } finally { temp.delete(); }
    }

    static boolean online(Context c) {
        if (CompanionServer.proxy() != null) return true;
        ConnectivityManager cm = c.getSystemService(ConnectivityManager.class);
        if (cm == null) return false;
        NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
        return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    static synchronized void discardPending() {
        generation++;
        WORKER.getQueue().clear();
    }

    static void fetch(Context c, String artist, String title, Runnable onReady) {
        fetch(c, artist, title, onReady, null);
    }

    static synchronized void fetch(Context c, String artist, String title, Runnable onReady, Runnable onOffline) {
        discardPending();
        String key = key(artist, title);
        if (key.isEmpty()) return;
        Context app = c.getApplicationContext();
        long request = generation;
        WORKER.execute(() -> load(app, artist, title, key, request, onReady, onOffline));
    }

    private static synchronized boolean current(long request) {
        return request == generation;
    }

    private static void load(Context c, String artist, String title, String key, long request, Runnable onReady, Runnable onOffline) {
        File target = file(c, key);
        long stamp = target.lastModified();
        if (target.length() > 0 || (stamp > 0 && System.currentTimeMillis() - stamp < MISS_TTL)) return;
        if (!current(request)) return;
        if (!online(c)) {
            notifyReady(request, onOffline);
            return;
        }
        try {
            Log.d(TAG, "fetch");
            String term = (artist == null ? "" : artist.trim() + " ") + title.trim();
            byte[] json = download("https://itunes.apple.com/search?media=music&entity=song&limit=5&term="
                    + URLEncoder.encode(term, "UTF-8"), request);
            JSONArray results = new JSONObject(new String(json, StandardCharsets.UTF_8)).getJSONArray("results");
            String url = artwork(results, artist, title);
            Bitmap image = url.isEmpty() ? null : decode(download(url.replace("100x100", "600x600"), request));
            if (current(request)) store(target, image, key, request);
        } catch (IOException | JSONException e) {
            if (current(request)) Log.d(TAG, e instanceof JSONException ? "fail respuesta" : "fail descarga o caché");
        }
        notifyReady(request, onReady);
    }

    private static void notifyReady(long request, Runnable onReady) {
        if (onReady == null) return;
        MAIN.post(() -> {
            if (current(request)) onReady.run();
        });
    }

    private static String artwork(JSONArray results, String artist, String title) throws JSONException {
        if (results.length() == 0) return "";
        String wantedArtist = normalize(artist), wantedTitle = normalize(title);
        for (int i = 0; i < results.length(); i++) {
            JSONObject result = results.getJSONObject(i);
            String url = result.optString("artworkUrl100");
            if (!url.isEmpty() && similar(wantedTitle, normalize(result.optString("trackName")))
                    && (wantedArtist.isEmpty() || similar(wantedArtist, normalize(result.optString("artistName"))))) {
                return url;
            }
        }
        return results.getJSONObject(0).optString("artworkUrl100");
    }

    private static boolean similar(String a, String b) {
        return a.equals(b) || (!a.isEmpty() && !b.isEmpty()
                && (a.startsWith(b + " ") || b.startsWith(a + " ")));
    }

    private static byte[] download(String address, long request) throws IOException {
        URL url = new URL(address);
        if (!"https".equals(url.getProtocol()) || !current(request)) throw new IOException();
        java.net.Proxy proxy = CompanionServer.proxy();
        HttpURLConnection conn = (HttpURLConnection) (proxy == null ? url.openConnection() : url.openConnection(proxy));
        conn.setConnectTimeout(5000);
        conn.setReadTimeout(5000);
        try {
            if (conn.getResponseCode() != HttpURLConnection.HTTP_OK || conn.getContentLength() > MAX_BYTES) {
                throw new IOException();
            }
            try (InputStream in = conn.getInputStream(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
                byte[] buffer = new byte[8192];
                int count;
                while ((count = in.read(buffer)) != -1) {
                    if (!current(request) || out.size() + count > MAX_BYTES) throw new IOException();
                    out.write(buffer, 0, count);
                }
                return out.toByteArray();
            }
        } finally {
            conn.disconnect();
        }
    }

    private static Bitmap decode(byte[] bytes) throws IOException {
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        int side = Math.max(options.outWidth, options.outHeight);
        options.inSampleSize = 1;
        while ((long) side > (long) MAX_SIDE * options.inSampleSize) options.inSampleSize *= 2;
        options.inJustDecodeBounds = false;
        Bitmap image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length, options);
        if (image == null) throw new IOException();
        int largest = Math.max(image.getWidth(), image.getHeight());
        if (largest <= MAX_SIDE) return image;
        Bitmap scaled = Bitmap.createScaledBitmap(image,
                Math.max(1, Math.round(image.getWidth() * (MAX_SIDE / (float) largest))),
                Math.max(1, Math.round(image.getHeight() * (MAX_SIDE / (float) largest))), true);
        image.recycle();
        return scaled;
    }

    private static void store(File target, Bitmap image, String key, long request) throws IOException {
        File dir = target.getParentFile();
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException();
        File temp = new File(dir, "art.tmp");
        try {
            try (FileOutputStream out = new FileOutputStream(temp)) {
                if (image != null && !image.compress(Bitmap.CompressFormat.JPEG, 85, out)) throw new IOException();
            }
            synchronized (ArtCache.class) {
                if (!current(request)) return;
                if (!temp.renameTo(target)) throw new IOException();
                if (image != null) MEMORY.put(key, image);
            }
        } finally {
            temp.delete();
        }
        File[] files = dir.listFiles((folder, name) -> name.endsWith(".jpg"));
        if (files == null || files.length <= 400) return;
        Arrays.sort(files, Comparator.comparingLong(File::lastModified));
        for (int i = 0; i < files.length - 400; i++) files[i].delete();
    }
}
