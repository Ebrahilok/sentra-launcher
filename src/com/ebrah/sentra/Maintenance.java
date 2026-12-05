package com.ebrah.sentra;

import android.content.Context;
import android.content.SharedPreferences;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

final class Maintenance {
    private static final String BASE = "odoBase", AT = "odoAt";
    private static final Service[] SERVICES = {
            new Service("oil", "Cambio de aceite", 5000, 6),
            new Service("air", "Filtro de aire", 20000, 0),
            new Service("tires", "Rotación de llantas", 10000, 0)
    };

    enum State {
        OK("Al día"), SOON("Pronto"), DUE("Toca ya");

        final String label;
        State(String label) { this.label = label; }
    }

    private static final class Service {
        final String id, name;
        final int km, months;

        Service(String id, String name, int km, int months) {
            this.id = id;
            this.name = name;
            this.km = km;
            this.months = months;
        }

        String kmKey() { return "last_" + id + "_km"; }
        String timeKey() { return "last_" + id + "_time"; }
    }

    static final class Item {
        private final Service service;
        final String name;
        final State state;
        final double kmLeft;
        final long timeLeft;

        Item(Service service, double kmLeft, long timeLeft) {
            this.service = service;
            this.name = service.name;
            this.kmLeft = kmLeft;
            this.timeLeft = timeLeft;
            state = kmLeft <= 0 || timeLeft <= 0 ? State.DUE
                    : kmLeft <= 500 || timeLeft <= TimeUnit.DAYS.toMillis(15) ? State.SOON : State.OK;
        }
    }

    static final int SERVICE_COUNT = SERVICES.length;

    private Maintenance() { }

    private static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("maintenance", Context.MODE_PRIVATE);
    }

    private static float gpsKm(Context c) {
        return c.getSharedPreferences(TripService.PREFS, Context.MODE_PRIVATE).getFloat(TripService.ODO_KM, 0f);
    }

    static double estimatedKm(Context c) {
        SharedPreferences p = prefs(c);
        if (!p.contains(BASE)) return Double.NaN;
        return p.getFloat(BASE, 0f) + ((double) gpsKm(c) - p.getFloat(AT, 0f));
    }

    static void setOdometer(Context c, float km) {
        SharedPreferences p = prefs(c);
        SharedPreferences.Editor edit = p.edit().putFloat(BASE, km).putFloat(AT, gpsKm(c));
        if (!p.contains(BASE)) {
            long now = System.currentTimeMillis();
            for (Service service : SERVICES) {
                if (!p.contains(service.kmKey()) && !p.contains(service.timeKey())) record(edit, service, km, now);
            }
        }
        edit.apply();
    }

    static void markDone(Context c, Item item) {
        double km = estimatedKm(c);
        if (!Double.isNaN(km)) {
            SharedPreferences.Editor edit = prefs(c).edit();
            record(edit, item.service, (float) km, System.currentTimeMillis());
            edit.apply();
        }
    }

    private static void record(SharedPreferences.Editor edit, Service service, float km, long time) {
        edit.putFloat(service.kmKey(), km).putLong(service.timeKey(), time);
    }

    static List<Item> status(Context c) {
        List<Item> items = new ArrayList<>();
        double km = estimatedKm(c);
        if (Double.isNaN(km)) return items;
        SharedPreferences p = prefs(c);
        long now = System.currentTimeMillis();
        for (Service service : SERVICES) {
            double kmLeft = p.getFloat(service.kmKey(), p.getFloat(BASE, 0f)) + service.km - km;
            long timeLeft = Long.MAX_VALUE;
            if (service.months > 0) {
                long last = p.getLong(service.timeKey(), now);
                timeLeft = Instant.ofEpochMilli(last).atZone(ZoneId.systemDefault())
                        .plusMonths(service.months).toInstant().toEpochMilli() - now;
            }
            items.add(new Item(service, kmLeft, timeLeft));
        }
        return items;
    }

    static boolean anyDue(Context c) {
        for (Item item : status(c)) {
            if (item.state == State.DUE) return true;
        }
        return false;
    }
}
