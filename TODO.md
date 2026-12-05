# TODO

## Pendiente
- [ ] **Teléfono:** apagar el inicio automático de Android Auto (Ajustes → Dispositivos conectados → Preferencias de conexión → Android Auto).
- [ ] **Estéreo:** instalar Organic Maps y descargar el mapa de Sinaloa (necesita internet una sola vez).
- [ ] **Instalar y probar** el mapa y el botón Waze: con hotspot debe abrir Waze; sin internet, Organic Maps.
- [ ] **Probar el OBD en el carro** (§8): instalar, abrir Motor y ver `adb logcat -s SentraOBD`. Si dice "Bluetooth de Android apagado": probar `adb shell svc bluetooth enable` y revisar que el BT del teléfono (blink) siga funcionando; si se rompe, `adb shell svc bluetooth disable`.
- [ ] OBD-II sin teléfono (§8): confirmar el modelo del Veepeak. Si es Bluetooth, probar con adb si el Bluetooth de Android del estéreo enciende y lo encuentra, sin romper el BT del teléfono (blink). Si no → comprar lector USB (FTDI/CH340 u OBDLink EX).
- [ ] **Instalar y probar** (compilado, sin instalar: el estéreo se desconectó): botón de pausa del launcher con `MA` directo, reanudar Spotify desde el teléfono después de una pausa, y la pantalla de llamada propia. Antes: `adb shell appops set com.ebrah.sentra SYSTEM_ALERT_WINDOW allow`. Ver la vista previa (`--es callPreview talking`), luego una llamada real de prueba (el usuario autorizó llamar a Yilma).
- [ ] Confirmar en el carro `onHfpLocal`/`onHfpRemote` y el orden de `onPhoneBook` (§5.1).
- [ ] Portada y playlists: decidir entre Android Auto o una app en el teléfono por SPP (§5.1).
- [ ] **Instalar y probar** la versión que muestra la canción del teléfono aunque el launcher se reinicie (pide la info cada 3 s siempre, no solo con `play_status`). Compilada, no instalada: el estéreo se desconectó.
- [ ] Revisar que la llamada entrante siga abriendo su pantalla con el launcher enlazado a `blinkService`.
- [ ] Confirmar que el título de la canción del teléfono aparece en la tarjeta al cambiar de canción (§5.1).
- [ ] Revisar qué valor manda `play_status` al reproducir y al pausar (el launcher lo escribe en el registro con la etiqueta `SentraBT`).
- [ ] Teléfono propio: marcador, contactos y pantalla de llamada con el estilo del launcher (investigar `PhoneCallActivity` y el módulo blink).
- [ ] Decidir si se quitan las apps candidatas de la §6.
- [ ] Probar el reproductor USB con una memoria real (requiere USB en modo Host).
- [ ] Revisar si el launcher de fábrica (`com.android.launcher`, 122 MB) se puede detener sin romper nada.

## Hecho
- [x] Controles del volante con el teléfono por Bluetooth: si `blinkService` no los atiende (sin `hasAudioFocus`), el launcher manda `musicNext/Previous/PlayOrPause` directo (probado en el carro el 03/12).
- [x] Launcher con tema día/noche, velocímetro, brújula, km/l, mapa sin internet, dock y cajón de apps.
- [x] Widgets propios de Bluetooth, Radio FM y USB.
- [x] Bluetooth: la música del teléfono ya no queda muda (`xy.btmusic.request.focus`).
- [x] Bloatware quitado (§6).
- [x] Tiempo transcurrido de la canción del teléfono (contado por el launcher).
