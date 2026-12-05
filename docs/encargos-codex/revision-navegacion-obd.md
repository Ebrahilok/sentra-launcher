# Revisión (solo lectura): navegación sin Android Auto + plan OBD-II

Contexto: launcher Android propio (Java, sin Gradle, minSdk/target Android 11, API 30) para un estéreo
genérico xyauto/xygala, Qualcomm, 1280x720. El estéreo casi nunca tiene internet; a veces lo tiene por
el hotspot del teléfono. El internet debe ser opcional. Ya no se usa Android Auto (app ZLink
`com.zjinnova.zlink`, que se queda instalada por CarPlay). El Bluetooth del estéreo NO usa la pila de
Android (está apagada); lo maneja un módulo aparte ("blink") por una app de sistema.

## 1. Revisa este diff (MainActivity.java + AndroidManifest.xml)

```java
// manifest: + <uses-permission android:name="android.permission.ACCESS_NETWORK_STATE" />

map.setOnClickListener(v -> openNavigation());

// dock (sustituye el botón de Android Auto):
if (exists(WAZE) || offlineNav() != null) {
    View nav = tile(Glyph.WAZE, "Waze");
    nav.setOnClickListener(v -> openNavigation());
    dock.addView(nav, tileLp());
}

private static final ComponentName WAZE = new ComponentName("com.waze", "com.waze.FreeMapAppActivity");
private static final String[] OFFLINE_NAV = { "app.organicmaps", "net.osmand", "net.osmand.plus" };

private boolean online() {
    ConnectivityManager cm = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
    if (cm == null) return false;
    NetworkCapabilities nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
    return nc != null && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
}

private Intent offlineNav() {
    for (String pkg : OFFLINE_NAV) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) return i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
    }
    return null;
}

private void openNavigation() {
    boolean waze = exists(WAZE), net = online();
    Intent offline = offlineNav();
    if (waze && net) { launch(WAZE); return; }
    if (offline != null) {
        try { startActivity(offline); return; } catch (ActivityNotFoundException | SecurityException ignored) { }
    }
    if (waze) {
        launch(WAZE);
        Toast.makeText(this, "Sin internet: Waze no puede buscar rutas. Activa el hotspot del teléfono.",
                Toast.LENGTH_LONG).show();
    } else {
        Toast.makeText(this, "Waze no está instalado", Toast.LENGTH_SHORT).show();
    }
}
```

`exists(cn)` = `getPackageManager().getActivityInfo(cn, 0)` sin excepción. `launch(cn)` = ACTION_MAIN +
CATEGORY_LAUNCHER + setComponent + NEW_TASK|RESET_TASK_IF_NEEDED, con try/catch y Toast.

Preguntas: ¿bugs? ¿Android 11 package visibility (`<queries>`) aplica a getLaunchIntentForPackage /
getActivityInfo con targetSdk 35? ¿Es correcto usar NET_CAPABILITY_VALIDATED en un hotspot de teléfono?
¿Hay casos raros (hotspot sin datos, Wi-Fi conectado a un lector OBD Wi-Fi sin internet)?

## 2. Opinión sobre el plan OBD-II

Carro: Nissan Sentra 2015 (B17, motor MRA8DE, CVT JF015E), OBD-II por CAN (ISO 15765-4).
Idea: lector fijo conectado todo el tiempo, el launcher lo lee y muestra: consumo real por MAF
(PID 0x10), RPM, refrigerante, carga, voltaje (ELM `AT RV`), códigos DTC, y si se puede temperatura
del CVT (PID propio de Nissan).
Recomendación actual: lector USB (ELM327 con FTDI/CH340 u OBDLink EX) porque el Bluetooth del estéreo
no pasa por la pila de Android y un lector Wi-Fi ocupa el Wi-Fi que se usa para el hotspot.
Preguntas: ¿estás de acuerdo? ¿Qué librería/driver USB-serial sin Gradle (usb-serial-for-android se
puede copiar como fuente)? ¿Fórmula de L/h desde MAF para gasolina? ¿Riesgo de descargar la batería
con el lector siempre conectado y cómo evitarlo? ¿Cómo leer la temperatura del CVT del JF015E
(dirección CAN y PID), si lo sabes con certeza; si no, dilo?

Responde en español, corto y concreto, con una lista de problemas ordenados por gravedad.
