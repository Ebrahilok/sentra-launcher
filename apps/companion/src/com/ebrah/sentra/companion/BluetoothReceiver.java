package com.ebrah.sentra.companion;

import android.bluetooth.BluetoothDevice;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import java.util.Locale;

public class BluetoothReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        try {
            BluetoothDevice device = i.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE);
            String name = device == null ? null : device.getName();
            String wanted = c.getSharedPreferences("config", Context.MODE_PRIVATE).getString("bluetooth", "BLINK").trim();
            if (name == null || wanted.isEmpty() || !name.toUpperCase(Locale.ROOT).contains(wanted.toUpperCase(Locale.ROOT))) return;
            boolean connected = BluetoothDevice.ACTION_ACL_CONNECTED.equals(i.getAction());
            c.getSharedPreferences("status", Context.MODE_PRIVATE).edit().putString("bt", connected ? "conectado" : "desconectado").apply();
            CarService.start(c, connected ? CarService.CONNECT : CarService.DISCONNECT);
        } catch (SecurityException e) { Log.w("SentraCompanion", "Falta permiso Bluetooth"); }
    }
}
