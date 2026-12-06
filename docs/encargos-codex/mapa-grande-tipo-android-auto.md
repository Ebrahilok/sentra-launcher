# Encargo: mapa grande tipo Android Auto, búsqueda, notificaciones y sincronía con el teléfono

Repo: Java **sin Gradle** (`build.ps1 -App launcher|companion`), `javac --release 8`, `android.jar` 35, sin librerías.
Lee `ritual.md`, `docs/especificaciones.md` (teléfono→estéreo, proxy, navegación), `MainActivity` (tarjetas, dock,
`MapTileView`, franja de navegación, `Theme`, `Glyph`, `pill`, `showSheet`), `CompanionServer.java`, `MapTileView.java`
y `apps/companion/**` antes de empezar. Pantalla 1280×720 horizontal, se toca manejando: letras grandes, poco texto.
Sin negro puro. **Sin temperatura** (el dueño no la quiere en esta vista).

Hecho: Waze en vivo **no** se puede incrustar en el launcher. Todo se hace con nuestro `MapTileView` + datos del teléfono.
El estéreo tiene internet solo cuando el teléfono lo presta (proxy, ya hecho); todo debe degradar sin errores sin él.

## 1. Mapa expandible (layout tipo Android Auto)
- La tarjeta UBICACIÓN es un mapa vivo (ya lo es). Botón/toque "agrandar" → **modo mapa**: el mapa ocupa ~70 % del
  ancho y casi todo el alto; las tarjetas de Velocidad y Música **no desaparecen**: se encogen a una columna angosta a
  un lado (velocímetro compacto: número grande; música: portada pequeña + título + play/siguiente). El dock queda
  igual. Animación corta (200–250 ms). Botón para volver al tamaño normal; recordar el modo elegido.
- Abajo del mapa, una barra delgada con datos pequeños: velocidad, km/l ahora (OBD si hay), y si hay navegación:
  próxima vuelta + distancia + hora de llegada (de la franja que ya existe). Nada de temperatura.
- Controles en el mapa: + / −, centrar en el carro, tráfico (ya existe), y dos pestañas: **Buscar** y **Avisos**.

## 2. Buscar en el mapa (desde el carro)
- Pestaña Buscar: campo de texto + resultados en lista grande. Geocodificación con **TomTom Search**
  (`https://api.tomtom.com/search/2/search/{q}.json?key=..&lat=..&lon=..&limit=8&language=es-MX`) usando la misma llave
  `tomtom.key` (fuera del repo). Si no hay llave: **Nominatim** (`https://nominatim.openstreetmap.org/search?format=json&q=..`)
  con `User-Agent: SentraLauncher/1.0` y como máximo 1 petición por segundo (política de uso). Sin internet: mensaje
  corto "Sin internet: conecta el teléfono".
- Al elegir un resultado: marcador en el mapa, tarjeta con nombre/dirección/distancia en línea recta, y botones
  **"Navegar en el teléfono"** y **"Abrir en Waze del estéreo"** (intent `waze://?ll=lat,lon&navigate=yes` si Waze está).
- Historial de las últimas 10 búsquedas (prefs locales, nada al repo).

## 3. Sincronía con el teléfono
- **Carro → teléfono**: `GET /pending` (o en la respuesta de `/now`) el estéreo entrega el destino pendiente
  `{name, lat, lon, id}`. Companion lo recibe y publica una **notificación de alta prioridad** "Navegar a <name>" con
  dos acciones: Google Maps (`google.navigation:q=lat,lon`) y Waze (`https://waze.com/ul?ll=lat,lon&navigate=yes`).
  (Android no permite abrir Maps solo desde segundo plano: la notificación es el camino correcto.) Confirmar con
  `POST /pending/ack`.
- **Teléfono → carro**: Companion se registra como destino de **Compartir** (`ACTION_SEND` text/plain). Cuando el dueño
  comparte un lugar desde Maps/Waze, extraer coordenadas o el texto/enlace (`maps.app.goo.gl`, `google.com/maps?q=`,
  `waze.com/ul?ll=`); si solo hay texto, mandarlo tal cual. `POST /place {name, lat?, lon?, text}` → el launcher lo
  muestra en el mapa (si no hay coordenadas, lo busca con el geocodificador del punto 2).
- La navegación activa del teléfono (franja ya hecha) también se muestra en la barra inferior del modo mapa.

## 4. Avisos del teléfono
- Companion reenvía notificaciones nuevas (`POST /notify {app, appName, title, text, at, key}`) solo si el interruptor
  "Mostrar avisos en el carro" está prendido (por defecto sí). **Excluir**: las propias de Companion, las de navegación
  (ya van por `/nav`), las de reproducción de música, las persistentes/en curso y las de grupo resumen. Recortar textos
  a 200 caracteres. Nada se guarda en disco en el estéreo (solo memoria, últimas 20, se borran al apagar).
- Launcher: aviso emergente pequeño arriba del mapa 5 s (nombre de app + título), y la pestaña **Avisos** con la lista.
  Mientras el carro se mueve (> 10 km/h) mostrar solo app + título, sin el texto completo.

## No tocar
`ObdService`, `BtLink`, `CarScan`, `TripLog`, el proxy (`PhoneProxy`) salvo lo mínimo para nuevas rutas.

## Entrega
- Sin SDK aquí: no compiles; Java 8 válido, APIs ≤ 35 con chequeo de versión.
- Sube `versionCode` de Companion.
- `docs/especificaciones.md`: sección "Modo mapa, búsqueda, sincronía y avisos" con el protocolo.
- Sin llaves ni datos personales en el código. No edites `ritual.md`. No hagas commit. Resumen y dudas al final.
