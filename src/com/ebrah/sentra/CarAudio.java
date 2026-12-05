package com.ebrah.sentra;

import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Talks to the head unit's own Bluetooth module and FM tuner through the broadcasts their system apps use
 * (found by inspecting CHQbt.apk and GalaRadio.apk). See docs/especificaciones.md §5.
 */
public final class CarAudio {
    private CarAudio() { }

    // ── Bluetooth music from the phone (blink module, app com.xygala.bluetooth) ──
    public static final String BT_INFO = "com.acloud.intent.music_info";   // extras music_name / music_artist / music_album
    public static final String BT_STATUS = "com.acloud.intent.play_status"; // byte extra play_status
    public static String btTitle, btArtist, btAlbum;
    public static boolean btPlaying;
    public static long btAt; // elapsedRealtime of last BT event

    // The BT app crashes (NullPointerException in blinkService) if it gets a command before its SDK service
    // is bound, so commands are only sent once it has reported a song (= phone connected and streaming).
    /**
     * The blink module keeps phone audio MUTED until the BT app holds audio focus. The stock launcher asked for it
     * behind the scenes; without this the phone "plays" but nothing is heard (and it pauses itself).
     */
    public static void btFocus(Context c) { send(c, "xy.btmusic.request.focus"); }

    /**
     * Package that holds the head unit's audio, from xy.android.intent.action.mediafocused (null = not seen yet).
     * blinkService answers request.focus by sending the phone a play/pause toggle (Tx MB): asking again while the
     * phone is already playing PAUSES it, blinkService resumes it, and the two loop forever. So focus is only
     * asked when the BT app does not hold it already.
     */
    public static volatile String focusedPkg;
    private static final String BT_PKG = "com.xygala.bluetooth";
    private static long btFocusAskedAt;

    static void btFocusIfNeeded(Context c) {
        if (BT_PKG.equals(focusedPkg)) return;
        long now = SystemClock.elapsedRealtime();
        if (now - btFocusAskedAt < 5000) return; // the answer (mediafocused) may still be on its way
        btFocusAskedAt = now;
        focusedPkg = BT_PKG; // assumed until mediafocused says otherwise
        android.util.Log.i("SentraBT", "request.focus");
        btFocus(c);
    }

    /**
     * Direct link to blinkService, set by MainActivity. Play/pause goes through it as "MA" (the module's play/pause
     * toggle, same path as the steering wheel): xy.android.bt.forcepause only works in one a2dp state and
     * forceplay is the same toggle with extra conditions.
     */
    static BtLink link;
    private static long userPausedAt, autoPlayArmedAt;

    public static void btPlay(Context c) {
        if (btTitle == null) return;
        // blinkService stops the phone ("MB") if it starts playing while the BT app lacks audio focus: ask first
        focusedPkg = BT_PKG;
        btFocus(c);
        // MA is a toggle: once focus is held the phone often resumes by itself, and a blind MA would pause it again
        new Handler(Looper.getMainLooper()).postDelayed(() -> {
            if (btPlaying) android.util.Log.i("SentraBT", "already playing again: no toggle");
            else toggle(c, "xy.android.bt.forceplay");
        }, 300);
    }
    public static void btPause(Context c) {
        if (btTitle == null || !btPlaying) return;
        userPausedAt = SystemClock.elapsedRealtime();
        toggle(c, "xy.android.bt.forcepause");
    }
    private static void toggle(Context c, String fallback) {
        android.util.Log.i("SentraBT", "toggle " + (link != null ? "MA" : fallback));
        if (link != null) link.music(BtLink.TX_PLAY_PAUSE); else send(c, fallback);
    }
    public static void btNext(Context c) { if (btTitle != null) send(c, "xy.android.bt.nextmedia"); }
    public static void btPrev(Context c) { if (btTitle != null) send(c, "xy.android.bt.previousmedia"); }

    /** BT counts as the active source if it reported something in the last 30 minutes and is playing. */
    public static boolean btActive() {
        // playing, or the module answered a song-info request in the last 10 s (phone connected, maybe paused)
        if (btPlaying) return SystemClock.elapsedRealtime() - btAt < 30 * 60_000L;
        return !radioOn && btTitle != null && SystemClock.elapsedRealtime() - btInfoAt < 10_000L;
    }

    // The module sends no position, so elapsed time is counted here from the song change.
    private static long btSongStart, btPausedTotal, btPausedAt;
    private static boolean btInfoSeen;
    public static long btElapsedMs() {
        if (btSongStart == 0) return -1;
        long now = btPlaying ? SystemClock.elapsedRealtime() : (btPausedAt == 0 ? SystemClock.elapsedRealtime() : btPausedAt);
        return now - btSongStart - btPausedTotal;
    }
    private static void btSetPlaying(boolean p) {
        long now = SystemClock.elapsedRealtime();
        if (p && !btPlaying && btPausedAt != 0) { btPausedTotal += now - btPausedAt; btPausedAt = 0; }
        if (!p && btPlaying) btPausedAt = now;
        btPlaying = p;
    }

    /** When blinkService last sent a music command itself (from the log, see watchRadio). */
    public static volatile long btTxAt;

    /** Song length in ms reported by getMusicInfo (0 = unknown). */
    public static int btTotalMs;

    /** New song data, from the music_info broadcast or from BtLink.onInfo (totalMs < 0 = not given). */
    public static volatile long btInfoAt;

    public static void btSetInfo(Context ctx, String title, String artist, String album, int totalMs) {
        if (title == null || title.isEmpty()) return;
        btInfoAt = SystemClock.elapsedRealtime();
        btAt = SystemClock.elapsedRealtime();
        if (!title.equals(btTitle)) {
            // only a change seen while running gives a real start; the first song after a launcher start is mid-way
            btSongStart = btInfoSeen ? btAt : 0; btPausedTotal = 0; btPausedAt = btPlaying ? 0 : btAt;
            btTotalMs = 0;
        }
        btInfoSeen = true;
        btTitle = title;
        btArtist = artist;
        btAlbum = album;
        if (totalMs > 0) btTotalMs = totalMs;
        ctx.getSharedPreferences("bt", Context.MODE_PRIVATE).edit()
                .putString("title", btTitle).putString("artist", btArtist).putString("album", btAlbum).apply();
    }

    public static BroadcastReceiver registerBt(Context c, Runnable onChange) {
        BroadcastReceiver r = new BroadcastReceiver() {
            @Override public void onReceive(Context ctx, Intent i) {
                if (MEDIA_FOCUSED.equals(i.getAction())) {
                    String p = focusedPackage(i);
                    if (p != null) focusedPkg = p;
                    android.util.Log.i("SentraBT", "mediafocused " + focusedPkg + " " + i.getExtras());
                    return;
                }
                btAt = SystemClock.elapsedRealtime();
                if (BT_INFO.equals(i.getAction())) {
                    android.util.Log.i("SentraBT", "music_info " + i.getStringExtra("music_name"));
                    btSetInfo(ctx, i.getStringExtra("music_name"), i.getStringExtra("music_artist"),
                            i.getStringExtra("music_album"), -1);
                } else {
                    Object raw = i.getExtras() == null ? null : i.getExtras().get("play_status");
                    int s = raw instanceof Number ? ((Number) raw).intValue() : -1;
                    android.util.Log.i("SentraBT", "play_status=" + raw);
                    btSetPlaying(s == 1);
                    long now = SystemClock.elapsedRealtime();
                    if (btPlaying) {
                        radioOn = false;
                        if (btSongStart == 0) btSongStart = btAt;
                        // played from the phone while the BT app had no focus: it will be stopped in ~100 ms,
                        // so remember to start it again once focus is held
                        if (!BT_PKG.equals(focusedPkg)) autoPlayArmedAt = now;
                        btFocusIfNeeded(ctx);
                    } else if (s == 2) {
                        // the BT app abandons audio focus on every pause (blinkService continueFlag)
                        focusedPkg = null;
                        boolean stoppedByBtApp = now - autoPlayArmedAt < 1500 && now - userPausedAt > 3000;
                        autoPlayArmedAt = 0;
                        if (stoppedByBtApp) {
                            android.util.Log.i("SentraBT", "stopped by the BT app for lack of focus: playing again");
                            btFocusAskedAt = 0;
                            btPlay(ctx);
                        }
                    }
                }
                onChange.run();
            }
        };
        // last song survives launcher restarts (the module only repeats it on the next song change)
        android.content.SharedPreferences p = c.getSharedPreferences("bt", Context.MODE_PRIVATE);
        if (btTitle == null) { btTitle = p.getString("title", null); btArtist = p.getString("artist", null); btAlbum = p.getString("album", null); }
        IntentFilter f = new IntentFilter(BT_INFO);
        f.addAction(BT_STATUS);
        f.addAction(MEDIA_FOCUSED);
        c.registerReceiver(r, f);
        return r;
    }

    private static final String MEDIA_FOCUSED = "xy.android.intent.action.mediafocused";

    /** The extra's name is not known, so take whichever string extra looks like a package name. */
    private static String focusedPackage(Intent i) {
        if (i.getExtras() == null) return null;
        for (String k : i.getExtras().keySet()) {
            Object v = i.getExtras().get(k);
            if (v instanceof String && ((String) v).contains(".")) return (String) v;
        }
        return null;
    }

    // ── FM tuner (com.acloud.stub.extradio) ──
    private static final ComponentName RADIO_SERVICE =
            new ComponentName("com.acloud.stub.extradio", "com.radio.service.RadioService");
    public static volatile int radioFreq; // kHz, e.g. 100100
    public static volatile boolean radioOn;
    private static Thread watcher;

    /**
     * The radio service tunes on its own when asked through ACTION_CONTROL_RADIO ("method" extra; see
     * docs/especificaciones.md §5.2): method_open opens the tuner on the last station and routes its audio, so the
     * radio screen (QtActivity) never has to be shown. forceplay then takes the audio focus.
     */
    public static void radioStart(Context c) {
        PlayerService.stop();
        btPause(c);
        focusedPkg = null;
        radioControl(c, "method_open", -1);
        new Handler(Looper.getMainLooper()).postDelayed(() -> send(c, "xy.fmradio.forceplay"), 300);
        radioOn = true;
    }

    /** Tunes to a frequency in kHz (100100 = 100.1 MHz) without opening the radio screen. */
    public static void radioTune(Context c, int kHz) { radioControl(c, "method_setFreq", kHz); }

    private static void radioControl(Context c, String method, int freq) {
        Intent i = new Intent("com.android.xygala.ACTION_CONTROL_RADIO").setComponent(RADIO_SERVICE)
                .putExtra("method", method);
        if (freq > 0) i.putExtra("param_freq", freq);
        try { c.startService(i); } catch (Exception e) { android.util.Log.w("SentraRadio", "radio " + method, e); }
    }

    public static void radioStop(Context c) { send(c, "xy.android.forcepause"); radioOn = false; }
    public static void radioNextStation(Context c) { send(c, "xy.android.fmradio.frd"); }
    public static void radioPrevStation(Context c) { send(c, "xy.android.fmradio.rev"); }
    public static void radioStepUp(Context c) { send(c, "xy.android.seek_next"); }
    public static void radioStepDown(Context c) { send(c, "xy.android.seek_prev"); }

    /**
     * The tuner only reports its frequency in the system log ("radio_setfreq 100100"), so we follow the log.
     * Needs android.permission.READ_LOGS, granted once with adb (see README).
     */
    public static synchronized void watchRadio(Runnable onChange) {
        if (watcher != null) return;
        final Pattern p = Pattern.compile("(?:radio_setfreq|set freq|\"Freq\":)\\s*(\\d{5,6})");
        final Handler h = new Handler(Looper.getMainLooper());
        watcher = new Thread(() -> {
            // last known frequency from the log history, then follow new lines
            for (String[] cmd : new String[][]{
                    {"logcat", "-d", "-v", "raw", "McuRadio:D", "ExtRadio:I", "*:S"},
                    {"logcat", "-v", "raw", "-T", "1", "McuRadio:D", "ExtRadio:I", "blinkService:D", "*:S"}}) {
                try {
                    Process proc = Runtime.getRuntime().exec(cmd);
                    BufferedReader in = new BufferedReader(new InputStreamReader(proc.getInputStream()));
                    String line;
                    int n = 0;
                    while ((line = in.readLine()) != null) {
                        n++;
                        // blinkService writing a music command to the module (MA play/pause, MD next, ME prev)
                        if (line.startsWith("Tx=======M")) btTxAt = SystemClock.elapsedRealtime();
                        Matcher m = p.matcher(line);
                        if (m.find()) {
                            int f = Integer.parseInt(m.group(1));
                            if (f >= 87000 && f <= 108500 && f != radioFreq) {
                                radioFreq = f;
                                h.post(onChange);
                            }
                        }
                    }
                    android.util.Log.i("SentraRadio", "logcat ended " + cmd[1] + " lines=" + n + " exit=" + proc.waitFor());
                } catch (Exception e) { android.util.Log.w("SentraRadio", "logcat failed", e); }
            }
            watcher = null;
        }, "radio-log");
        watcher.setDaemon(true);
        watcher.start();
    }

    private static void send(Context c, String action) { c.sendBroadcast(new Intent(action)); }
}
