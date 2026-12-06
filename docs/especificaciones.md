# Especificaciones — Sentra Launcher

Fuente de verdad del proyecto. Si el código y este documento no coinciden, se corrige uno de los dos y se anota.

## 1. El estéreo

| Dato | Valor |
|---|---|
| Carro | Nissan Sentra 2015 (generación B17), gris oscuro |
| Estéreo | Android genérico de pantalla grande, software **xyauto / xygala** |
| Procesador | Qualcomm "Bengal" (`ro.product.model = Bengal_for_arm64`) |
| Android | 11 (API 30) |
| Pantalla | 1280 × 720 en horizontal, 160 dpi (1 dp = 1 px), **60 Hz** (único modo del panel) |
| Memoria | 4 GB |
| Launcher de fábrica | `com.android.launcher/com.xyauto.common.activity.MainActivity` |
| Interfaz CAN | Hiworld / Nissan configurada, pero aparece **desconectada**: no hay datos del carro (gasolina, puertas, etc.) |

### 1.1 Conectar la laptop (adb)

- Menú de fábrica **701 → Configuraciones USB**: modo **dispositivo** para adb. En modo dispositivo el puerto **no** lee memorias USB ni el dongle de CarPlay; al terminar se regresa a **Host**.
- `adb` está en `%USERPROFILE%\platform-tools\adb.exe`.

## 2. Pantalla principal

Diseñada para 1280 × 720; todas las medidas pasan por `px()`, que escala si la pantalla es otra.

```
┌ km/l ─────────────────────────────── reloj · fecha · ◐ · ⚙ ┐
│ ┌ velocidad + brújula ┐ ┌ mapa ──────┐ ┌ reproductor ──────┐ │
│ │                     │ │            │ │ Bluetooth Radio USB│ │
│ └─────────────────────┘ └────────────┘ └───────────────────┘ │
│ [Waze] [CarPlay] [Teléfono] [Radio] [USB] [Apps]               │
└──────────────────────────────────────────────────────────────┘
```

- **Temas** (`Theme.java`): día (perla `#F4F0E9`, texto `#14110D`, dorado `#946F2E`) y noche (grafito `#1C1C20`, texto `#F6F2EA`, dorado `#D4AF6A`). Automático: día de 7:00 a 19:00. El modo se guarda en `SharedPreferences("ui").mode` (0 automático, 1 día, 2 noche).
- **Regla de diseño:** el fondo nunca es negro puro y el texto tiene contraste alto, porque la pantalla debe leerse con sol directo.
- **Ya no se usa Android Auto** (decidido el 05/12). La navegación corre **en el estéreo**.
- **El internet es opcional, nunca obligatorio**: a veces el estéreo tiene internet por el hotspot del teléfono y a veces no (el teléfono se apaga o se queda en casa). Todo lo del launcher debe funcionar sin internet; lo que use internet es un extra.
- El mapa y el botón **Waze** del dock llaman `openNavigation()` (también se considera disponible el proxy fresco del teléfono):
  1. Con internet (red `VALIDATED`) → **Waze** (`com.waze`). Las apps se abren por paquete (`getLaunchIntentForPackage`), no por actividad; el launcher usa `targetSdkVersion` 29, así que la visibilidad de paquetes de Android 11 no aplica (igual se declaran en `<queries>`).
  2. Sin internet → app de mapas sin conexión si está instalada (`app.organicmaps`, luego `net.osmand`).
  3. Sin internet y sin esa app → Waze de todos modos, con aviso: **Waze no busca ni calcula rutas sin datos** (solo sigue una ruta ya calculada si se pierde la señal a medio camino).
- El Android Auto automático se apaga **en el teléfono**, no en el estéreo: ZLink (`com.zjinnova.zlink`) se queda instalado porque también es CarPlay.
- Google Maps tampoco abre en el estéreo.
- Se probó poner una foto del carro (barra superior y tarjeta del reproductor) y se quitó: rompía la estética.

## 3. Velocidad, brújula y mapa

- Velocidad y rumbo salen del GPS (`LocationManager.GPS_PROVIDER`, cada 500 ms). Debajo de 1.5 km/h se muestra 0; el rumbo solo se actualiza arriba de 3 km/h.
- Mapa (`MapTileView.java`): tiles **Esri Canvas** (`World_Light_Gray` de día, `World_Dark_Gray` de noche), capa base + capa de nombres.
  - Caché en `/sdcard/Android/data/com.ebrah.sentra/files/tiles/<capa>_<z>_<x>_<y>.img`.
  - Sin internet funciona con lo descargado por `tools/fetch_tiles.py`: Culiacán (lat 24.70–24.88, lon −107.50 – −107.30), zoom 11–15.
  - Calle y colonia salen de `Geocoder`, que **necesita internet**; sin conexión dice "Culiacán".
- CARTO (`basemaps.cartocdn.com`) **ya no sirve**: ahora pide clave y devuelve una imagen de aviso.

## 4. Rendimiento km/l

No hay dato de gasolina del carro (§1), así que se mide **por tanque**:

1. `TripService` (servicio en primer plano) suma kilómetros por GPS aunque el launcher esté oculto. Ignora saltos de GPS (> 250 km/h), lecturas con precisión peor a 35 m y la deriva estando detenido.
2. Al llenar el tanque se anotan los litros. La primera vez solo marca el inicio.
3. En la siguiente llenada: `km/l = km recorridos / litros cargados` (sumando cargas parciales). Autonomía = `50 L × km/l − km recorridos` (tanque del Sentra: 50 L).

Datos en `SharedPreferences("trip")`: `kmSinceFull`, `litersSinceFull`, `lastKml`, `hasBaseline`, `totalKm`, `totalL`.

## 5. Audio: cómo se controla el estéreo

Se averiguó revisando las apps de sistema con `dexdump` (`CHQbt.apk`, `GalaRadio.apk`). **Son contratos con apps que no controlamos**: si el fabricante actualiza el estéreo, pueden cambiar.

### 5.1 Bluetooth del teléfono (`com.xygala.bluetooth`)

El Bluetooth **no** usa la pila normal de Android (está apagada). Lo maneja un módulo aparte, "blink", a través de la app `com.xygala.bluetooth`.

| Dirección | Broadcast | Datos |
|---|---|---|
| estéreo → launcher | `com.acloud.intent.music_info` | `music_name`, `music_artist`, `music_album` (String). Solo se manda **al cambiar de canción**. |
| estéreo → launcher | `com.acloud.intent.play_status` | `play_status` (byte) |
| launcher → estéreo | `xy.btmusic.request.focus` | La app de BT toma el audio y **quita el silencio** |
| launcher → estéreo | `xy.android.bt.forceplay` / `forcepause` / `nextmedia` / `previousmedia` | Controles |

Reglas aprendidas a la mala:
- **Sin `xy.btmusic.request.focus` la música del teléfono llega pero queda muda** (`blink: sbc_process_decode mute(1)`) y el teléfono se pausa solo. El launcher de fábrica lo pedía sin que se viera; el nuestro lo pide al recibir `play_status=1`, **solo si la app de BT no tiene ya el audio** (se sabe por `xy.android.intent.action.mediafocused`).
- **Pedir `xy.btmusic.request.focus` con el teléfono ya sonando lo pausa**: `blinkService` contesta mandando `MB` (play/pausa) al módulo, luego lo reanuda solo, el launcher lo volvía a pedir… y el teléfono se pausaba cada 2–4 s (probado en el carro con Spotify, 03/12).
- **Mandar `xy.android.bt.*` antes de que el servicio de BT esté listo hace crashear la app de Bluetooth** (`NullPointerException` en `blinkService`). Solo se mandan después de recibir una canción.
- El módulo **no manda la portada** del disco; solo texto. Tampoco permite navegar playlists ni buscar: la interfaz `IGocsdkService` solo tiene `getMusicInfo` y play/pausa, siguiente, anterior y stop (revisado en `CHQbt.apk`, 03/12). Para portada y playlists: Android Auto, o una app propia en el teléfono por el canal SPP (`sppSendData` / `onSppData`, sin probar).

**Comandos serie del módulo** (`blinkService.write`): `MA` = play/pausa (alterna), `MB` = stop, `MD` = siguiente, `ME` = anterior, `MK` = pedir datos de la canción, `VB` / `VA` = abrir / cerrar el audio del BT. Al recibir del módulo: `MB` = sonando, `MA` = en pausa.

Comportamiento de `blinkService` (leído del código, 03/12):
- `xy.btmusic.request.focus` → toma el foco de audio de Android y manda `VB`.
- Si el teléfono empieza a sonar y la app de BT **no tiene el foco**, a los 100 ms manda `MB` y **lo para**. Por eso Spotify se pausaba solo.
- En cada pausa del teléfono **suelta el foco** (`continueFlag`, siempre activo). La siguiente vez que suene, hay que volver a pedirlo.
- `xy.android.bt.forcepause` solo actúa si `blink_a2dp_status == 3`; `forceplay` es el mismo `MA`. El launcher usa `MA` directo por `BtLink` (igual que el volante).
- Cuando la app de BT para al teléfono por falta de foco y el launcher pide el foco, **el teléfono se reanuda solo** (~150 ms). Como `MA` alterna, mandarlo después lo volvía a pausar (visto en el carro el 05/12: `play_status=1` y `toggle MA` 150 ms después → pausa). El launcher ahora solo manda `MA` si a los 300 ms sigue sin sonar.

**Llamadas por `blinkService`** (números de transacción de la AIDL):

| Callback (estéreo → launcher) | # | | Servicio (launcher → estéreo) | # |
|---|---|---|---|---|
| `onCallSucceed(número)` | 4 | | `phoneAnswer()` | 33 |
| `onIncoming(número)` | 5 | | `phoneHangUp()` | 34 |
| `onHangUp()` | 6 | | `phoneDail(número)` | 35 |
| `onTalking(número)` | 7 | | `phoneTransmitDTMFCode(char)` | 36 |
| `onHfpLocal()` / `onHfpRemote()` | 10 / 11 | | `phoneTransfer()` / `phoneTransferBack()` | 37 / 38 |
| `onPhoneBook(a, b)` / `onPhoneBookDone()` | 30 / 32 | | `phoneBookStartUpdate()` | 41 |
| `onOutGoingOrTalkingNumber(número)` | 42 | | | |

- La pantalla de llamada propia (`CallScreen.java`) se dibuja **encima** de la de fábrica (`PhoneCallActivity`), que sigue manejando la llamada. Requiere `adb shell appops set com.ebrah.sentra SYSTEM_ALERT_WINDOW allow`; sin ese permiso se ve la de fábrica.
- Los contactos se descargan una vez (`phoneBookStartUpdate`) y se guardan en el estéreo (`SharedPreferences("contacts")`), nunca en el repo.
- Sin confirmar en el carro: qué significa `onHfpLocal` / `onHfpRemote` (se supone audio en el carro / en el teléfono) y el orden de los dos textos de `onPhoneBook`.
- Vista previa sin llamada real: `adb shell am start -n com.ebrah.sentra/.MainActivity --es callPreview incoming` (o `outgoing` / `talking`).

### 5.2 Radio FM (`com.acloud.stub.extradio`)

| Broadcast | Efecto |
|---|---|
| `xy.fmradio.forceplay` / `xy.android.forcepause` | Encender / pausar |
| `xy.android.fmradio.frd` / `xy.android.fmradio.rev` | Estación guardada siguiente / anterior |
| `xy.android.seek_next` / `xy.android.seek_prev` | Mover ±0.05 MHz |
| `xy.android.fm_scan_next`, `xy.android.key.scan` | **No usar**: barren todo el dial y **reescriben las estaciones guardadas** |
| `xy.setfm.freq` (extra `fm`) | No respondió en las pruebas |

- **Control sin pantalla (05/12, probado):** `startService` a `com.radio.service.RadioService` con acción `com.android.xygala.ACTION_CONTROL_RADIO` y extra `method`: `method_open` (enciende el sintonizador en la última estación y pasa el audio al radio), `method_close`, `method_setFreq` + `param_freq` (int, kHz: `100100` = 100.1 MHz), `method_seekUp` / `method_seekDown`, `method_audioToRadio`. Después de `method_open`, `xy.android.fmradio.frd` / `rev` sí cambian de estación guardada.
- El launcher ya **no abre** la pantalla del radio (`QtActivity`): antes se veía un segundo y regresaba.
- La frecuencia actual solo aparece en el registro del sistema (`McuRadio: radio_setfreq 100100`, en kHz). El launcher lo lee con `logcat`, lo que requiere `READ_LOGS` (se da con adb).

### 5.3 Música USB

`PlayerService` reproduce lo que indexa `MediaStore` (memoria USB) y publica una `MediaSession`, así que la tarjeta del reproductor lo muestra como cualquier app. Requiere `READ_EXTERNAL_STORAGE` y el USB en modo Host.

### 5.4 Qué fuente muestra la tarjeta

Prioridad: app con sesión reproduciendo → Bluetooth reproduciendo → radio encendida → sesión en pausa → nada.

### 5.4.1 Portadas de música por Bluetooth

`ArtCache.java` muestra la portada en la tarjeta del reproductor y en la hoja Bluetooth. Busca por artista y título en iTunes cuando el estéreo tiene una red validada. Las portadas guardadas en `files/art` funcionan sin internet. La caché conserva hasta 400 archivos y espera 7 días antes de repetir una búsqueda sin resultados.

### 5.5 Cómo llega el estéreo al lector OBD (probado 05/12)

- El Bluetooth lo maneja el proceso nativo `/system/bin/blink` (pila propia sobre el chip Qualcomm; la pila de Android está apagada y `svc bluetooth enable` no funciona). Su registro sale con la etiqueta `blink`.
- `blink` tiene modo OBD propio, pero solo se activa con dispositivos que se llamen `OBDII`. El Veepeak se anuncia como `VEEPEAK`.
- Comandos por el puerto serie (`AT#` + código + `\r\n`): `SD` buscar (resultados en el registro: `SD_SEARCH_RESULT_IND ... name(VEEPEAK)`), `MN<pin>` cambiar PIN, `SP<dirección>` conectar SPP, `SG<hex>` mandar datos.
- `blinkService.connectSpp(dir)` **ignora la dirección** (manda solo `SP`). Para mandar cualquier comando se usa `sppSendData` (#57), que escribe `AT#SG` + texto: con `\r\nAT#SP<dir>` dentro del texto se manda el comando completo.
- `SG` pide los datos **en hexadecimal**, de largo par, sin índice: `ATZ\r` = `41545A0D`.
- `SG` manda al **último SPP que se conectó**. El teléfono reconecta su SPP de CarPlay inalámbrico cada ~12 s y se queda con ese lugar: los datos de prueba le llegaron al teléfono y le cortaron el audio y la llamada (se recuperó con `connectLast`, #18). Falta resolver esto antes de seguir.
- Los datos que llegan de un SPP se pasan como hexadecimal a `blinkService` (aparecen en `Rx-->data-->`). Hay además un socket `/dev/socket/goc_spp` (permisos 666, SELinux permisivo) cuyo protocolo no se ha confirmado.
- Emparejado probado: el Veepeak quedó en la lista (`addr9`) con PIN `1234`. El PIN del estéreo quedó en `1234` (antes `0000`).
- **Lo que funciona: el socket `/dev/socket/goc_spp`.** El cliente escribe primero la dirección del lector (12 hex, sin `:` ni `\r`); `blink` conecta el SPP y desde ahí todo pasa crudo al ELM327 y de regreso. Cerrar el socket desconecta. `ObdService` lo usa como transporte `blink` (§8). La dirección se guarda en el estéreo con `adb shell am start -n com.ebrah.sentra/.MainActivity --es obdAddr <dirección>` (nunca en el repo).
- Probado en el carro el 05/12 con el motor encendido: RPM, temperatura, batería, MAF, carga, acelerador, gasolina y `03` (sin códigos). Responden dos ECU (motor y transmisión); para RPM cada una da su valor, así que se configuró `ATSH7E0` y `ATCRA7E8` en código; falta probar el filtro en el carro.
- El módulo **no tiene** descarga de portadas (sin BIP/cover art en `blink`): la portada de Spotify por Bluetooth no es posible con esta pila.

## 6. Apps de fábrica quitadas

Quitadas solo para el usuario 0 (se recuperan con `adb shell cmd package install-existing <paquete>`):

`com.txznet.aipal`, `com.txznet.smartadapter`, `com.txznet.txz`, `com.txznet.weather` (asistente de voz PODOFO, crasheaba en segundo plano), `com.ex.dabplayer.pad` (DAB+), `com.pve.naviguide` (Net Navi), `android.car.app.drivng`, `com.android.soundrecorder`, `com.xyauto.videooc`, `com.kyhero.car.myhost`, `com.kyhero.car.myhost2` (Original Car).

Candidatas que no se han quitado: `com.xyauto.android.autotest`, `com.xygala.sdmlogger`, `com.acloud.xy.search`, `com.bumblebee.remindeasy`, `com.example.tmedia`, `com.google.android.googlequicksearchbox`, `com.android.quicksearchbox`, `com.acloud.stub.logoselector`.

## 7. Datos personales

No se guardan datos personales en el repo (placa, direcciones, ubicación). Las capturas del README no muestran la ubicación.

## 8. OBD-II (funciona por el socket de `blink`, §5.5)

Revisado con Codex el 05/12 (`docs/encargos-codex/revision-navegacion-obd.md`). Nada de esto se ha probado en el carro.

- **El OBD no depende del teléfono** (decidido el 05/12): el carro lo puede manejar otra persona o el teléfono puede no estar. El estéreo lee el lector solo; nada de puentes por el teléfono.
- Lector que hay: **Veepeak** (modelo por confirmar; Veepeak hace Bluetooth y Wi-Fi, no USB). Si es Bluetooth, primero se prueba si la pila de Bluetooth de Android del estéreo se puede encender sin romper el módulo blink. Si no se puede → lector USB.

- El Sentra 2015 (B17, MRA8DE, CVT JF015E) tiene OBD-II por CAN (ISO 15765-4).
- **Lector USB** (ELM327 con chip FTDI/CH340, u OBDLink EX):
  - Bluetooth no sirve, porque el BT del estéreo no pasa por la pila de Android (§5.1).
  - Wi-Fi tampoco conviene: ocupa el Wi-Fi que usa el hotspot.
  - Driver: `usb-serial-for-android` (MIT), copiando su fuente de una versión fija porque no hay Gradle. Falta comprobar que `UsbManager` vea el lector con el USB en modo Host.
- **Batería:** el pin 16 tiene corriente con el carro apagado.
  - Dejar de sondear al apagar el carro, para que el lector y las ECU se duerman. El OBDLink EX consume menos de 1 mA en reposo.
  - Medir el consumo del carro dormido, con y sin lector.
  - Si sigue alto, alimentar el lector desde ACC con fusible.
- **Datos:**
  - Consumo: PID `01 5E` si la ECU lo da. Si no, por MAF: `01 10`, `MAF[g/s] = (256·A+B)/100` y `L/h ≈ 0.329 × MAF` (AFR 14.7, 745 g/L). Se muestra como estimado.
  - Además: RPM, refrigerante, carga, voltaje (`AT RV`, medido en el lector) y códigos (`03`).
- **Código (05/12, compilado, sin probar):** `ObdService.java` (servicio en primer plano, escrito por Codex y revisado por Claude; encargo en `docs/encargos-codex/obd-service.md`) y la hoja **Motor** del dock (`motorSheet()` en `MainActivity`).
  - Busca el lector solo, en este orden: el último que funcionó → Bluetooth clásico emparejado con nombre `obd|veepeak|elm|v-link|vgate…` → BLE (escaneo de 10 s, servicios `FFF0`/`FFE0`/`18F0`) → Wi-Fi `192.168.0.10:35000`. Sin lector, reintenta cada 30 s (60 s tras 5 fallas). **Nunca enciende el Bluetooth de Android**: si está apagado, la hoja dice "Bluetooth de Android apagado".
  - Preferencias `SharedPreferences("obd")`: `mode` (auto/bt/ble/wifi), `addr`, `transport`, `tripKm`, `tripL`, `totalKm`, `totalL`, `lastSeen`. El viaje vuelve a 0 si el servicio arranca con más de 10 min sin lecturas.
  - ELM: `ATZ ATE0 ATL0 ATS0 ATH0 ATAT1 ATSP6 ATSH7E0 ATCRA7E8`, `0100`. Solo pide PIDs soportados. Cada vuelta (~0.5 s): RPM, velocidad, `015E` o MAF; cada 2 s: carga y acelerador; cada 10 s: refrigerante, admisión, gasolina, `ATRV`; cada 2 min: MIL y códigos `03`, `07` y `0A`.
  - Motor apagado 3 min → solo `ATRV` cada 30 s; si sube a ≥ 13 V (alternador) vuelve a leer todo; con < 12.4 V por 5 min suelta el lector y lo revisa cada 2 min.
  - Hoja Motor: RPM, temperatura (dorado → aviso a ≥ 105 °C), batería, km/l ahora, L/h (`≈` si es por MAF), carga, acelerador, gasolina, viaje y códigos; "Borrar códigos" pide confirmación. El botón del dock dice "Motor ⚠" con check engine o ≥ 108 °C, y avisa una vez cada 5 min si se calienta.
  - Para probar: `adb logcat -s SentraOBD` muestra cada comando y respuesta cruda.
- **Temperatura del CVT:** sin confirmar la dirección CAN ni el PID. Hay que validarla contra CONSULT → TRANSMISSION → Data Monitor → FLUID TEMP del manual de servicio.

### Escáner de módulos

La hoja Motor abre Diagnóstico y guarda el último informe en el estéreo para consultarlo sin conexión. El escaneo usa el mismo enlace del servicio OBD y pausa las lecturas normales mientras trabaja. El dock avisa si el último informe contiene códigos activos. Se puede volver a buscar módulos o borrar códigos de un módulo o de todos, siempre con confirmación y lectura posterior.

El descubrimiento prueba `7E0`–`7E7` (respuesta +8) y `740`–`75F` (respuesta +0x20) con `3E00` y, si no responde, `10C0`. Guarda los identificadores encontrados; la búsqueda explícita vuelve a recorrerlos. Se conocen `7E0` Motor, `7E1/7E2` CVT y `740` ABS/VDC; los demás se muestran por identificador. El ELM usa `ATSP6`, `ATCAF1`, filtro y control de flujo por módulo y `ATST19`; al terminar se restaura el filtro `7E0`/`7E8` y el ajuste normal de tiempo. `adb logcat -s SentraScan` muestra comandos, respuestas y fallos.

Los módulos se consultan con UDS `1902FF` y, ante rechazo, sesión `10C0`; se prueban también `17FF00` y `1800FF00` de KWP. KWP admite la respuesta con cuenta y registros de dos bytes de código más estado; otros formatos se muestran crudos, sin afirmar que no hay códigos. La interpretación de KWP queda por confirmar en el carro. El borrado usa `14FFFFFF`, sesión si hace falta, o `14FF00`; motor usa `04`. Motor también lee `03`, `07`, `0A`, monitores `0101` y cuadro congelado `02`. No se usan servicios de programación ni actuadores. Las descripciones se incluyen en el código y funcionan sin internet.

**Por probar en el carro:** descubrimiento, flujo ISO-TP, formatos KWP, restauración del lector, borrado y lectura posterior; el tiempo total depende del adaptador y de las ECU. Una respuesta ausente o incompleta no confirma que el módulo esté libre de fallas.

### 8.1 Servicio programado

La sección **Servicio** está al final de la hoja **Motor**. Escribe el kilometraje del tablero con **Corregir**. El launcher suma lo recorrido por GPS desde ese ajuste, incluso si se reinicia el cálculo de gasolina. El primer ajuste inicia los intervalos. **Hecho** pide confirmación y registra el kilometraje y la fecha del servicio.

`Maintenance.java` controla el cambio de aceite (5,000 km o 6 meses), el filtro de aire (20,000 km) y la rotación de llantas (10,000 km). Muestra **Pronto** cuando faltan 500 km o 15 días, y **Toca ya** al alcanzar el límite. Si hay un servicio vencido, el dock muestra **Motor ⚠** y aparece un aviso breve. El ciclo de pantalla del estéreo sirve como aproximación al ciclo de encendido.

## Teléfono → estéreo (portada y posición)

Implementación pendiente de compilar y probar en el carro. `Sentra Companion` (`com.ebrah.sentra.companion`, Android 10 o posterior) necesita acceso a notificaciones, ubicación para solicitar Wi-Fi y permiso Bluetooth cuando Android lo solicita. El usuario guarda en el teléfono la contraseña WPA2 de `SentraCarro` y el fragmento del nombre Bluetooth (predeterminado `BLINK`); la contraseña no se incluye en el repositorio ni en la copia de seguridad de la app. Un evento de conexión Bluetooth que coincida solicita la red; al desconectarse libera la solicitud. También se puede solicitar con «Conectar ahora». Android puede pedir aprobación para la conexión. La app solicita una red Wi-Fi sin capacidad de internet y abre sus conexiones HTTP mediante el objeto `Network`, sin cambiar la red predeterminada del teléfono; se debe comprobar en el POCO que Spotify conserva los datos móviles. El sistema puede detener servicios de fondo o restringirlos según la configuración del fabricante.

El launcher inicia `CompanionServer` junto a `TripService`. Escucha HTTP en el puerto 8765 y solo acepta IPv4 privadas `10/8`, `172.16/12` y `192.168/16`. El teléfono usa la puerta de enlace IPv4 de las propiedades de la red o `192.168.43.1` si todavía no se conoce. El protocolo no cifra ni autentica por sí mismo: cualquier cliente admitido en una red privada puede enviar datos; el acceso al hotspot debe protegerse con WPA2. No expongas el puerto a redes que no sean de confianza.

- `POST /now`, cuerpo JSON UTF-8: `title`, `artist`, `album`, `durationMs`, `positionMs`, `playing`, `app` y `sentAt`. Se envía al cambiar la sesión, sus metadatos o reproducción, y cada 5 segundos mientras reproduce. La respuesta JSON contiene `needArt`.
- Si `needArt` es `true` y hay portada disponible, `POST /art` envía JPEG de hasta 600 px por lado a calidad 85; las cabeceras `X-Artist` y `X-Title` usan codificación URL UTF-8. El servidor limita el cuerpo a 2 MiB y guarda la imagen por `ArtCache.key(artist,title)` en disco y memoria.
- El launcher usa posición y duración del teléfono durante menos de 15 segundos desde la recepción, solamente si la clave normalizada de artista y título coincide con la canción Bluetooth; al reproducir suma el tiempo transcurrido desde la recepción. Si no coincide o caduca, conserva el cálculo anterior. La portada llega al caché existente y actualiza la tarjeta.

Compilación sin Gradle: `build.ps1 -App launcher|companion|bitacora [-Install]`; por defecto sigue compilando el launcher. Los tres APK usan la misma llave local. La app `bitacora` consulta el proveedor del launcher; sus funciones se describen en la sección Bitácora. Registro del teléfono y servidor: `adb logcat -s SentraCompanion`.


### Internet compartido por proxy

Companion activa por defecto «Compartir internet con el carro». En la interfaz muestra el tráfico de la sesión. En la red del carro escucha el puerto 8766 solo en su dirección IPv4 y acepta únicamente clientes de esa subred; limita a 64 conexiones. Admite HTTP con URL absoluta y CONNECT únicamente a los puertos 80 y 443. La resolución DNS y las conexiones salientes usan la red predeterminada del teléfono, no la red del carro. Al perder esa red o apagar el interruptor se cierran las conexiones. El proxy no autentica ni cifra por sí solo: los equipos de la subred pueden usarlo; protege el hotspot con WPA2.

Cada cinco segundos Companion manda `POST /now` incluso sin música, con `proxyPort` 8766 cuando está disponible o 0 cuando no. El launcher obtiene la IP del origen de la conexión y usa el proxy durante 30 segundos desde el último `/now`. Al arrancar y al caducar lo limpia; portadas y mosaicos también lo usan directamente. Para habilitar el proxy global en el estéreo, después de instalar:

```sh
adb shell pm grant com.ebrah.sentra android.permission.WRITE_SECURE_SETTINGS
adb logcat -s SentraNet
```

Sin ese permiso se registra el comando y el launcher sigue funcionando. El proxy global es una preferencia del sistema: algunas aplicaciones pueden ignorarla. Falta probar en el carro que Waze y las demás aplicaciones la respeten y que Android mantenga los datos móviles como red predeterminada.

### Tráfico en el mapa

El botón «Tráfico» recuerda su estado. La capa opcional consulta TomTom Traffic Flow `relative0` sobre los mosaicos Esri; cada mosaico de tráfico caduca a los tres minutos. Sin llave o sin respuesta no aparece la capa. La llave se guarda solamente en el almacenamiento privado externo de la aplicación del estéreo, no en el repositorio:

```sh
adb push tomtom.key /sdcard/Android/data/com.ebrah.sentra/files/tomtom.key
```

El archivo contiene únicamente la llave, en una línea. Si se cambia mientras el mapa está abierto, apagar y volver a prender «Tráfico». El servicio puede tener límites y condiciones propios. Falta verificar la cobertura, visualización y acceso a TomTom en el carro.

### Navegación del teléfono

El acceso a notificaciones permite leer título, texto y subtexto de Google Maps y Waze. Se selecciona una notificación de categoría navegación o persistente de esos paquetes; no se interpretan ni se separan sus textos. Cada cinco segundos y al cambiar se envía `POST /nav` con JSON `app`, `title`, `text`, `subText`, `active`; `eta` es opcional y solo se muestra si llega explícitamente. Al desaparecer se manda `active:false`. El icono grande, cuando existe, se escala a 128 px y se envía como PNG en `POST /navicon` al cambiar; un cuerpo vacío lo borra. La franja de la tarjeta desaparece 20 segundos después del último mensaje activo y al tocarla abre la navegación del estéreo.

Las notificaciones y sus campos dependen de la versión y configuración de cada app; una notificación persistente de Maps o Waze podría no ser una ruta y la hora de llegada puede venir dentro de cualquiera de los textos. No se inventa una distancia ni una hora. Falta comprobar los formatos, iconos y eliminación de notificaciones con ambas apps en el teléfono. El protocolo local no está autenticado: cualquier cliente admitido por el servidor puede enviar navegación.


### Modo mapa, búsqueda, sincronía y avisos

El botón Agrandar recuerda el modo en preferencias locales. El mapa ocupa la mayor parte de la zona central; velocidad y música permanecen en una columna y el dock se conserva. Reducir vuelve a la vista normal. La barra inferior muestra velocidad GPS, km/l instantáneo OBD cuando hay lectura reciente y los textos de navegación recibidos; no deduce distancia ni hora. Centrar vuelve al carro. Buscar y Avisos abren listas; el historial local conserva hasta diez consultas.

La búsqueda usa TomTom Search con `tomtom.key` del almacenamiento externo privado. Sin llave usa Nominatim con `User-Agent: SentraLauncher/1.0` y como máximo una solicitud por segundo. Usa el proxy del teléfono cuando está disponible. Cada resultado puede marcarse y solicitar navegación al teléfono o abrir Waze en el estéreo. La distancia es en línea recta y requiere GPS reciente. Si falla la consulta se muestra el mensaje de conexión.

El servidor local sigue sujeto a las restricciones de red descritas arriba y no autentica los mensajes:

- `GET /pending` devuelve `{name,lat,lon,id}` o `{}`. Solo hay un destino pendiente; otro lo reemplaza. Companion lo consulta cada cinco segundos y crea una notificación prioritaria con acciones para Google Maps y Waze. `POST /pending/ack` con `{id}` elimina únicamente el destino correspondiente después de publicar la notificación. El permiso de notificaciones del teléfono puede ser necesario.
- `POST /place` recibe `{name,lat?,lon?,text}`. Companion acepta texto compartido de otras aplicaciones y extrae coordenadas presentes en enlaces compatibles; si no aparecen, envía el texto o enlace para buscarlo. Los enlaces cortos dependen de que el buscador pueda resolver el texto compartido.
- Con «Mostrar avisos en el carro» activado (valor inicial), Companion envía avisos nuevos por `POST /notify` con `{app,appName,title,text,at,key}`. Excluye Companion, navegación, reproducción, avisos persistentes y resúmenes de grupo; limita los textos a 200 caracteres. El estéreo guarda los últimos 20 solo en memoria y muestra un aviso breve durante cinco segundos. Con velocidad superior a 10 km/h o GPS no disponible oculta el texto completo; si cambia ese estado mientras está abierta la lista, la cierra.

Por verificar en dispositivos: diseño y animación en 1280×720, búsqueda con y sin proxy y llave, enlaces compartidos de cada versión de Maps/Waze, permisos y acciones de notificación, renovación de GPS y filtrado de avisos. Las apps pueden usar formatos distintos o enlaces cortos que el geocodificador no interprete. Los datos de búsqueda y destinos enviados al proveedor de geocodificación quedan sujetos a su servicio.


## Bitácora

El servicio OBD registra en `bitacora.db` del launcher. `drivers` conserva dirección Bluetooth, nombre original y nombre editable, primera y última vez; `trips` guarda inicio y fin, conductor inicial, kilómetros, litros, máximos, promedio, ralentí, maniobras, códigos y extremos GPS; `samples` guarda cada dos segundos las lecturas disponibles del motor, ubicación y conductor; `events` guarda cambios de conductor, códigos nuevos, temperatura alta y maniobras bruscas. Los valores desconocidos se guardan vacíos. Las muestras de viajes terminados hace más de 365 días se eliminan; sus resúmenes y eventos permanecen.

Un viaje comienza con OBD conectado, lectura reciente y RPM positivas; termina tras más de tres minutos sin RPM positivas, con la hora de la última muestra. No se crea un viaje con GPS solo. Kilómetros y litros se integran con velocidad y caudal OBD y se descartan intervalos de cinco segundos o más, como en el servicio. La velocidad media usa la duración entre inicio y última muestra. La temperatura de 105 °C genera un evento al cruzar el umbral; un cambio mayor a 12 km/h entre lecturas separadas por hasta un segundo genera un evento de aceleración o frenado. La posición es la última GPS reciente disponible, no una estimación. El caudal derivado de MAF es estimado. Si el proceso se reinicia, se cierra el viaje abierto con su última muestra y se inicia otro cuando vuelve a haber RPM.

El conductor es el teléfono identificado en los mensajes de conexión HFP/A2DP de `blink`; si no se observa una conexión se usa «Sin teléfono». El registro necesita `READ_LOGS` concedido por adb. Los nombres editados se conservan aunque cambie el nombre Bluetooth. El perfil atribuye el resumen completo al conductor inicial; las muestras y eventos permiten identificar cambios. La disponibilidad, formato y desconexiones de esos mensajes deben comprobarse en el estéreo; una conexión anterior al arranque del registro puede no aparecer hasta el siguiente aviso.

El proveedor `com.ebrah.sentra.bitacora.provider` exige el permiso de firma `com.ebrah.sentra.permission.BITACORA`: expone lectura, cambio de nombre y borrado de viajes terminados con sus muestras y eventos. Ambas aplicaciones deben estar firmadas con la misma llave. En Bitácora se pueden consultar perfiles, viajes, gráficas y eventos; para exportar, concede almacenamiento y toca **Exportar**. Se escriben cuatro CSV UTF-8 con fechas ISO en `/sdcard/Documents/SentraBitacora/<fecha>/`; se copian por MTP o con `adb pull`. Los CSV contienen direcciones y ubicaciones personales: permanecen en el dispositivo hasta que se copien o borren. Falta compilar y probar el flujo completo en el estéreo.
