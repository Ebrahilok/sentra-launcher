# TODO

## Pendiente
- [ ] **Controles del volante** no cambian de canción con el teléfono por Bluetooth (con Android Auto sí). Hallazgo 03/12: el volante pasa por `NewkeypadMonitor` (system_server) -> broadcast `xy.android.nextmedia` / `previousmedia` -> `blinkService` lo recibe (isBehind=true) pero la canción no cambia. En ese momento `sys.xy.zlink.android_auto=0` y `zj.phonelink.type` vacío (Android Auto inalámbrico no reportado). La tarjeta decía 'Nada reproduciéndose'. Siguiente: ver si blinkService manda `Tx=MD` al recibirlo y si nuestro `xy.btmusic.request.focus` le quita el foco a Android Auto.
- [ ] Revisar que la llamada entrante siga abriendo su pantalla con el launcher enlazado a `blinkService`.
- [ ] Confirmar que el título de la canción del teléfono aparece en la tarjeta al cambiar de canción (§5.1).
- [ ] Revisar qué valor manda `play_status` al reproducir y al pausar (el launcher lo escribe en el registro con la etiqueta `SentraBT`).
- [ ] Portada de la canción: buscarla en internet por título y artista cuando el estéreo tenga conexión.
- [ ] Teléfono propio: marcador, contactos y pantalla de llamada con el estilo del launcher (investigar `PhoneCallActivity` y el módulo blink).
- [ ] Decidir si se quitan las apps candidatas de la §6.
- [ ] Probar el reproductor USB con una memoria real (requiere USB en modo Host).
- [ ] Revisar si el launcher de fábrica (`com.android.launcher`, 122 MB) se puede detener sin romper nada.

## Hecho
- [x] Launcher con tema día/noche, velocímetro, brújula, km/l, mapa sin internet, dock y cajón de apps.
- [x] Widgets propios de Bluetooth, Radio FM y USB.
- [x] Bluetooth: la música del teléfono ya no queda muda (`xy.btmusic.request.focus`).
- [x] Bloatware quitado (§6).
- [x] Tiempo transcurrido de la canción del teléfono (contado por el launcher).
