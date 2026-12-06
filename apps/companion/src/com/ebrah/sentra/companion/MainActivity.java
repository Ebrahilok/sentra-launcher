package com.ebrah.sentra.companion;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public class MainActivity extends Activity {
    private TextView status; private EditText password, bluetooth;
    private boolean connectAfterPermissions;
    private final android.os.Handler handler = new android.os.Handler();
    private final Runnable refresh = new Runnable() { public void run() { showStatus(); handler.postDelayed(this, 2000); } };
    @Override public void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout box = new LinearLayout(this); box.setOrientation(LinearLayout.VERTICAL); box.setPadding(32, 32, 32, 32); box.setBackgroundColor(Color.rgb(241, 238, 232));
        ScrollView scroll = new ScrollView(this); scroll.addView(box); setContentView(scroll);
        TextView heading = new TextView(this); heading.setText("Sentra Companion"); heading.setTextSize(26); box.addView(heading);
        status = new TextView(this); status.setTextSize(17); box.addView(status);
        SharedPreferences p = getSharedPreferences("config", MODE_PRIVATE);
        password = new EditText(this); password.setHint("Contraseña de SentraCarro"); password.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD); password.setText(p.getString("password", "")); box.addView(password);
        bluetooth = new EditText(this); bluetooth.setHint("Nombre Bluetooth del carro"); bluetooth.setSingleLine(); bluetooth.setText(p.getString("bluetooth", "BLINK")); box.addView(bluetooth);
        android.widget.Switch share = new android.widget.Switch(this); share.setText("Compartir internet con el carro"); share.setChecked(p.getBoolean("shareInternet", true)); box.addView(share); share.setOnCheckedChangeListener((v, checked) -> { p.edit().putBoolean("shareInternet", checked).apply(); CarService.proxyChanged(); });
        android.widget.Switch notices = new android.widget.Switch(this); notices.setText("Mostrar avisos en el carro"); notices.setChecked(p.getBoolean("showNotices", true)); box.addView(notices); notices.setOnCheckedChangeListener((v, checked) -> p.edit().putBoolean("showNotices", checked).apply());
        Button save = new Button(this); save.setText("Guardar configuración"); box.addView(save); save.setOnClickListener(v -> save());
        Button access = new Button(this); access.setText("Dar acceso a notificaciones"); box.addView(access); access.setOnClickListener(v -> { save(); startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)); });
        Button connect = new Button(this); connect.setText("Conectar ahora"); box.addView(connect); connect.setOnClickListener(v -> { save(); if (requestPermissionsIfNeeded()) CarService.start(this, CarService.CONNECT); else connectAfterPermissions = true; });
        requestPermissionsIfNeeded();
    }
    private void save() {
        String name = bluetooth.getText().toString().trim();
        getSharedPreferences("config", MODE_PRIVATE).edit().putString("password", password.getText().toString()).putString("bluetooth", name.isEmpty() ? "BLINK" : name).apply();
    }
    private boolean requestPermissionsIfNeeded() {
        java.util.ArrayList<String> needed = new java.util.ArrayList<>();
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.ACCESS_FINE_LOCATION);
        if (Build.VERSION.SDK_INT >= 31 && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.BLUETOOTH_CONNECT);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) needed.add("android.permission.POST_NOTIFICATIONS");
        if (!needed.isEmpty()) { requestPermissions(needed.toArray(new String[0]), 1); return false; }
        return true;
    }
    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(request, permissions, grants);
        if (request == 1 && connectAfterPermissions) {
            connectAfterPermissions = false;
            if (requestPermissionsGranted()) CarService.start(this, CarService.CONNECT);
        }
    }
    private boolean requestPermissionsGranted() {
        return checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                && (Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED);
    }
    private void showStatus() {
        SharedPreferences p = getSharedPreferences("status", MODE_PRIVATE);
        status.setText("Bluetooth del carro: " + p.getString("bt", "sin detectar") + "\nRed del carro: " + p.getString("network", "desconectada") + "\nÚltima canción enviada: " + p.getString("song", "ninguna") + "\nInternet compartido: " + CarService.traffic());
    }
    @Override protected void onResume() { super.onResume(); handler.post(refresh); }
    @Override protected void onPause() { handler.removeCallbacks(refresh); super.onPause(); }
}
