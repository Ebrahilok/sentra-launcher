# Encargo: internet del teléfono para el estéreo + tarjeta de navegación (como Android Auto)

Repo: Java **sin Gradle** (`build.ps1 -App launcher|companion|bitacora`), `javac --release 8`, `android.jar` 35,
sin librerías externas. Lee `ritual.md`, `docs/especificaciones.md` (sección "Teléfono → estéreo"),
`apps/companion/src/**`, `src/com/ebrah/sentra/CompanionServer.java`, `MapTileView.java`, `ArtCache.java` y la parte
de `MainActivity` que arma la tarjeta del mapa (`UBICACIÓN`) antes de empezar. Español claro. Sin negro puro.

## Contexto (probado el 05/12)
- El estéreo crea la red Wi-Fi "SentraCarro" (es punto de acceso; **no tiene internet propio**; su Wi-Fi cliente está
  apagado mientras el AP está prendido). El teléfono (POCO F7, Android 16) se une con `WifiNetworkSpecifier` **sin**
  `NET_CAPABILITY_INTERNET`: la red por defecto del teléfono sigue siendo los datos móviles (verificado).
- La app Companion ya manda `POST /now` y `/art` al estéreo (puerta de enlace, puerto 8765). La IP del estéreo cambia
  cada vez que se reinicia el AP (hoy 192.168.146.49); la del teléfono también.
- El estéreo **no tiene root**. El dueño puede dar permisos por adb (`pm grant ... WRITE_SECURE_SETTINGS`).
- Waze instalado en el estéreo no funciona porque no hay internet.

## Parte 1 — El teléfono le presta internet al estéreo (proxy)
### En Companion (`apps/companion`)
- Servidor proxy HTTP propio en el teléfono, puerto **8766**, escuchando **solo** en la dirección del teléfono dentro de
  la red del carro (`network.bindSocket`/`LinkProperties` de esa red; nunca en todas las interfaces). Acepta clientes
  solo de esa misma subred.
- Soporta `CONNECT host:puerto` (HTTPS, túnel de bytes en ambos sentidos) y peticiones HTTP normales con URL absoluta.
  Las conexiones de salida van por la **red por defecto del teléfono** (`cm.getActiveNetwork()` →
  `network.getSocketFactory()` / `network.openConnection`), nunca por la red del carro. DNS con
  `network.getAllByName`.
- Límites: máx. 64 conexiones simultáneas, timeouts razonables, cerrar todo al perder la red del carro.
  Solo puertos 80/443 en `CONNECT` (evita que sirva de túnel para otra cosa).
- Encendido con un interruptor en la pantalla de Companion ("Compartir internet con el carro", por defecto sí) y
  mostrar en el estado cuántos KB/MB se han pasado en esta sesión.
- En `POST /now` añadir `"proxyPort": 8766` (o 0 si está apagado) para que el estéreo sepa que existe.
### En el launcher
- `CompanionServer`: guardar la IP del teléfono (`socket.getInetAddress()`) y el `proxyPort` del último `/now`.
- Mientras haya `/now` frescos (< 30 s) y `proxyPort > 0`: poner el proxy global del sistema
  `Settings.Global.putString(cr, Settings.Global.HTTP_PROXY, ip + ":" + port)` (necesita `WRITE_SECURE_SETTINGS`;
  declara el permiso en el manifiesto y si no está concedido, registra en el log el comando `adb` para darlo y no
  truena). Al pasar 30 s sin teléfono, **quitarlo** (`":0"` y luego `null`/borrar) para no dejar al estéreo con un
  proxy muerto. Al arrancar el launcher, limpiar un proxy que haya quedado de antes si no hay teléfono.
- `ArtCache` y `MapTileView`: si hay proxy del teléfono, usarlo directamente con `java.net.Proxy` (además del proxy
  global), y no exigir `NET_CAPABILITY_VALIDATED` cuando haya proxy.
- Log `SentraNet`: proxy puesto/quitado, ip:puerto.

## Parte 2 — Tráfico en el mapa del launcher
- Capa opcional encima de los mosaicos de Esri en `MapTileView`: **TomTom Traffic Flow** raster
  (`https://api.tomtom.com/traffic/map/4/tile/flow/relative0/{z}/{x}/{y}.png?key=...`), con la misma caché en disco pero
  caducidad de **3 minutos** (el tráfico cambia). La **llave NO va en el repo**: se lee de
  `getExternalFilesDir(null)/tomtom.key` (el dueño la pone con `adb push`). Sin llave o sin internet: sin capa, sin
  errores en pantalla.
- Botón pequeño en la tarjeta del mapa para prender/apagar el tráfico (recordar la opción).

## Parte 3 — Tarjeta de navegación desde el teléfono
- Companion ya es `NotificationListenerService`. Leer las notificaciones de navegación activas de **Google Maps**
  (`com.google.android.apps.maps`) y **Waze** (`com.waze`): título/texto/subtexto (vuelta, distancia, calle, hora de
  llegada) y el icono grande de la maniobra (flecha) si existe (`Notification.EXTRA_LARGE_ICON`/`getLargeIcon`).
  No adivinar formatos: mandar los textos tal cual, más la flecha como PNG pequeño (≤ 128 px).
- `POST /nav` JSON `{app, title, text, subText, eta?, active:true}` + `POST /navicon` (PNG) solo cuando cambie la flecha;
  `{active:false}` cuando la notificación desaparezca.
- Launcher: mientras haya navegación activa (< 20 s), la tarjeta `UBICACIÓN` muestra arriba del mapa una franja grande
  y legible manejando: flecha + distancia + calle, y abajo la hora de llegada; tocarla abre el mapa como hoy. Si no
  hay navegación, todo igual que hoy.

## No tocar
`ObdService.java`, `BtLink.java`, `CarScan.java`, `TripLog.java`, transporte blink. En `MainActivity` solo lo necesario.

## Entrega
- Sin SDK aquí: no compiles; Java 8 válido; APIs ≤ 35 con chequeo de versión.
- `docs/especificaciones.md`: secciones nuevas (proxy, tráfico, navegación) con protocolo y comandos adb
  (`pm grant com.ebrah.sentra android.permission.WRITE_SECURE_SETTINGS`, cómo poner `tomtom.key`).
- Sin contraseñas, llaves ni datos personales en el código. No edites `ritual.md`. No hagas commit.
- Al final, resumen corto y dudas.
