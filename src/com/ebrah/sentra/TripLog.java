package com.ebrah.sentra;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.*;
import android.location.Location;
import android.location.LocationManager;
import android.os.SystemClock;
import android.util.Log;
import java.io.*;
import java.util.*;
import java.util.regex.*;

/** Registro privado; el proveedor es la única interfaz entre aplicaciones. */
final class TripLog extends SQLiteOpenHelper {
    private volatile boolean running = true;
    private volatile String phone = "", phoneName = "Sin teléfono";
    private Process logs;
    private Thread sampler, watcher;
    private long trip, lastSample, lastRunning, lastUpdate, previousTime;
    private int previousSpeed = -1;
    private double km, liters, maxSpeed, maxRpm, idle;
    private int accel, brake;
    private String driver = "", knownCodes = "";
    private boolean hot;
    TripLog(Context c) { super(c, "bitacora.db", null, 1); }
    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE drivers(addr TEXT PRIMARY KEY, bt_name TEXT, name TEXT, first_seen INTEGER, last_seen INTEGER)");
        db.execSQL("CREATE TABLE trips(id INTEGER PRIMARY KEY AUTOINCREMENT, start INTEGER, end INTEGER, driver_addr TEXT, km REAL, liters REAL, max_speed REAL, max_rpm REAL, avg_speed REAL, idle_s REAL, harsh_accel INTEGER, harsh_brake INTEGER, codes TEXT, start_lat REAL, start_lon REAL, end_lat REAL, end_lon REAL)");
        db.execSQL("CREATE TABLE samples(trip_id INTEGER, t INTEGER, speed REAL, rpm REAL, coolant REAL, load REAL, throttle REAL, fuel_rate REAL, kml_now REAL, volts REAL, fuel_level REAL, lat REAL, lon REAL, driver_addr TEXT)");
        db.execSQL("CREATE TABLE events(trip_id INTEGER, t INTEGER, type TEXT, detail TEXT)");
        db.execSQL("CREATE INDEX samples_trip ON samples(trip_id,t)");
        db.execSQL("CREATE INDEX events_trip ON events(trip_id,t)");
    }
    @Override public void onUpgrade(SQLiteDatabase db, int old, int version) { }
    void start(Context context) {
        final Context c = context.getApplicationContext();
        sampler = new Thread(() -> { recover(); while (running) { try { tick(c); Thread.sleep(250); } catch (InterruptedException e) { break; } catch (Exception e) { Log.w("SentraBitacora", "Registro", e); } } }, "Bitacora");
        sampler.start();
        watcher = new Thread(this::watchPhone, "BitacoraBluetooth"); watcher.start();
    }
    void stop() { running = false; if (logs != null) logs.destroy(); if (sampler != null) sampler.interrupt(); if (watcher != null) watcher.interrupt(); }
    private void recover() {
        SQLiteDatabase db = getWritableDatabase();
        db.execSQL("UPDATE trips SET end=COALESCE((SELECT MAX(t) FROM samples WHERE trip_id=trips.id),start) WHERE end IS NULL");
        db.execSQL("DELETE FROM samples WHERE trip_id IN (SELECT id FROM trips WHERE end < ?)", new Object[]{System.currentTimeMillis()-365L*86400000L});
    }
    private void watchPhone() {
        Pattern p = Pattern.compile("send_(hfp|a2dp)_connect_status.*?connect\\((\\d+)\\).*?addr\\(([0-9A-Fa-f:]{12,17})\\).*?name\\((.*?)\\)", Pattern.CASE_INSENSITIVE);
        Map<String,String> active = new LinkedHashMap<>();
        while (running) {
            try {
                logs = new ProcessBuilder("logcat", "-v", "raw", "blink:D", "*:S").redirectErrorStream(true).start();
                BufferedReader reader = new BufferedReader(new InputStreamReader(logs.getInputStream())); String line;
                while (running && (line = reader.readLine()) != null) {
                    Matcher m = p.matcher(line); if (!m.find()) continue;
                    String addr = m.group(3).replace(":", "").toUpperCase(Locale.ROOT), key = m.group(1).toLowerCase(Locale.ROOT)+":"+addr;
                    synchronized (this) {
                        if ("1".equals(m.group(2))) active.put(key, m.group(4)); else active.remove(key);
                        if (active.isEmpty()) { phone = ""; phoneName = "Sin teléfono"; }
                        else { String last = null; for (String k : active.keySet()) last = k; phone = last.substring(last.indexOf(':')+1); phoneName = active.get(last); }
                    }
                }
            } catch (Exception e) { Log.w("SentraBitacora", "No se pudo leer Bluetooth", e); }
            synchronized (this) { active.clear(); phone = ""; phoneName = "Sin teléfono"; }
            try { Thread.sleep(5000); } catch (InterruptedException e) { break; }
        }
    }
    private Location location(Context c) {
        try { Location l = c.getSystemService(LocationManager.class).getLastKnownLocation(LocationManager.GPS_PROVIDER); return l != null && System.currentTimeMillis()-l.getTime() < 120000 ? l : null; } catch (SecurityException e) { return null; }
    }
    private void event(SQLiteDatabase db, long t, String type, String detail) { ContentValues v = new ContentValues(); v.put("trip_id", trip); v.put("t", t); v.put("type", type); v.put("detail", detail); db.insert("events", null, v); }
    private static void number(ContentValues v, String key, double n, boolean valid) { if (valid) v.put(key,n); else v.putNull(key); }
    private void tick(Context c) {
        long now = System.currentTimeMillis(), elapsed = SystemClock.elapsedRealtime(); ObdService.Data d = ObdService.last();
        boolean fresh = d.connected && d.updatedAt > 0 && elapsed-d.updatedAt >= 0 && elapsed-d.updatedAt < 5000;
        SQLiteDatabase db = getWritableDatabase();
        if (trip != 0 && elapsed-lastRunning > 180000) { closeTrip(db); }
        if (trip == 0 && fresh && d.rpm > 0) {
            ContentValues v = new ContentValues(); v.put("start", now); synchronized(this) { driver=phone; } v.put("driver_addr", driver);
            Location l = location(c); if (l != null) { v.put("start_lat",l.getLatitude()); v.put("start_lon",l.getLongitude()); }
            trip=db.insertOrThrow("trips",null,v); km=liters=maxSpeed=maxRpm=idle=0; accel=brake=0; knownCodes=""; hot=false; previousSpeed=-1; previousTime=0; lastSample=0; lastUpdate=0; lastRunning=elapsed;
            db.execSQL("DELETE FROM samples WHERE trip_id IN (SELECT id FROM trips WHERE end < ?)", new Object[]{now-365L*86400000L});
        }
        if (trip == 0) return;
        if (fresh && d.rpm > 0) lastRunning=elapsed;
        if (!fresh || d.updatedAt == lastUpdate) return;
        long dt = previousTime == 0 ? 0 : d.updatedAt-previousTime;
        if (dt > 0 && dt < 5000) {
            if (d.speed >= 0) km += d.speed * dt / 3600000.0;
            if (d.fuelRate >= 0) liters += d.fuelRate * dt / 3600000.0;
            if (d.rpm > 0 && d.speed == 0) idle += dt/1000.0;
            if (dt <= 1000 && previousSpeed >= 0 && d.speed >= 0 && Math.abs(d.speed-previousSpeed)>12) {
                if (d.speed > previousSpeed) { accel++; event(db,now,"accel", previousSpeed+" → "+d.speed+" km/h"); }
                else { brake++; event(db,now,"brake", previousSpeed+" → "+d.speed+" km/h"); }
            }
        }
        previousSpeed=d.speed; previousTime=d.updatedAt; lastUpdate=d.updatedAt;
        maxSpeed=Math.max(maxSpeed,d.speed); maxRpm=Math.max(maxRpm,d.rpm);
        String p, n; synchronized(this) { p=phone; n=phoneName; }
        ContentValues dv=new ContentValues(); dv.put("addr",p); dv.put("bt_name",n); dv.put("name",n); dv.put("first_seen",now); dv.put("last_seen",now); db.insertWithOnConflict("drivers",null,dv,SQLiteDatabase.CONFLICT_IGNORE);
        dv.clear(); dv.put("bt_name",n); dv.put("last_seen",now); db.update("drivers",dv,"addr=?",new String[]{p});
        if (!p.equals(driver)) { driver=p; event(db,now,"driver",n); }
        if (d.codesRead) for (String code:d.codes) if (!Arrays.asList(knownCodes.split(",")).contains(code)) { knownCodes += (knownCodes.isEmpty()?"":",")+code; event(db,now,"code",code); }
        if (d.coolant != Integer.MIN_VALUE) { if (d.coolant >= 105 && !hot) event(db,now,"hot",d.coolant+" °C"); hot=d.coolant>=105; }
        if (lastSample != 0 && elapsed-lastSample < 2000) return;
        lastSample=elapsed; Location l=location(c); ContentValues s=new ContentValues(); s.put("trip_id",trip); s.put("t",now); s.put("driver_addr",driver);
        number(s,"speed",d.speed,d.speed>=0); number(s,"rpm",d.rpm,d.rpm>=0); number(s,"coolant",d.coolant,d.coolant!=Integer.MIN_VALUE); number(s,"load",d.load,d.load>=0); number(s,"throttle",d.throttle,d.throttle>=0); number(s,"fuel_rate",d.fuelRate,d.fuelRate>=0); number(s,"kml_now",d.kmlNow,d.kmlNow>=0); number(s,"volts",d.volts,d.volts>=0); number(s,"fuel_level",d.fuelLevel,d.fuelLevel>=0); if(l!=null){s.put("lat",l.getLatitude());s.put("lon",l.getLongitude());} db.insertOrThrow("samples",null,s);
        ContentValues v=new ContentValues(); v.put("km",km); v.put("liters",liters); v.put("max_speed",maxSpeed); v.put("max_rpm",maxRpm); v.put("idle_s",idle); v.put("harsh_accel",accel); v.put("harsh_brake",brake); v.put("codes",knownCodes); if(l!=null){v.put("end_lat",l.getLatitude());v.put("end_lon",l.getLongitude());} db.update("trips",v,"id=?",new String[]{Long.toString(trip)});
    }
    private void closeTrip(SQLiteDatabase db) { db.execSQL("UPDATE trips SET end=COALESCE((SELECT MAX(t) FROM samples WHERE trip_id=?),start), avg_speed=CASE WHEN (SELECT MAX(t) FROM samples WHERE trip_id=?)>start THEN km*3600000.0/((SELECT MAX(t) FROM samples WHERE trip_id=?)-start) ELSE 0 END WHERE id=?",new Object[]{trip,trip,trip,trip}); trip=0; previousTime=0; }
}
