# Encargo: ObdService.java — lector OBD-II ELM327 para el launcher (sin teléfono)

Repo: launcher Android propio en Java, **sin Gradle**: `build.ps1` compila con `javac --release 8`
contra `android.jar` de la plataforma 35; `minSdkVersion 26`, `targetSdkVersion 29` (no subirlo). Sin
librerías externas. Lee `ritual.md` y `docs/especificaciones.md` (§5.1 y §8) antes de empezar, y
`TripService.java` para copiar el estilo del servicio en primer plano y su notificación.

Estéreo: Android 11 genérico (Qualcomm). **Casi nunca tiene internet.** El Bluetooth del teléfono lo
maneja un módulo aparte; la pila de Bluetooth de Android puede estar **apagada** y no sabemos si se puede
encender. El lector es un **Veepeak** (ELM327; aún no sabemos si es Bluetooth clásico, BLE o Wi-Fi).
Carro: Nissan Sentra 2015, CAN 11 bit 500 kbps (ATSP6). El estéreo se apaga con el carro (ACC).
**Nada depende del teléfono.**

## Archivos permitidos
- NUEVO `src/com/ebrah/sentra/ObdService.java` (puedes usar clases internas estáticas).
- `AndroidManifest.xml`: permisos `BLUETOOTH`, `BLUETOOTH_ADMIN` y el `<service>` (no exportado).
- No toques `MainActivity.java` ni otros archivos: Claude hace la pantalla con la API de abajo.

## API exacta que usará la pantalla (respétala)
```java
final class ObdService extends Service {
    static final String PREFS = "obd";
    static void start(Context c);                // startForegroundService, idempotente
    static void setListener(Listener l);         // null para quitar; se llama en el hilo principal
    static Data last();                          // copia de la última lectura, nunca null
    static void clearCodes(Context c);           // manda 04 (la pantalla pide confirmación antes)
    static void rescan(Context c);               // olvida el lector y vuelve a buscar
    interface Listener { void onObd(Data d); }
    static final class Data {                    // -1 / NaN = sin dato
        boolean connected; String status;        // status en español corto: "Buscando lector…", "Bluetooth de Android apagado", "Conectado (BLE)", "Motor apagado"…
        String transport;                        // "bt", "ble", "wifi" o null
        int rpm = -1, speed = -1;                // rpm, km/h
        int coolant = Integer.MIN_VALUE, intake = Integer.MIN_VALUE; // °C
        float load = -1, throttle = -1;          // %
        float maf = -1;                          // g/s
        float fuelRate = -1;                     // L/h
        boolean fuelRateEstimated;               // true = calculado por MAF
        float kmlNow = -1;                       // km/l instantáneo (solo con speed > 3 y fuelRate > 0.2)
        float tripKm, tripLiters;                // viaje actual (por OBD)
        float fuelLevel = -1;                    // % si la ECU da 012F
        float volts = -1;                        // ATRV
        boolean mil; String[] codes = new String[0]; // check engine y códigos P0xxx
        long updatedAt;                          // SystemClock.elapsedRealtime()
    }
}
```

## Transporte (modo "auto"; guardar en `SharedPreferences("obd")`: `mode` = auto|bt|ble|wifi, y `addr` = último lector que funcionó)
1. Si `BluetoothAdapter` existe y está encendido:
   - Clásico: dispositivos emparejados cuyo nombre coincida con `(?i)obd|veepeak|elm|v-?link|obdcheck|vgate|icar`.
     RFCOMM SPP `00001101-0000-1000-8000-00805F9B34FB` (`createInsecureRfcomm…`, y si falla, por reflexión
     `createRfcommSocket(1)`). `cancelDiscovery()` antes de conectar.
   - BLE: escaneo de 10 s por nombre (mismo patrón) o por servicio `FFF0`/`FFE0`/`18F0`. En GATT: buscar un
     servicio no estándar con una característica NOTIFY/INDICATE y una WRITE/WRITE_NO_RESPONSE (preferir
     FFF1/FFF2, FFE1, 2AF0/2AF1); habilitar notificaciones (CCCD 2902); escribir en trozos de 20 bytes;
     juntar la respuesta hasta `>`. Las llamadas GATT son de una en una (esperar cada callback).
   - **Nunca** encender el Bluetooth ni emparejar por código: si está apagado, status "Bluetooth de Android apagado" y seguir con Wi-Fi.
2. Wi-Fi: TCP `192.168.0.10:35000`, timeout de conexión 3 s. Usar la red Wi-Fi (`ConnectivityManager`,
   `TRANSPORT_WIFI`) con `network.getSocketFactory()` si existe, para que no salga por otra red.
3. Sin lector: reintentar cada 30 s (60 s después de 5 intentos). Al conectar, guardar `addr`/transporte y probarlo primero la próxima vez.

## Protocolo ELM327
- Init: `ATZ` (esperar ~1.5 s), `ATE0`, `ATL0`, `ATS0`, `ATH0`, `ATAT1`, `ATSP6`, `0100`. Si `0100` da
  `NO DATA`/`UNABLE TO CONNECT`/`ERROR`/`?` → `ATSP0` y `0100` con timeout de 10 s (`SEARCHING...`).
- Leer mapas de PIDs soportados `0100`, `0120`, `0140`, y solo pedir PIDs soportados.
- Sondeo: cada vuelta `010C`, `010D` y `015E` si está soportado (si no, `0110`); cada 2 s `0104`, `0111`;
  cada 10 s `0105`, `010F`, `012F` (si soportado), `ATRV`; al conectar y cada 120 s `0101` (MIL) y `03`.
- Parser robusto (métodos estáticos puros, sin Android, fáciles de probar): quitar espacios, `\r`, `>`,
  ecos, `SEARCHING...`, `BUS INIT`; varias ECU → tomar la primera línea `41<PID>`; `NO DATA`, `STOPPED`,
  `?`, `CAN ERROR` → sin dato. `03` en CAN: `43` + número de códigos + pares de bytes → `P/C/B/U` + 4 dígitos;
  ignorar `0000`; puede venir en varias líneas (`ATH0`, formato `0: ...`, `1: ...`).
- Fórmulas: rpm `(256A+B)/4`; km/h `A`; °C `A-40`; carga y acelerador `A*100/255`; MAF `(256A+B)/100`;
  `015E` `(256A+B)/20` L/h; `012F` `A*100/255`. Sin `015E`: `fuelRate = MAF × 0.3287` (AFR 14.7,
  745 g/L), `fuelRateEstimated = true`.
- Viaje: integrar litros (`fuelRate·dt/3600`) y km (`speed·dt/3600`) solo si `dt < 5 s`. Si el servicio
  arranca y la última lectura guardada (`lastSeen`, reloj de pared) tiene más de 10 min, el viaje empieza
  en 0. Guardar en prefs cada 30 s: `tripKm`, `tripL`, `totalKm`, `totalL`, `lastSeen`.
- Motor apagado (rpm 0 o sin dato por 3 min): status "Motor apagado", solo `ATRV` cada 30 s; si además
  volts < 12.4 por 5 min, cerrar la conexión y reintentar cada 2 min (que el lector pueda dormir).
- Registro: `Log.d("SentraOBD", ...)` de cada comando y respuesta cruda (para probar con `adb logcat -s SentraOBD`).
- Un solo hilo de trabajo; el listener se llama con `Handler(Looper.getMainLooper())`. Al destruir el
  servicio, cerrar sockets/GATT. Nada de excepciones sin atrapar: el launcher no puede caerse.

## Entrega
No hay Android SDK ni JDK en esta máquina: no podrás compilar. Revisa tú mismo que todo sea Java 8 y
que solo uses APIs de nivel ≤ 26 (o protegidas con `Build.VERSION.SDK_INT`). Reporta archivos tocados,
decisiones y dudas. Comentarios del código en inglés, textos de la interfaz en español.
