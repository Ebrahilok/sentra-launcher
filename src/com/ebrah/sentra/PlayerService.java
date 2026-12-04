package com.ebrah.sentra;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.ContentUris;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.media.AudioAttributes;
import android.media.MediaMetadata;
import android.media.MediaPlayer;
import android.media.session.MediaSession;
import android.media.session.PlaybackState;
import android.net.Uri;
import android.os.IBinder;
import android.provider.MediaStore;

import java.util.ArrayList;
import java.util.List;

/**
 * Built-in music player for songs on the USB stick (or any storage MediaStore indexes).
 * Publishes a MediaSession, so the dashboard's media card shows and controls it like any other app.
 */
public class PlayerService extends Service {
    public static class Song {
        public final long id;
        public final String title, artist;
        public final long duration;
        public final String path;
        Song(long id, String title, String artist, long duration, String path) {
            this.id = id; this.title = title; this.artist = artist; this.duration = duration; this.path = path;
        }
        Uri uri() { return ContentUris.withAppendedId(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, id); }
    }

    static PlayerService instance;
    private static final List<Song> queue = new ArrayList<>();
    private static int index = -1;

    private MediaPlayer player;
    private MediaSession session;

    /** Every song MediaStore knows about, sorted by folder then title. */
    public static List<Song> scan(Context c) {
        List<Song> out = new ArrayList<>();
        String[] cols = {MediaStore.Audio.Media._ID, MediaStore.Audio.Media.TITLE, MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.DURATION, MediaStore.Audio.Media.DATA};
        try (Cursor cur = c.getContentResolver().query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, cols,
                MediaStore.Audio.Media.IS_MUSIC + "!=0", null, MediaStore.Audio.Media.DATA + " ASC")) {
            if (cur != null) while (cur.moveToNext()) {
                String artist = cur.getString(2);
                if (artist == null || artist.equals("<unknown>")) artist = "";
                out.add(new Song(cur.getLong(0), cur.getString(1), artist, cur.getLong(3), cur.getString(4)));
            }
        } catch (Exception ignored) { }
        return out;
    }

    public static void playQueue(Context c, List<Song> songs, int start) {
        queue.clear();
        queue.addAll(songs);
        index = start;
        Intent i = new Intent(c, PlayerService.class).setAction("play");
        c.startForegroundService(i);
    }

    public static Song current() { return index >= 0 && index < queue.size() ? queue.get(index) : null; }

    public static boolean isPlaying() {
        return instance != null && instance.player != null && instance.player.isPlaying();
    }

    public static void stop() { if (instance != null) instance.pause(); }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("player", "Música USB", NotificationManager.IMPORTANCE_MIN));
        startForeground(2, new Notification.Builder(this, "player").setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("Música USB").setOngoing(true).build());
        session = new MediaSession(this, "SentraUSB");
        session.setCallback(new MediaSession.Callback() {
            @Override public void onPlay() { resume(); }
            @Override public void onPause() { pause(); }
            @Override public void onSkipToNext() { skip(1); }
            @Override public void onSkipToPrevious() {
                if (player != null && player.getCurrentPosition() > 4000) { player.seekTo(0); publish(); }
                else skip(-1);
            }
            @Override public void onSeekTo(long pos) { if (player != null) { player.seekTo((int) pos); publish(); } }
        });
        session.setActive(true);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && "play".equals(intent.getAction())) start();
        return START_NOT_STICKY;
    }

    private void start() {
        CarAudio.focusedPkg = null; // USB takes the audio: BT must ask for it again
        Song s = current();
        if (s == null) return;
        if (player != null) player.release();
        player = new MediaPlayer();
        player.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
        try {
            player.setDataSource(this, s.uri());
            player.setOnCompletionListener(mp -> skip(1));
            player.setOnPreparedListener(mp -> { mp.start(); publish(); });
            player.prepareAsync();
        } catch (Exception e) {
            skip(1);
            return;
        }
        session.setMetadata(new MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, s.title)
                .putString(MediaMetadata.METADATA_KEY_ARTIST, s.artist.isEmpty() ? "Memoria USB" : s.artist)
                .putLong(MediaMetadata.METADATA_KEY_DURATION, s.duration)
                .build());
        publish();
    }

    void resume() { if (player != null) { player.start(); publish(); } else start(); }

    void pause() { if (player != null && player.isPlaying()) { player.pause(); publish(); } }

    void skip(int d) {
        if (queue.isEmpty()) return;
        index = (index + d + queue.size()) % queue.size();
        start();
    }

    private void publish() {
        boolean playing = player != null && player.isPlaying();
        long pos = player != null ? player.getCurrentPosition() : 0;
        session.setPlaybackState(new PlaybackState.Builder()
                .setActions(PlaybackState.ACTION_PLAY | PlaybackState.ACTION_PAUSE | PlaybackState.ACTION_PLAY_PAUSE
                        | PlaybackState.ACTION_SKIP_TO_NEXT | PlaybackState.ACTION_SKIP_TO_PREVIOUS | PlaybackState.ACTION_SEEK_TO)
                .setState(playing ? PlaybackState.STATE_PLAYING : PlaybackState.STATE_PAUSED, pos, 1f)
                .build());
    }

    @Override
    public void onDestroy() {
        if (player != null) player.release();
        session.release();
        instance = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
