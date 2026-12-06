# Ritual — Sentra Launcher

> Abriste este archivo. Bien: ese ya es el primer paso.

## Flujo de trabajo (leer primero en cada sesión)

- **Proyecto:** launcher propio para el estéreo Android del Nissan Sentra 2015.
- **Repo:** `github.com/Ebrahilok/sentra-launcher`
- **Fuente de verdad:** [`docs/especificaciones.md`](docs/especificaciones.md). Lo que no esté ahí no está decidido.

| Parte | Dónde | Cómo se prueba |
|---|---|---|
| Launcher (pantalla, temas, reproductor) | `src/com/ebrah/sentra/` | `build.ps1 -Install` y mirarlo en el estéreo (captura: `adb exec-out screencap -p > captura.png`) |
| Control del Bluetooth y la radio | `CarAudio.java` | Poner música en el teléfono / encender la radio y revisar `adb logcat -s SentraBT blinkService McuRadio` |
| km/l | `TripService.java` | Manejar con el GPS conectado; ver `SharedPreferences("trip")` |
| Mapa sin internet | `MapTileView.java`, `tools/fetch_tiles.py` | Apagar el internet del estéreo y mover el mapa |
| Compilación en GitHub | `.github/workflows/apk.yml` | Que el push genere un Release con el APK |

**Compilar y subir al estéreo:**

1. Menú 701 del estéreo → Configuraciones USB → modo **dispositivo**.
2. `powershell -ExecutionPolicy Bypass -File build.ps1 -Install`
3. Después de cada instalación: `adb shell pm grant com.ebrah.sentra android.permission.READ_LOGS`
4. Al terminar: menú 701 → regresar a **Host** (si no, no leen las memorias USB ni CarPlay).

## Reglas obligatorias

1. Leer este archivo al empezar cada sesión.
2. Toda decisión o descubrimiento del estéreo (un broadcast, un paquete, un comportamiento raro) se anota en `docs/especificaciones.md`.
3. Nunca usar Write para agregar al final de un archivo: se edita la parte exacta. Las notas de cierre solo se agregan, nunca se borran.
4. Español claro y directo en documentos y en la interfaz.
5. **Nunca subir secretos ni datos personales:** `*.keystore`, placa, direcciones, capturas con la ubicación.
6. Los contratos con las apps del estéreo (§5 de especificaciones) no se cambian a ciegas: se prueba en el carro y se anota el resultado.
7. **No mandar a la radio `xy.android.fm_scan_next` ni `xy.android.key.scan`**: borran las estaciones guardadas.
8. No usar negro puro de fondo: la pantalla se tiene que leer con sol directo.
9. El internet del estéreo es **opcional**: todo tiene que funcionar sin conexión; lo que use internet es un extra. No se usa Android Auto: la navegación es Waze (con internet) o mapas sin conexión.
10. **Dos modelos, una carga: Claude y Codex (vía `cx`).**
    - `cx uso` muestra el uso de Codex (ventana de 5 h y semanal); revisarlo cada 5–10 prompts. El uso de Claude lo ve el dueño con `/usage`.
    - `cx ask "<brief>"` le habla a Codex en **solo lectura**: segunda opinión para diseños dudosos o para revisar un diff. Codex no ve el repo: el brief lleva el fragmento que importa.
    - El brief se guarda en `docs/encargos-codex/<tarea>.md` y se corre con `cx ask "$(cat docs/encargos-codex/<tarea>.md)"`.
    - Uso de Claude alto → **Codex escribe, Claude revisa** línea por línea: `CX_REPO=/c/Users/iebra/sentra-launcher CX_WT_PREFIX=sentra-codex cx wt <tarea> docs/encargos-codex/<tarea>.md` (worktree y rama `codex/<tarea>`, en segundo plano; salida en `/tmp/codex-<tarea>.txt`). Claude revisa el `git diff`, comprueba que compile (`build.ps1` o el workflow) y une o rechaza con motivos.
    - Uso de Codex > ~75 % → solo encargos pequeños; > 90 % → Claude hace todo.
    - Briefs técnicos: sin datos personales, sin placa ni direcciones, sin secretos.
    - Lo que diga Codex se comprueba antes de aplicarlo (ej. 05/12: avisó de la visibilidad de paquetes de Android 11, pero el launcher usa `targetSdkVersion` 29 y no le aplica).
    - **Desde la PC Linux (archpc)** `cx` solo tiene `ask/new/read/status` (sin `wt` ni `uso`). Ahí Codex escribe con `codex exec -s workspace-write -C <copia del repo> "Lee docs/encargos-codex/<tarea>.md y haz exactamente lo que pide." < /dev/null` (sin `< /dev/null` se queda esperando; `--full-auto` ya no existe). Cuenta de Codex: **Cody** (Plus). Si sale `401 Unauthorized`: `codex login`.
11. **Nunca mandar al módulo Bluetooth `restBluetooth` (#4 de `blinkService`, serie `AT#CZ`) ni `deletePair`**: `AT#CZ` no reinicia, **borra todos los emparejamientos** (pasó el 05/12: se perdieron el POCO F7 y 8 teléfonos más). Antes de cualquier comando raro al módulo, respaldar `/data/blink/bt_conf.ini` y `/data/blink/sc_db.db` (se pueden leer sin root) con `adb pull`.
12. **No mandar datos por `AT#SG` (sppSendData) a ciegas**: van al SPP de CarPlay del teléfono y le cortan el audio y las llamadas. El OBD va solo por el socket `/dev/socket/goc_spp` (§5.5).
13. **OBD + teléfono:** el SPP que el teléfono abre cada 12 s para Android Auto inalámbrico le gana el canal al OBD. La solución es que el **teléfono** no use Android Auto con el carro (olvidar el carro en Android Auto y apagar "Agregar autos nuevos"). **No** encender "Conexión de fondo" de zlink: aparta ese SPP, pero el estéreo se pone a buscar al teléfono para Android Auto, zlink se abre solo en la pantalla y el teléfono se vuelve loco (05/12).
14. Los commits van sin `Co-Authored-By` ni menciones de Claude (pedido del dueño, 05/12).
15. **Red Wi-Fi propia del estéreo "SentraCarro"** (Ajustes de Android → Hotspot de Wi-Fi; WPA2; "desactivar automáticamente" apagado). Se prende sola al arrancar (`settings get system sys.start.hotspot.open.state` = 1, probado con reinicio el 05/12). Sin internet; con ella prendida el estéreo no se conecta como cliente a otra red. La contraseña **no va en el repo**: está en `~/.config/sentra/hotspot.txt` de la PC Linux.

## Antes de empezar

1. Leer la sección de especificaciones de lo que vas a tocar.
2. Abrir `TODO.md`.
3. Leer la última nota de cierre y hacer **solo** su "Siguiente acción".

## Antes de terminar

1. Escribir la nota de cierre al final de este archivo:

```
### AAAA-MM-DD
- **Hecho hoy:** …
- **Siguiente acción:** …
```

2. Actualizar `TODO.md`.
3. Subir:

```sh
git add .
git commit -m "sesion: <resumen>"
git push
```

   Si se trabaja por `ssh laptop`, el `git push` falla (la sesión SSH no tiene las credenciales de Windows). Se sube desde la PC Linux: `git bundle create %TEMP%\s.bundle <ultimo-commit-en-GitHub>..HEAD` en la laptop, `scp` del bundle, `git fetch <bundle> HEAD:refs/heads/laptop` y `git push origin laptop:main`.

4. Regresar el USB del estéreo a **Host**.

## Cuando te atores

- El estéreo no aparece en `adb devices`: revisar el menú 701 (modo dispositivo) y el cable.
- Algo del estéreo no responde: buscar el nombre del broadcast en la app de sistema con `dexdump` (así se encontraron todos los de la §5).
- La laptop deja de responder por SSH/Tailscale: es de Modern Standby; con la pantalla apagada se duerme y suelta la red. Ya está configurada sin suspensión, sin hibernar, sin apagar pantalla y con la tapa en "no hacer nada" (05/12). Si vuelve a pasar: abrir Tailscale en la laptop y darle Connect.
- Sondear el módulo Bluetooth sin escribir código: `adb shell "am start -n com.ebrah.sentra/.MainActivity --es btProbe '<#>|<arg>'"` llama a `blinkService` con ese número de transacción (tabla en §5.5). Con `'57|\r\nAT#XX...|'` se manda cualquier comando serie (las comillas simples son obligatorias: sin ellas el shell del estéreo se come el `|`). El registro del módulo sale con `adb logcat -s blink`.
- La pantalla quedó rota: volver al launcher de fábrica con
  `adb shell cmd package set-home-activity com.android.launcher/com.xyauto.common.activity.MainActivity`.

## La única regla

Si se puede manejar sin mirar la pantalla más de un segundo, está bien hecho.

## Notas de cierre

### 2026-12-03
- **Hecho hoy:** launcher completo (temas día/noche, velocímetro, brújula, mapa de Culiacán sin internet, km/l, reproductor), widgets propios de Bluetooth, Radio FM y USB, botones de Waze a Casa y UAdeO, bloatware quitado. Se descubrió que el Bluetooth del teléfono queda mudo sin `xy.btmusic.request.focus`.
- **Siguiente acción:** confirmar en el carro que el título y el tiempo de la canción del teléfono aparecen en la tarjeta, revisar los valores de `play_status` en `adb logcat -s SentraBT`, y poner la imagen del Sentra.

### 2026-12-03 (tarde)
- **Hecho hoy:** el estéreo nunca tiene internet, así que se quitaron Waze y los botones Casa/UAdeO y el mapa abre Android Auto. Se probó la foto del Sentra y se quitó. Repo público creado; el workflow compila el APK y lo publica en Releases (build-1 OK).
- **Siguiente acción:** confirmar en el carro que la canción del teléfono (título y segundos) aparece en la tarjeta y anotar los valores de `play_status` (`adb logcat -s SentraBT`).

### 2026-12-03 (noche)
- **Hecho hoy:** el launcher se enlaza a `blinkService` (`BtLink.java`) y pide `getMusicInfo` cada 3 s: ya llegan título, artista, álbum y duración total; barra de progreso con tiempo contado por el launcher.
- **Siguiente acción:** controles del volante con música del teléfono por Bluetooth (ver TODO).

### 2026-12-03 (cierre)
- **Hecho hoy:** controles del volante funcionan con el teléfono por Bluetooth (el launcher manda el comando directo a `blinkService` si la app de BT lo ignora).
- **Siguiente acción:** `build.ps1 -Install` y comprobar que la tarjeta muestra la canción del teléfono por Bluetooth.

### 2026-12-03 (noche 2)
- **Hecho hoy:** Spotify ya no se pausa solo (la app de BT para al teléfono si suena sin foco de audio y suelta el foco en cada pausa; ver §5.1). Botón de pausa por `MA` directo. Pantalla de llamada propia (`CallScreen.java`) encima de la de fábrica, con contactos guardados en el estéreo. Se confirmó que el módulo no da portada ni playlists.
- **Siguiente acción:** instalar, dar `appops SYSTEM_ALERT_WINDOW`, probar pausa/reanudar con Spotify y la pantalla de llamada (vista previa y llamada real).

### 2026-12-05
- **Hecho hoy:** se deja de usar Android Auto. El mapa y el nuevo botón Waze del dock abren Waze con internet y una app de mapas sin conexión (Organic Maps / OsmAnd) cuando no hay internet; el internet queda como opcional. Compilado solo en GitHub Actions (sin SDK en esta PC), no instalado.
- **Siguiente acción:** apagar el Android Auto automático en el teléfono, instalar Organic Maps en el estéreo con el mapa de Sinaloa, instalar el APK y probar el mapa con y sin hotspot.

### 2026-12-05 (tarde)
- **Hecho hoy:** regla 10 (Codex vía `cx`) copiada de los otros rituales. Revisión de Codex con `cx ask` (`docs/encargos-codex/revision-navegacion-obd.md`): la navegación ahora abre las apps por paquete y prueba cada app sin conexión; se agregó `<queries>`. Plan OBD-II anotado en §8 de especificaciones.
- **Siguiente acción:** la misma de arriba (Android Auto en el teléfono, Organic Maps, probar el mapa con y sin hotspot); después escoger el lector OBD USB.

### 2026-12-05 (noche)
- **Hecho hoy:** lector OBD-II sin teléfono: `ObdService` (Codex, revisado por Claude) busca el Veepeak por Bluetooth clásico, BLE o Wi-Fi, y la hoja **Motor** del dock muestra RPM, temperatura, batería, consumo, viaje y códigos. Compilado en GitHub, sin probar.
- **Siguiente acción:** con la laptop en el carro: instalar, abrir Motor, `adb logcat -s SentraOBD`; si el Bluetooth de Android está apagado, probar encenderlo sin romper el del teléfono (ver TODO).

### 2026-12-05 (noche 2, Claude desde la PC Linux por `ssh laptop`)
- **Hecho hoy:**
  - **OBD en vivo** sin Bluetooth de Android: `ObdService` tiene el transporte `blink` por el socket `/dev/socket/goc_spp` (Codex escribió, Claude revisó y le rechazó dos detalles). Probado con el motor encendido: RPM, temperatura, batería, consumo, carga, acelerador, gasolina y códigos en la hoja Motor. La dirección del Veepeak se guarda en el estéreo con `--es obdAddr` (nunca en el repo). §5.5 y §8.
  - **Radio sin parpadeo**: `RadioService` se controla con `com.android.xygala.ACTION_CONTROL_RADIO` (`method_open`, `method_setFreq`…), ya no se abre `QtActivity`. §5.2.
  - Pausa de Spotify: no se manda `MA` si el teléfono ya se reanudó solo (sin confirmar con el dueño).
  - **ABS/VDC** (módulo en CAN `740`/`760`, UDS, sesión `10 C0`): se borraron C1115 y C1109; **C1103 y C1104 (sensores de rueda delanteros, circuito) regresan solos a los 6 s**: es falla real (probable conector/arnés compartido), las luces siguen.
  - Laptop: sin suspensión, sin apagar pantalla, tapa sin acción, Wi-Fi a máximo rendimiento. Firefox como navegador en la PC Linux (no es del proyecto).
  - **Incidente:** `restBluetooth` (`AT#CZ`) borró todos los emparejamientos del estéreo (regla 11). El canal de la canción (AVRCP) del POCO F7 ya estaba caído desde las pruebas con `AT#SG` (regla 12); el reinicio no lo arregló.
  - Codex (cuenta Cody) entregó la **portada por internet con caché** (`ArtCache.java`) y el **aviso de servicio** (`Maintenance.java`; aceite 5,000 km/6 meses, filtro de aire 20,000 km, rotación 10,000 km). Encargo: `docs/encargos-codex/portada-y-servicio.md`. **Sin revisar, sin compilar, sin commit** (en la copia de Claude en la PC Linux).
- **Siguiente acción:** volver a emparejar el POCO F7 (en el teléfono: Olvidar el carro; luego el estéreo lo llama con `--es btProbe '57|\r\nAT#CC<dirección del teléfono>|'` y se acepta en el teléfono; PIN 1234) y confirmar que salen título y play/pausa (`adb logcat -s blink | grep avrcp` debe decir `avrcp(1)`). Después revisar, compilar e instalar el encargo de portada y servicio.
- **Después (mismo día):** POCO F7 re-emparejado, `avrcp(1)` y la tarjeta muestra la canción. Encargo de Codex revisado (bien; solo se protegió `unregisterReceiver`), compilado, instalado y en `main`. La pastilla de arriba muestra el km/l **del motor** cuando el OBD está conectado (ahora / promedio del viaje); sin OBD sigue el cálculo por tanque. Se cerró Android Auto (`com.zjinnova.zlink`) en el estéreo y entonces el SPP del teléfono le gana el canal al OBD.
- **Siguiente acción:** apagar Android Auto inalámbrico en el teléfono, reabrir Motor y confirmar km/l en la pastilla; con internet, confirmar que sale la portada; escribir el kilometraje del tablero en Motor → Servicio.
- **Cierre:** OBD y música del teléfono funcionando juntos otra vez (regla 13). Se quitó a Claude de los commits del día (historia reescrita y etiquetas `build-14`…`build-19` movidas; el código no cambió).

### 2026-12-05 (tarde) — apps nuevas
- Release `v2026.12.05` en GitHub con SentraLauncher / SentraCompanion / SentraBitacora (`build.ps1 -App ...`).
- Companion instalado en el POCO (Xiaomi bloquea `adb install`: se instala tocando el APK, o activar "Instalar vía USB").
  Contraseña de SentraCarro escrita en la app, acceso a notificaciones dado por adb (`cmd notification allow_listener`).
  Falta probarlo junto al carro: desde la casa el teléfono no ve la red SentraCarro.
- Servidor del launcher probado: `POST /now` a 192.168.202.207:8765 → `200 {"needArt":true}`.
- Escáner: con el carro apagado solo contestan 0x743/0x745/0x74D (sin códigos). La lista de módulos ahora solo
  crece y siempre incluye 7E0/7E1/7E2/740. Falta escanear con la llave en ON.
- El SoC del estéreo es Snapdragon 460 (SM4250), no 665. Root/ROM: no recomendado.
- 17:05: hotspot del estéreo pasado a **2.4 GHz** (en 5 GHz el teléfono no lo veía desde la casa) y contraseña
  simplificada a pedido del dueño (sigue fuera del repo; está en hotspot.txt). La IP del estéreo cambia al
  reiniciar el hotspot (hoy 192.168.146.49): la app usa la puerta de enlace, no una IP fija.
- Primera prueba real: el teléfono se conectó a SentraCarro **sin perder datos móviles** (red por defecto = MOBILE)
  y llegó una canción (Ghosts Between Us). Con señal débil (−67/−80 dBm) muchas peticiones fallan por timeout: el
  estéreo no resolvía el ARP del teléfono. Repetir la prueba dentro del carro.
- Ojo: Android Auto del teléfono volvió a abrir SPP hacia el estéreo (uid gearhead). Si el OBD vuelve a fallar, es esto.
- 17:2x: estéreo reiniciado → OBD volvió (Android Auto en el teléfono: sin permiso BT + detenido; no se puede
  desactivar, es app de sistema en Xiaomi). Escaneo completo con motor encendido: Motor pendiente **P0101** (MAF),
  ABS C1103/C1104 (sensores de rueda, ya conocidos), CVT con muchos registros. La app no parseaba bien las respuestas
  multi-cuadro → encargo `escaner-multicuadro.md`. Dock: CarPlay fuera (sigue en Apps), entra Bitácora. Hora 12 h.
- Encargo en curso a Codex: `internet-y-navegacion.md` (proxy por el teléfono, tráfico TomTom, tarjeta de navegación).

### Pendiente al retomar (2026-12-05 17:52, carro apagado, laptop sin batería)
- **Laptop**: el USB-C del estéreo NO la carga. Cargarla aparte antes de la próxima sesión en el carro.
- Instalado en estéreo: launcher con escáner multi-cuadro, proxy/tráfico/navegación, hora 12 h, dock con Bitácora,
  `WRITE_SECURE_SETTINGS` concedido. En el POCO: Companion 1.2 (interruptor "Compartir internet con el carro").
  Release `v2026.12.05` actualizado.
- **Probar con el carro encendido**:
  1. Companion conecta a SentraCarro y "Internet compartido" sube de 0 KB; `logcat -s SentraNet` en el estéreo
     muestra proxy puesto. Abrir Waze en el estéreo: ¿usa el proxy global? (duda principal).
  2. Ruta en Maps/Waze del teléfono → franja de navegación en la tarjeta del mapa.
  3. Portada: ¿sale junto con la canción ahora?
  4. Diagnóstico → Escanear: ABS debe mostrar C1103/C1104; CVT solo fallas reales; Motor P0101 pendiente.
  5. Primer viaje con Bitácora (conductor = POCO F7) y exportar CSV.
- Tráfico TomTom: falta la llave (dueño se registra en developer.tomtom.com) → `adb push tomtom.key` a
  `/sdcard/Android/data/com.ebrah.sentra/files/tomtom.key`.
- Android Auto en el POCO: sin permiso BLUETOOTH_CONNECT + detenido (no se puede desactivar). Si el OBD se cae con
  `SPP_CONNECT comport(android)`, revisar que no haya recuperado el permiso. Si el OBD se traba: reiniciar el estéreo.
- P0101 (MAF) pendiente: limpiar sensor MAF / revisar admisión. ABS C1103/C1104: taller.
- Sesiones largas: delegar a Codex (dueño cuida créditos de Claude).

### Encargo en curso: mapa grande tipo Android Auto (2026-12-05 ~18:00)
- Encargo: `docs/encargos-codex/mapa-grande-tipo-android-auto.md`. Codex lo estaba haciendo en la PC Linux
  (clon de trabajo en el scratchpad). **Terminado y en GitHub, SIN COMPILAR** (la laptop estaba sin batería):
  al retomar, primero `build.ps1 -App launcher` y `-App companion`, corregir errores de compilación si hay.
- Resumen: modo mapa (mapa ~70 %, velocidad y música encogidas a un lado, sin temperatura), barra inferior con
  velocidad/km/l/próxima vuelta/ETA, pestaña Buscar (TomTom Search con `tomtom.key`, si no Nominatim), pestaña
  Avisos (notificaciones del teléfono; con > 10 km/h solo app + título), sincronía: carro → teléfono por
  notificación "Navegar a…" (Maps/Waze), teléfono → carro con Compartir → Sentra Companion.
- Waze en vivo dentro del launcher **no es posible** (Android no deja incrustar otra app); se usa nuestro mapa.
- Después: revisar el diff, compilar launcher + companion, instalar, subir APKs al release, probar en el carro.
