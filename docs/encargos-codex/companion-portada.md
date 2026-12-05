# Encargo: app del teléfono que le pasa al estéreo la canción y su portada (como Android Auto)

Repo: Java **sin Gradle**, `javac --release 8` contra `android.jar` 35. Sin librerías externas. Lee `ritual.md`,
`docs/especificaciones.md`, `build.ps1`, `src/com/ebrah/sentra/ArtCache.java`, `CarAudio.java` y la rama BT de
`MainActivity.renderMedia` antes de empezar. Español claro en la interfaz. Sin negro puro de fondo.

## Contexto (probado el 05/12)
- El Bluetooth del estéreo (`blink`) **no recibe portadas**; solo título, artista, álbum y duración, y **no da la
  posición** de la canción. Por eso hoy la portada se busca en internet (`ArtCache`) y el tiempo se cuenta a mano.
- El estéreo ya crea su propia red Wi-Fi **"SentraCarro"** (WPA2, sin internet, siempre encendida; se prende sola
  al arrancar). El estéreo es el punto de acceso: su IP es la puerta de enlace de esa red.
- La contraseña de esa red **no va en el repo** (repo público): el usuario la escribe una vez en la app del teléfono.
- El teléfono del dueño es Android 15 (POCO F7) y escucha Spotify por **datos móviles**: la app **no debe quitarle
  internet al teléfono**.

## Parte 1 — `build.ps1` para varias apps
- Parámetro nuevo `-App launcher|companion|bitacora` (por defecto `launcher`, igual que hoy). Cada app nueva vive en
  `apps/<nombre>/` con su `AndroidManifest.xml`, `src/` y `res/`. Misma llave de firma (`sentra.keystore`).
  Salida: `SentraLauncher.apk`, `SentraCompanion.apk`, `SentraBitacora.apk`. `-Install` instala la que se compiló
  (para el teléfono el usuario instala el APK a mano; no hace falta `adb`).
- No rompas la compilación actual del launcher ni el workflow de GitHub si existe (`.github/`).

## Parte 2 — App del teléfono `apps/companion` (paquete `com.ebrah.sentra.companion`)
- `minSdkVersion 29`, `targetSdkVersion 29` (para no necesitar tipos de servicio en primer plano).
- **Lectura de la música**: `NotificationListenerService` propio (el usuario le da "acceso a notificaciones" una vez)
  y con él `MediaSessionManager.getActiveSessions(componente)` + `OnActiveSessionsChangedListener`. De la sesión
  que esté reproduciendo (preferir Spotify si hay varias): título, artista, álbum, duración, **posición** y estado
  (`PlaybackState`), y la portada (`METADATA_KEY_ALBUM_ART` / `ART` / `DISPLAY_ICON_URI` si no hay bitmap).
- **Conexión al estéreo sin quitar internet**: `ConnectivityManager.requestNetwork` con `WifiNetworkSpecifier`
  (SSID "SentraCarro" + contraseña guardada) y `NetworkRequest` **sin** `NET_CAPABILITY_INTERNET`. Así Android la
  usa solo para esta app y los datos móviles siguen siendo la red principal. Todo el tráfico de la app va por
  `network.openConnection(...)` / `network.bindSocket(...)`. La primera vez Android muestra un diálogo de
  aprobación; después se aprueba solo.
- **Cuándo conectarse**: cuando el teléfono se conecta por Bluetooth al estéreo (`ACTION_ACL_CONNECTED` del aparato
  cuyo nombre contiene el texto configurado, por defecto `BLINK`; pide `BLUETOOTH_CONNECT` en tiempo de ejecución
  si hace falta) y mientras siga conectado. También un botón "Conectar ahora". Al desconectarse el Bluetooth,
  soltar la red (`unregisterNetworkCallback`).
- **Envío** (HTTP simple, `HttpURLConnection` por `network.openConnection`), a la IP de la puerta de enlace de esa
  red (`LinkProperties` de la red obtenida; si no hay, `192.168.43.1`), puerto **8765**:
  - `POST /now` JSON `{title, artist, album, durationMs, positionMs, playing, app, sentAt}` cada vez que cambia algo
    y cada 5 s mientras reproduce.
  - `POST /art` con la portada JPEG (≤ 600 px, calidad 85) y cabeceras `X-Artist`, `X-Title` (URL-encoded),
    **solo** si el estéreo dijo que no la tiene (respuesta de `/now`: `{"needArt": true}`).
- Servicio en primer plano con notificación discreta "Conectado al carro" mientras esté conectado.
- Pantalla única: estado (Bluetooth del carro, red del carro, última canción enviada), campo para la contraseña de
  la red (se guarda en `SharedPreferences` de la app), campo del nombre Bluetooth del carro, botón para abrir el
  ajuste de acceso a notificaciones, botón "Conectar ahora".
- Registro: `adb logcat -s SentraCompanion`.

## Parte 3 — Recibir en el launcher
- Servicio nuevo `CompanionServer` (iniciado igual que `TripService`) con un `ServerSocket` en el puerto **8765**
  (hilo propio, sin librerías). Acepta solo clientes de redes privadas (`192.168.*`, `10.*`, `172.16-31.*`).
- `POST /now`: actualiza un estado `Companion` (título, artista, álbum, duración, posición + `elapsedRealtime` de
  llegada, reproduciendo) y responde `{"needArt": <no hay portada en ArtCache para esa clave>}`.
- `POST /art`: guarda la imagen en `ArtCache` con la **misma clave** `ArtCache.key(artist,title)` (agrega en
  `ArtCache` un método `put(Context, artist, title, byte[] jpeg)` que guarde en disco y en memoria) y avisa a la UI.
- `MainActivity`: en la rama Bluetooth, si hay datos frescos (< 15 s) del teléfono para la **misma canción** que da
  `blink`, usar su **posición** real (posición + tiempo desde que llegó, si está reproduciendo) y su duración en vez
  del conteo a mano. La portada sale sola por `ArtCache`. Si no hay datos del teléfono, todo queda como hoy.
- Manifiesto del launcher: el servicio nuevo. `INTERNET` ya está.

## No tocar
`ObdService.java`, `BtLink.java`, `CarScan.java`. En `CarAudio`/`MainActivity` solo lo necesario.

## Entrega
- Aquí no hay Android SDK: no compiles; Java 8 válido, APIs ≤ 35 con chequeo de versión donde haga falta.
- `docs/especificaciones.md`: sección "Teléfono → estéreo (portada y posición)" con el protocolo.
- No hagas commit. Sin contraseñas ni datos personales en el código. Al final, resumen y dudas.
