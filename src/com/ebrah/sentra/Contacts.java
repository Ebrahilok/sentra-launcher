package com.ebrah.sentra;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * The phone's contacts as the Bluetooth module downloads them (onPhoneBook), kept on the head unit so the call
 * screen can show a name instead of a number. Stored as "number\tname" lines in SharedPreferences("contacts").
 */
final class Contacts {
    private Contacts() { }

    private static Map<String, String> byNumber; // last 10 digits -> name
    private static Map<String, String> pending;  // download in progress

    static void add(Context c, String a, String b) {
        // the order of the two strings is not documented: the number is the one made of digits
        boolean aIsNumber = digits(a).length() >= digits(b).length();
        String number = aIsNumber ? a : b, name = aIsNumber ? b : a;
        String key = key(number);
        if (key.isEmpty() || name == null || name.trim().isEmpty()) return;
        if (pending == null) pending = new LinkedHashMap<>();
        pending.put(key, name.trim());
    }

    static void done(Context c) {
        if (pending == null || pending.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : pending.entrySet()) sb.append(e.getKey()).append('\t').append(e.getValue()).append('\n');
        prefs(c).edit().putString("all", sb.toString()).apply();
        byNumber = pending;
        pending = null;
        android.util.Log.i("SentraBT", "contacts saved: " + byNumber.size());
    }

    static int count(Context c) { return load(c).size(); }

    /** Name for a number, or null. */
    static String name(Context c, String number) {
        String k = key(number);
        return k.isEmpty() ? null : load(c).get(k);
    }

    /** Number of the first contact whose name starts with (or contains) the text, or null. */
    static String find(Context c, String text) {
        String q = text.trim().toLowerCase();
        String contains = null;
        for (Map.Entry<String, String> e : load(c).entrySet()) {
            String n = e.getValue().toLowerCase();
            if (n.startsWith(q)) return e.getKey();
            if (contains == null && n.contains(q)) contains = e.getKey();
        }
        return contains;
    }

    private static Map<String, String> load(Context c) {
        if (byNumber != null) return byNumber;
        byNumber = new LinkedHashMap<>();
        for (String line : prefs(c).getString("all", "").split("\n")) {
            int t = line.indexOf('\t');
            if (t > 0) byNumber.put(line.substring(0, t), line.substring(t + 1));
        }
        return byNumber;
    }

    private static SharedPreferences prefs(Context c) { return c.getSharedPreferences("contacts", Context.MODE_PRIVATE); }

    private static String digits(String s) { return s == null ? "" : s.replaceAll("[^0-9]", ""); }

    /** Last 10 digits, so "+52 667 123 4567" and "6671234567" match. */
    private static String key(String number) {
        String d = digits(number);
        return d.length() > 10 ? d.substring(d.length() - 10) : d;
    }
}
