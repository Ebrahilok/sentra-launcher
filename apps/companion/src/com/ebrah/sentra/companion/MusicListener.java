package com.ebrah.sentra.companion;

import android.content.ComponentName;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;
import android.service.notification.NotificationListenerService;
import android.util.Log;
import java.util.ArrayList;
import java.util.List;

public class MusicListener extends NotificationListenerService {
    static volatile MediaController selected;
    private MediaSessionManager manager;
    private final List<MediaController> controllers = new ArrayList<>();
    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata m) { choose(); }
        @Override public void onPlaybackStateChanged(PlaybackState s) { choose(); }
        @Override public void onSessionDestroyed() { refresh(); }
    };
    private final MediaSessionManager.OnActiveSessionsChangedListener changed = list -> update(list);
    @Override public void onListenerConnected() {
        super.onListenerConnected(); manager = getSystemService(MediaSessionManager.class);
        try { manager.addOnActiveSessionsChangedListener(changed, new ComponentName(this, MusicListener.class)); refresh(); }
        catch (SecurityException e) { Log.w("SentraCompanion", "Sin acceso a sesiones", e); }
    }
    private void refresh() {
        try { if (manager != null) update(manager.getActiveSessions(new ComponentName(this, MusicListener.class))); }
        catch (SecurityException e) { Log.w("SentraCompanion", "Sin acceso a sesiones", e); }
    }
    private void update(List<MediaController> list) {
        for (MediaController c : controllers) c.unregisterCallback(callback);
        controllers.clear(); if (list != null) controllers.addAll(list);
        for (MediaController c : controllers) c.registerCallback(callback);
        choose();
    }
    private void choose() {
        MediaController best = null; int score = -1;
        for (MediaController c : controllers) {
            PlaybackState s = c.getPlaybackState(); boolean playing = s != null && s.getState() == PlaybackState.STATE_PLAYING;
            int value = (playing ? 10 : 0) + ("com.spotify.music".equals(c.getPackageName()) ? 1 : 0);
            if (c.getMetadata() != null && value > score) { best = c; score = value; }
        }
        selected = best; CarService.musicChanged();
    }
    @Override public void onListenerDisconnected() { clear(); super.onListenerDisconnected(); }
    @Override public void onDestroy() { clear(); super.onDestroy(); }
    private void clear() {
        if (manager != null) manager.removeOnActiveSessionsChangedListener(changed);
        for (MediaController c : controllers) c.unregisterCallback(callback);
        controllers.clear(); selected = null; CarService.musicChanged(); manager = null;
    }
}
