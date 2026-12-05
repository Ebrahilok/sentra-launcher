package com.ebrah.sentra;

import android.content.*;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Solo operaciones concretas; nunca acepta SQL de otra aplicación. */
public final class BitacoraProvider extends ContentProvider {
    private TripLog helper;
    private static final Set<String> TABLES = new HashSet<>(Arrays.asList("drivers", "trips", "samples", "events"));
    @Override public boolean onCreate() { helper=new TripLog(getContext()); return true; }
    private String table(Uri uri) { if (uri.getPathSegments().size()!=1 || !TABLES.contains(uri.getLastPathSegment())) throw new IllegalArgumentException("Ruta inválida"); return uri.getLastPathSegment(); }
    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String order) {
        String t=table(uri); if (projection!=null || selection!=null || args!=null || order!=null) throw new IllegalArgumentException("Consulta inválida");
        Cursor c=helper.getReadableDatabase().query(t,null,null,null,null,null,null); c.setNotificationUri(getContext().getContentResolver(),uri); return c;
    }
    @Override public String getType(Uri uri) { return "vnd.android.cursor.dir/vnd.sentra."+table(uri); }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        if (!"drivers".equals(table(uri)) || !"addr=?".equals(selection) || args==null || args.length!=1 || values==null || values.size()!=1 || !values.containsKey("name") || values.getAsString("name")==null || values.getAsString("name").trim().isEmpty()) throw new IllegalArgumentException("Actualización inválida");
        int count=helper.getWritableDatabase().update("drivers",values,selection,args); getContext().getContentResolver().notifyChange(uri,null); return count;
    }
    @Override public int delete(Uri uri, String selection, String[] args) {
        if (!"trips".equals(table(uri)) || !"id=?".equals(selection) || args==null || args.length!=1) throw new IllegalArgumentException("Borrado inválido");
        SQLiteDatabase db=helper.getWritableDatabase(); int count; db.beginTransaction(); try { try (Cursor c=db.rawQuery("SELECT end FROM trips WHERE id=?",args)) { if (c.moveToFirst() && c.isNull(0)) throw new IllegalArgumentException("No se puede borrar un viaje en curso"); } db.delete("samples","trip_id=?",args); db.delete("events","trip_id=?",args); count=db.delete("trips",selection,args); db.setTransactionSuccessful(); } finally { db.endTransaction(); } getContext().getContentResolver().notifyChange(uri,null); return count;
    }
}
