# Encargo: portada de la música del teléfono (por internet, con caché) y aviso de servicio

Repo: launcher Android en Java, **sin Gradle** (`build.ps1`: `javac --release 8` contra `android.jar` 35,
`minSdkVersion 26`, `targetSdkVersion 29`). Sin librerías externas. Lee `ritual.md`, `docs/especificaciones.md`
y los archivos que se nombran abajo antes de empezar. Español claro en la interfaz. Sin negro puro de fondo.
Copia el estilo visual que ya existe (tarjetas, hojas `showSheet`, `Theme`, `Glyph`).

## Parte 1 — Portada de la canción del teléfono (Bluetooth)

Hoy, con música del teléfono por Bluetooth, `MainActivity.updateCard` (rama `src == Src.BT`) oculta `mArt`:
el módulo Bluetooth del estéreo **no da portadas** (§5.5). Solo da título, artista y álbum
(`CarAudio.btTitle/btArtist/btAlbum`). El estéreo casi nunca tiene internet; a veces sí (hotspot).

Hacer una clase nueva `ArtCache.java`:
- `static Bitmap get(Context c, String artist, String title)`: solo memoria + disco, nunca red; null si no hay.
- `static void fetch(Context c, String artist, String title, Runnable onReady)`: en un hilo de fondo (uno a la
  vez; si llega otra canción, la anterior se descarta). Si ya está en disco, no hace nada. Si no hay red
  **validada** (`ConnectivityManager` + `NET_CAPABILITY_VALIDATED`), no hace nada (se reintenta en la próxima
  llamada). Con red: `https://itunes.apple.com/search?media=music&entity=song&limit=5&term=<artista + título,
  URL-encoded>`; escoger el primer resultado cuyo `artistName` y `trackName` se parezcan (comparación sin
  acentos, minúsculas, ignorando "feat.", paréntesis y " - Remastered…"); si ninguno se parece, el primero.
  `artworkUrl100` con `100x100` → `600x600`. Bajar con `HttpURLConnection` (timeouts 5 s, máx. 2 MB),
  decodificar con `inSampleSize` para que el lado mayor quede ≤ 600 px, guardar JPEG 85 en
  `getFilesDir()/art/<sha1(artista|título normalizado)>.jpg`. JSON con `org.json`.
  Al terminar, `onReady` en el hilo principal.
- Resultado "no encontrado": guardar un archivo marcador vacío para no volver a preguntar por 7 días.
- Límite de caché: 400 archivos; al pasarse, borrar los más viejos por fecha de modificación.
- Nada de datos personales en el repo; no loguear más que `SentraArt: hit/miss/fetch/fail <motivo>`.

En `MainActivity`, rama BT de `updateCard`: si `ArtCache.get(...)` da imagen, mostrar `mArt` con ella (igual
que con una sesión de medios); si no, ocultarla como hoy y llamar `ArtCache.fetch(...)` con un `onReady` que
vuelva a llamar `updateCard`. No llamar `fetch` más de una vez por canción (recordar la última clave pedida).
También en la hoja de Bluetooth (`btSheet` / su actualización) si tiene lugar para la imagen.

## Parte 2 — Aviso de servicio

Kilometraje: `TripService` suma km por GPS (`prefs "trip"`). Agregar ahí un contador nuevo que **nunca se
reinicia**: `odoKm` (float), sumado en el mismo lugar donde hoy se suma `KM`. No cambiar lo demás de TripService.

Clase nueva `Maintenance.java`:
- `SharedPreferences("maintenance")`: `odoBase` (km del tablero que el dueño escribió), `odoAt` (valor de
  `odoKm` en ese momento). Kilometraje actual estimado = `odoBase + (odoKm − odoAt)`. Si no hay `odoBase`,
  no hay avisos y la pantalla pide escribirlo.
- Servicios fijos (en código, fácil de cambiar):
  - "Cambio de aceite": cada 5,000 km o 6 meses (lo que pase primero).
  - "Filtro de aire": cada 20,000 km.
  - "Rotación de llantas": cada 10,000 km.
  Para cada uno guardar `last_<id>_km` y `last_<id>_time`. Al poner el kilometraje por primera vez, si un
  servicio no tiene registro, tomar ese momento como el último (no avisar de inmediato).
- Estado por servicio: "Al día" / "Pronto" (faltan ≤ 500 km o ≤ 15 días) / "Toca ya" (vencido).
- `static List<Item> status(Context c)` y `static boolean anyDue(Context c)` ("Toca ya").

Interfaz (en `MainActivity`, siguiendo el estilo de `motorSheet`):
- En la hoja **Motor**, al final, una sección "Servicio": kilometraje estimado (con botón "Corregir"), y una
  fila por servicio con nombre, estado (texto y color: dorado = pronto, aviso = toca ya, verde = al día),
  "faltan X km" o "vencido hace X km / X días", y botón **"Hecho"** que pide confirmación y guarda km y fecha.
- "Corregir"/primer uso: diálogo con teclado numérico para escribir el kilometraje del tablero.
- Si `anyDue`: el botón Motor del dock muestra el mismo indicador ⚠ que ya usa para check engine (reusar esa
  lógica; no duplicarla), y un aviso corto (el mismo mecanismo de aviso que ya existe) una vez por encendido.
- Textos cortos que se lean de un vistazo manejando.

## No tocar
- `ObdService.java`, `BtLink.java`, `CarAudio.java` (salvo leerlos), `build.ps1`, `AndroidManifest.xml`
  (ya tiene `INTERNET` y `ACCESS_NETWORK_STATE`).

## Entrega
- Aquí no hay Android SDK: no compiles, pero entrega Java 8 válido con APIs de Android ≤ 29.
- Agrega en `docs/especificaciones.md` una sección corta para cada parte (dónde está, cómo funciona).
- No hagas commit. Al final, resumen corto y dudas.
