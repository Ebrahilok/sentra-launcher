package com.ebrah.sentra;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONObject;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

final class PlaceSearch {
    static final class Place {
        String name, address; double lat, lon;
        Place(String n, String a, double x, double y) { name=n; address=a; lat=x; lon=y; }
    }
    private static long lastNominatim;
    static List<Place> search(Context c, String query, double lat, double lon) throws Exception {
        String key = "";
        File dir = c.getExternalFilesDir(null);
        File f = dir == null ? null : new File(dir, "tomtom.key");
        if (f != null && f.isFile() && f.length() < 4096) try (FileInputStream in = new FileInputStream(f)) { byte[] b = new byte[(int) f.length()]; int n = in.read(b); if (n > 0) key = new String(b, 0, n, StandardCharsets.UTF_8).trim(); }
        boolean tomtom = !key.isEmpty();
        if (!tomtom) synchronized (PlaceSearch.class) { long delay = 1000 - (android.os.SystemClock.elapsedRealtime() - lastNominatim); if (delay > 0) Thread.sleep(delay); lastNominatim = android.os.SystemClock.elapsedRealtime(); }
        String q = URLEncoder.encode(query, "UTF-8");
        String url = tomtom ? "https://api.tomtom.com/search/2/search/" + q.replace("+", "%20") + ".json?key=" + URLEncoder.encode(key, "UTF-8") + "&lat=" + lat + "&lon=" + lon + "&limit=8&language=es-MX" : "https://nominatim.openstreetmap.org/search?format=json&limit=8&q=" + q;
        URL u = new URL(url); java.net.Proxy proxy = CompanionServer.proxy();
        HttpURLConnection con = (HttpURLConnection)(proxy == null ? u.openConnection() : u.openConnection(proxy));
        try {
            con.setRequestProperty("User-Agent", "SentraLauncher/1.0"); con.setConnectTimeout(8000); con.setReadTimeout(10000);
            if (con.getResponseCode() != 200) throw new java.io.IOException("HTTP " + con.getResponseCode());
            ByteArrayOutputStream out = new ByteArrayOutputStream(); try (InputStream in = con.getInputStream()) { byte[] b = new byte[4096]; int n; while ((n=in.read(b)) != -1) { if (out.size()+n > 1024*1024) throw new java.io.IOException("respuesta larga"); out.write(b,0,n); } }
            String data = new String(out.toByteArray(), StandardCharsets.UTF_8); JSONArray arr = tomtom ? new JSONObject(data).getJSONArray("results") : new JSONArray(data); List<Place> result = new ArrayList<>();
            for (int i=0; i<arr.length() && i<8; i++) { JSONObject j=arr.getJSONObject(i); if (tomtom) { JSONObject pos=j.getJSONObject("position"), address=j.optJSONObject("address"), poi=j.optJSONObject("poi"); String a=address == null ? "" : address.optString("freeformAddress"); String name=poi == null ? a : poi.optString("name", a); result.add(new Place(name,a,pos.getDouble("lat"),pos.getDouble("lon"))); } else { String a=j.optString("display_name"); String name=a.split(",",2)[0]; result.add(new Place(name,a,j.getDouble("lat"),j.getDouble("lon"))); } }
            return result;
        } finally { con.disconnect(); }
    }
}
