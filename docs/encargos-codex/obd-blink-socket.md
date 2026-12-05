# Encargo: transporte "blink" para ObdService (socket del módulo Bluetooth del estéreo)

Repo: launcher Android en Java, **sin Gradle** (`build.ps1`: `javac --release 8` contra `android.jar` 35,
`minSdkVersion 26`, `targetSdkVersion 29`). Sin librerías externas. Lee `ritual.md`, `docs/especificaciones.md`
(§5.1, §5.5 y §8) y **todo** `src/com/ebrah/sentra/ObdService.java` antes de empezar.

## Por qué
`ObdService` busca el lector por la pila de Bluetooth de Android, pero en este estéreo esa pila está apagada
y **no se puede encender** (`svc bluetooth enable` se mata; el chip lo usa el proceso nativo `/system/bin/blink`).
Probado en el carro el 05/12: el Veepeak sí funciona a través del socket local de `blink`:

```
adb shell "(printf '661E870564C9'; sleep 12; printf 'ATZ\r'; sleep 3; printf '010C\r'; sleep 3) | nc -U /dev/socket/goc_spp"
→ "ATZ\r\r\rELM327 v2.2\r\r>" ... "41 0C 00 00 \r\r>"
```

Protocolo del socket (`/dev/socket/goc_spp`, socket Unix de tipo stream, namespace de archivos, permisos 666,
SELinux permisivo):
1. Se conecta un cliente.
2. **Lo primero que escribe el cliente es la dirección** del lector: 12 dígitos hex en mayúsculas, sin `:`
   y sin `\r` (ej. `661E870564C9`). `blink` entonces conecta el SPP a ese aparato (tarda de 1 a ~10 s; el
   lector ya está emparejado con PIN 1234).
3. Después, todo lo que se escribe va crudo al ELM327 y todo lo que responde el ELM llega crudo por el socket.
   Lo que se escriba antes de que el SPP quede conectado, `blink` lo guarda o lo tira (no confiar en eso).
4. Cerrar el socket desconecta el SPP. Si el SPP se cae, `blink` cierra el socket (lectura devuelve -1).

## Qué hacer
En `ObdService.java` (y nada más, salvo lo que se dice abajo):

1. Nuevo transporte `"blink"`:
   - `LocalSocket` + `LocalSocketAddress("/dev/socket/goc_spp", LocalSocketAddress.Namespace.FILESYSTEM)`.
   - Escribir la dirección (ASCII), `flush`. Esperar 1.5 s. Luego mandar `ATZ\r` y leer hasta `>` con
     timeout de 4 s; si no llega, repetir hasta 20 s en total. Descartar lo leído antes del `>` final.
     Si a los 20 s no hay `>`, cerrar y fallar el intento (que el ciclo normal de reintentos siga).
   - Reusar `SerialLink` (o el mismo `Link`) con los streams del socket; respetar el `guard`/timeouts que
     ya existen. `close()` cierra el `LocalSocket`.
   - Etiqueta en `status`: "Conectado (estéreo)". `Data.transport = "blink"`.
2. Dirección del lector: `SharedPreferences("obd")` clave `blinkAddr`. **No escribas ninguna dirección real
   en el código** (el repo es público). Agrega `static void setBlinkAddress(Context c, String addr)`: normaliza
   (quita `:`/`-`, mayúsculas), valida 12 hex, guarda y hace lo mismo que `rescan`. Con `addr` vacío o null la
   borra.
3. En `findReader`:
   - Modo `"blink"` nuevo en `mode` (auto/bt/ble/wifi/blink). En `auto`, si hay `blinkAddr`, **probar blink
     primero**, antes de mirar el Bluetooth de Android, y aunque el Bluetooth de Android esté apagado.
   - Si blink funcionó, recordar `transport=blink` como los demás.
   - Si el Bluetooth de Android está apagado **y** hay `blinkAddr`, no dejar "Bluetooth de Android apagado"
     como estado final: el estado debe decir si falló el lector ("Lector no responde").
   - Sin `blinkAddr`, todo se comporta igual que hoy.
4. Batería/espera: el modo de espera por voltaje bajo ya suelta el transporte; con blink eso es cerrar el
   socket. Al volver, reconectar por el mismo camino.
5. `adb logcat -s SentraOBD` debe mostrar: dirección usada (está bien loguearla), cada comando y respuesta
   cruda, y por qué falló un intento blink.

## No tocar
- `MainActivity.java`, `BtLink.java`, `CarAudio.java` y la API pública existente de `ObdService`
  (solo se agrega `setBlinkAddress` y el modo `"blink"`).
- No mandar comandos `AT#...` al módulo ni usar `blinkService`: solo el socket.

## Entrega
- Compila con `javac --release 8 -classpath <android.jar>`. Aquí no hay Android SDK: no intentes compilar,
  pero el código debe ser Java 8 válido y usar solo APIs de Android ≤ 29 (`LocalSocket`, `LocalSocketAddress`).
- Al final, un resumen corto de los cambios y cualquier duda. No hagas commit.
