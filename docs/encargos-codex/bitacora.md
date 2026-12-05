# Encargo: bitácora de viajes (datos reales del motor + quién manejaba) y app "Bitácora"

Repo: Java **sin Gradle** (`build.ps1 -App launcher|companion|bitacora`, ya existe desde el encargo
`companion-portada`), `javac --release 8`, `android.jar` 35. Sin librerías externas. Lee `ritual.md`,
`docs/especificaciones.md` (§5.5, §8, escáner), `ObdService.java`, `TripService.java`, `BtLink.java`, `CarAudio.java`
y `CarScan.java` antes de empezar. Español claro. Sin negro puro de fondo. Estilo visual como el launcher.

## Qué quiere el dueño
Un registro de cada viaje con las estadísticas reales del carro en cada momento (consumo, RPM, velocidad, etc.) y
**qué teléfono estaba conectado por Bluetooth** para saber quién manejó. Una app aparte en el estéreo (no dentro
del launcher) para ver perfiles por conductor, viajes y estadísticas, y **exportar** los datos para analizarlos en
la computadora.

## Parte 1 — Registro en el launcher
- Clase `TripLog` (SQLite con `SQLiteOpenHelper`, base `bitacora.db` del launcher). Tablas:
  - `drivers(addr TEXT PK, bt_name TEXT, name TEXT, first_seen, last_seen)` — `name` editable (por defecto el
    nombre Bluetooth).
  - `trips(id PK, start, end, driver_addr, km, liters, max_speed, max_rpm, avg_speed, idle_s, harsh_accel,
    harsh_brake, codes TEXT, start_lat, start_lon, end_lat, end_lon)`.
  - `samples(trip_id, t, speed, rpm, coolant, load, throttle, fuel_rate, kml_now, volts, fuel_level, lat, lon,
    driver_addr)` — una muestra cada **2 s** mientras hay viaje.
  - `events(trip_id, t, type, detail)` — cambio de conductor, código de falla nuevo, motor caliente, etc.
- **Inicio de viaje**: OBD conectado y RPM > 0. **Fin**: RPM 0 / OBD sin datos por más de 3 min (cierra con la
  hora de la última muestra). Sin OBD no hay viaje (no inventar datos con el GPS).
- Datos: de `ObdService.last()` (velocidad, RPM, temperatura, carga, acelerador, `fuelRate`, `kmlNow`, voltaje,
  nivel de gasolina) + GPS del launcher (la última ubicación que ya usa `MainActivity`/`TripService`).
  km y litros del viaje integrados igual que hace `ObdService`.
- Aceleración/frenado brusco: cambio de velocidad > 12 km/h en ≤ 1 s (aprox. 0.35 g); contar y guardar evento.
- **Conductor**: el teléfono conectado por Bluetooth (HFP o A2DP) en ese momento: dirección y nombre que da `blink`
  (en el registro: `send_hfp_connect_status connect(1) addr(XXXXXXXXXXXX) name(...)`, y los callbacks de
  `BtLink` si los hay; mira cómo ya se leen los registros en `CarAudio`). Si cambia durante el viaje, evento
  `driver` y las muestras siguientes llevan el nuevo. Sin teléfono: conductor "Sin teléfono".
- Que el registro corra donde ya corre `ObdService` (servicio en primer plano), no en la `Activity`.
- Límite: borrar muestras de viajes de más de 365 días (los resúmenes de `trips` se quedan).
- **Nada de esto va al repo**: solo el código. Ninguna dirección real en el código.

## Parte 2 — Compartir con la otra app
- `ContentProvider` exportado `com.ebrah.sentra.bitacora.provider` en el **launcher**, protegido con un permiso
  propio `com.ebrah.sentra.permission.BITACORA` con `protectionLevel="signature"` (las dos apps se firman con la
  misma llave). Solo lectura + actualizar `drivers.name` + borrar viajes.

## Parte 3 — App `apps/bitacora` (paquete `com.ebrah.sentra.bitacora`, `minSdk 26`, `targetSdk 29`)
Aparece en el cajón de apps del launcher. Pantallas (landscape 1280×720, letras grandes, se toca con el dedo):
- **Perfiles**: una tarjeta por conductor: nombre (tocar para renombrar), viajes, km, horas, km/l promedio, velocidad
  máxima, frenados/acelerones bruscos por 100 km, último viaje.
- **Viajes** de un conductor (o de todos): fecha, duración, km, km/l, velocidad máx., códigos.
- **Detalle de viaje**: gráficas simples dibujadas a mano (`View` propia, sin librerías) de velocidad, RPM y
  consumo contra el tiempo; tabla de resumen; eventos.
- **Exportar**: botón que escribe CSV (`trips.csv`, `samples.csv`, `drivers.csv`, `events.csv`, separador coma,
  UTF-8, fechas ISO) en `/sdcard/Documents/SentraBitacora/<fecha>/` y muestra la ruta; así se copian al conectar
  la computadora (`adb pull` o MTP). Pedir permiso de almacenamiento si hace falta (`targetSdk 29`:
  `requestLegacyExternalStorage`).
- Borrar un viaje (con confirmación).

## No tocar
`BtLink.java`, transporte blink de `ObdService`, `CarScan.java`, `CompanionServer`. En `ObdService` solo engancharse
para muestrear (o leer `last()` desde un hilo del servicio).

## Entrega
- Sin SDK aquí: no compiles; Java 8 válido, APIs ≤ 29.
- `docs/especificaciones.md`: sección "Bitácora" (tablas, reglas de viaje, cómo exportar).
- `ritual.md`: no lo toques. No hagas commit. Al final, resumen y dudas.
