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

4. Regresar el USB del estéreo a **Host**.

## Cuando te atores

- El estéreo no aparece en `adb devices`: revisar el menú 701 (modo dispositivo) y el cable.
- Algo del estéreo no responde: buscar el nombre del broadcast en la app de sistema con `dexdump` (así se encontraron todos los de la §5).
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
