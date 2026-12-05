# TODO

## Pendiente
- [ ] **Teléfono:** apagar el inicio automático de Android Auto (Ajustes → Dispositivos conectados → Preferencias de conexión → Android Auto).
- [ ] **Estéreo:** instalar Organic Maps y descargar el mapa de Sinaloa (necesita internet una sola vez).
- [ ] **Instalar y probar** el mapa y el botón Waze: con hotspot debe abrir Waze; sin internet, Organic Maps.
- [ ] OBD: fijar las respuestas a la ECU del motor (`ATSH7E0`); hoy el RPM alterna entre motor y transmisión.
- [ ] OBD: probar el consumo y el viaje manejando, y "Borrar códigos" con un código real.
- [ ] **OBD + teléfono a la vez (roto desde el `AT#CZ` del 05/12).** El POCO F7 abre cada 12 s un SPP al servidor `comport(android)` del estéreo; `blink` lo marca `obdstate(2)` / `carplaystate(0)` y el socket `goc_spp` se pega a esa conexión en vez de llamar al Veepeak. Antes del borrado `blink` la marcaba como CarPlay (`set g_carplay_connect_status(2)`) y convivían. Sin teléfono conectado, `blink` sí llama al Veepeak (`connect_spp`). Probado sin éxito: reiniciar el estéreo, reabrir zlink, `setprop persist.zlink.bgconn.state true` (zlink usa su propia opción `isAllowBgConn`). Pistas: la opción de conexión en segundo plano dentro de la app zlink; qué abre el SPP en el teléfono (¿Android Auto inalámbrico?); `set_carplay`/`set_carplay_rfcom_state` en `blink`.
- [x] **Re-emparejar el POCO F7** (los emparejamientos se borraron el 05/12) y confirmar `avrcp(1)`: título, artista y play/pausa en la tarjeta.
- [ ] **Revisar, compilar e instalar** el encargo de Codex `portada-y-servicio` (portada por internet con caché + aviso de servicio). Pedir el kilometraje del tablero al dueño para el primer uso.
- [ ] ABS/VDC: C1103 y C1104 activos (sensores de rueda delanteros). Revisión en taller: conector del módulo ABS, arnés y tierra; luego `19 02 FF` en `740` para confirmar.
- [ ] **Instalar y probar** (compilado, sin instalar: el estéreo se desconectó): botón de pausa del launcher con `MA` directo, reanudar Spotify desde el teléfono después de una pausa, y la pantalla de llamada propia. Antes: `adb shell appops set com.ebrah.sentra SYSTEM_ALERT_WINDOW allow`. Ver la vista previa (`--es callPreview talking`), luego una llamada real de prueba (el usuario autorizó llamar a Yilma).
- [ ] Confirmar en el carro `onHfpLocal`/`onHfpRemote` y el orden de `onPhoneBook` (§5.1).
- [ ] Playlists: el módulo no las da (§5.1). La portada se resolvió por internet (encargo `portada-y-servicio`).
- [ ] **Instalar y probar** la versión que muestra la canción del teléfono aunque el launcher se reinicie (pide la info cada 3 s siempre, no solo con `play_status`). Compilada, no instalada: el estéreo se desconectó.
- [ ] Revisar que la llamada entrante siga abriendo su pantalla con el launcher enlazado a `blinkService`.
- [ ] Confirmar que el título de la canción del teléfono aparece en la tarjeta al cambiar de canción (§5.1).
- [ ] Revisar qué valor manda `play_status` al reproducir y al pausar (el launcher lo escribe en el registro con la etiqueta `SentraBT`).
- [ ] Teléfono propio: marcador, contactos y pantalla de llamada con el estilo del launcher (investigar `PhoneCallActivity` y el módulo blink).
- [ ] Decidir si se quitan las apps candidatas de la §6.
- [ ] Probar el reproductor USB con una memoria real (requiere USB en modo Host).
- [ ] Revisar si el launcher de fábrica (`com.android.launcher`, 122 MB) se puede detener sin romper nada.

## Hecho
- [x] OBD en vivo por el socket de `blink` (05/12, probado con el motor encendido).
- [x] Radio sin abrir su pantalla (05/12, probado).
- [x] ABS/VDC: lectura y borrado de códigos por UDS en `740` (05/12).
- [x] Controles del volante con el teléfono por Bluetooth: si `blinkService` no los atiende (sin `hasAudioFocus`), el launcher manda `musicNext/Previous/PlayOrPause` directo (probado en el carro el 03/12).
- [x] Launcher con tema día/noche, velocímetro, brújula, km/l, mapa sin internet, dock y cajón de apps.
- [x] Widgets propios de Bluetooth, Radio FM y USB.
- [x] Bluetooth: la música del teléfono ya no queda muda (`xy.btmusic.request.focus`).
- [x] Bloatware quitado (§6).
- [x] Tiempo transcurrido de la canción del teléfono (contado por el launcher).
