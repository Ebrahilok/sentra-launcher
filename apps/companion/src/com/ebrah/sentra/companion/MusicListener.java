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
    static volatile Nav nav;
    static final class Nav { String app, title, text, subText; byte[] icon; }
    @Override public void onNotificationPosted(android.service.notification.StatusBarNotification n) { refreshNav(); }
    @Override public void onNotificationRemoved(android.service.notification.StatusBarNotification n) { refreshNav(); }
    private void refreshNav() {
        Nav found = null;
        try { android.service.notification.StatusBarNotification[] all = getActiveNotifications();
            if (all != null) for (android.service.notification.StatusBarNotification item : all) {
                String pkg = item.getPackageName(); android.app.Notification n = item.getNotification();
                if ((!pkg.equals("com.google.android.apps.maps") && !pkg.equals("com.waze")) || !(android.app.Notification.CATEGORY_NAVIGATION.equals(n.category) || (n.flags & android.app.Notification.FLAG_ONGOING_EVENT) != 0)) continue;
                Nav x = new Nav(); x.app = pkg; x.title = value(n.extras, android.app.Notification.EXTRA_TITLE); x.text = value(n.extras, android.app.Notification.EXTRA_TEXT); x.subText = value(n.extras, android.app.Notification.EXTRA_SUB_TEXT);
                try { android.os.Parcelable large = n.extras.getParcelable(android.app.Notification.EXTRA_LARGE_ICON); android.graphics.Bitmap b = large instanceof android.graphics.Bitmap ? (android.graphics.Bitmap) large : null; if (b == null && n.getLargeIcon() != null) { android.graphics.drawable.Drawable d = n.getLargeIcon().loadDrawable(this); if (d != null) { int w = Math.max(1, Math.min(128, d.getIntrinsicWidth())); int h = Math.max(1, Math.min(128, d.getIntrinsicHeight())); b = android.graphics.Bitmap.createBitmap(w, h, android.graphics.Bitmap.Config.ARGB_8888); android.graphics.Canvas c = new android.graphics.Canvas(b); d.setBounds(0, 0, w, h); d.draw(c); } }
                    if (b != null) { int side = Math.max(b.getWidth(), b.getHeight()); if (side > 128) b = android.graphics.Bitmap.createScaledBitmap(b, Math.max(1, b.getWidth()*128/side), Math.max(1, b.getHeight()*128/side), true); java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream(); b.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, out); x.icon = out.toByteArray(); }
                } catch (Exception ignored) {} found = x; break;
            }
        } catch (RuntimeException e) { Log.w("SentraCompanion", "No se pudieron leer notificaciones", e); }
        nav = found; CarService.navChanged();
    }
    private static String value(android.os.Bundle b, String key) { CharSequence v = b.getCharSequence(key); return v == null ? "" : v.toString(); }
    private MediaSessionManager manager;
    private final List<MediaController> controllers = new ArrayList<>();
    private final MediaController.Callback callback = new MediaController.Callback() {
        @Override public void onMetadataChanged(MediaMetadata m) { choose(); }
        @Override public void onPlaybackStateChanged(PlaybackState s) { choose(); }
        @Override public void onSessionDestroyed() { refresh(); }
    };
    private final MediaSessionManager.OnActiveSessionsChangedListener changed = list -> update(list);
    @Override public void onListenerConnected() {
        super.onListenerConnected(); refreshNav(); manager = getSystemService(MediaSessionManager.class);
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
        controllers.clear(); selected = null; nav = null; CarService.navChanged(); CarService.musicChanged(); manager = null;
    }
}
