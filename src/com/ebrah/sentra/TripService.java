package com.ebrah.sentra;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.IBinder;
import android.os.Looper;

/** Always-on GPS odometer: adds up kilometres driven since the last fill-up, even when the launcher is hidden. */
public class TripService extends Service implements LocationListener {
    static final String PREFS = "trip";
    static final String KM = "kmSinceFull", LITERS = "litersSinceFull", LAST_KML = "lastKml",
            BASELINE = "hasBaseline", TOTAL_KM = "totalKm", TOTAL_L = "totalL";
    static final String ODO_KM = "odoKm";
    static final float TANK_LITERS = 50f; // Nissan Sentra 2015

    private Location last;
    private SharedPreferences prefs;

    public static void start(Context c) {
        try { c.startForegroundService(new Intent(c, TripService.class)); } catch (Exception ignored) { }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("trip", "Odómetro GPS", NotificationManager.IMPORTANCE_MIN));
        Notification n = new Notification.Builder(this, "trip")
                .setSmallIcon(R.drawable.ic_launcher)
                .setContentTitle("Midiendo km para calcular km/l")
                .setOngoing(true)
                .build();
        startForeground(1, n);
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
            LocationManager lm = getSystemService(LocationManager.class);
            try {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, this, Looper.getMainLooper());
            } catch (Exception ignored) { }
        }
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) { return START_STICKY; }

    @Override
    public void onLocationChanged(Location l) {
        if (!l.hasAccuracy() || l.getAccuracy() > 35) return;
        if (last != null) {
            long dt = (l.getElapsedRealtimeNanos() - last.getElapsedRealtimeNanos()) / 1_000_000L;
            float d = last.distanceTo(l);
            boolean moving = (l.hasSpeed() && l.getSpeed() > 1.5f) || d > 15;
            // ignore GPS jumps (> ~250 km/h) and long gaps
            if (moving && dt > 0 && dt < 15000 && d / (dt / 1000f) < 70f) {
                float km = d / 1000f;
                prefs.edit().putFloat(KM, prefs.getFloat(KM, 0f) + km)
                        .putFloat(ODO_KM, prefs.getFloat(ODO_KM, 0f) + km).apply();
            } else if (!moving) {
                return; // keep the old anchor while parked so GPS drift doesn't add up
            }
        }
        last = l;
    }

    @Override public void onStatusChanged(String p, int s, Bundle e) { }
    @Override public void onProviderEnabled(String p) { }
    @Override public void onProviderDisabled(String p) { }

    @Override
    public void onDestroy() {
        getSystemService(LocationManager.class).removeUpdates(this);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) { return null; }
}
