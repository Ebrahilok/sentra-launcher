# Encargo: escáner de todos los módulos (como Car Scanner)

Repo: launcher Android en Java, **sin Gradle** (`build.ps1`: `javac --release 8` contra `android.jar` 35,
`minSdkVersion 26`, `targetSdkVersion 29`). Sin librerías externas. Lee `ritual.md`, `docs/especificaciones.md`
(§5.5 y §8) y **todo** `src/com/ebrah/sentra/ObdService.java` antes de empezar. Español claro en la interfaz,
sin negro puro de fondo, mismo estilo que la hoja Motor (`motorSheet`, `showSheet`, `Theme`, `Glyph`, `pill`).

Carro: Nissan Sentra 2015 (B17), 1.8 L MR18DE, CVT. Lector: ELM327 v2.2 (Veepeak) por el socket de `blink`.
Todo debe funcionar **sin internet**.

## Lo que hay hoy
- `refreshCodes()` solo manda `03` (códigos guardados del motor, OBD genérico) y `04` para borrar.
- Con `ATH0` y sin cabecera fija; responden motor **y** transmisión (el RPM alterna 1037/1025).

## Probado a mano en este carro (05/12)
Módulo ABS/VDC por UDS sobre CAN 11 bits, 500 kbps (`ATSP6`):
```
ATSH740  ATCRA760  ATFCSH740  ATFCSD300000  ATFCSM1
10C0          -> 50 C0 ...        (sesión de diagnóstico Nissan)
1902FF        -> 59 02 FF  C1 10 3? ..  (DTC de 3 bytes + estado)
14FFFFFF      -> 54                (borrar)
```
Respuesta = petición + 0x20. Los códigos salieron como C1103, C1104, C1109, C1115.

## Qué hacer

### 1. Motor (OBD genérico), más completo
- Fijar la ECU del motor: `ATSH7E0` + `ATCRA7E8` para todo lo de modo 01/03/04/07/0A/02 (que el RPM ya no alterne).
  Volver a dejar los filtros como estaban después de escanear otros módulos.
- Leer `03` (guardados), `07` (pendientes) y `0A` (permanentes); cada código con su tipo.
- `0101`: MIL, número de códigos y **monitores de preparación** (listo / no listo / no aplica), para mostrarlos.
- Cuadro congelado (`02 02 00` para saber qué código lo provocó, y los PIDs principales con `02 xx 00`).

### 2. Escaneo de todos los módulos
- Clase nueva `CarScan.java` que usa el mismo `Link` del `ObdService` (no abrir otra conexión; pedirle al
  servicio que la preste mientras escanea, con un método tipo `ObdService.runScan(...)` que pausa el ciclo
  normal y lo reanuda al terminar, aunque falle).
- **Descubrir** módulos: para cada id de petición en `0x7E0..0x7E7` y `0x740..0x75F` (respuesta = id + 0x20
  para `0x740..`, + 0x08 para `0x7E0..`): `ATSH`, `ATCRA`, control de flujo (`ATFCSH/ATFCSD300000/ATFCSM1`),
  mandar `3E00` y si no contesta `10C0`; timeout corto (`ATST19`, ~100 ms) para que el barrido completo tarde
  menos de ~20 s. Guardar en prefs los ids que contestaron para que los siguientes escaneos vayan directo
  (con botón "Buscar módulos otra vez").
- Nombre del módulo: tabla en código con los ids comunes de Nissan (al menos 7E0 Motor, 7E1/7E2 Transmisión CVT,
  740 ABS/VDC; agrega los que conozcas con seguridad: bolsas de aire, BCM, tablero, dirección, IPDM, A/C,
  llave inteligente…). Si no lo sabes, "Módulo 0x7xx". **No inventes**: si dudas, usa el nombre genérico.
- Por módulo: leer DTC con UDS `19 02 FF` (en sesión por defecto y, si responde `7F 19 ..`, después de `10 C0`);
  si UDS no sirve, intentar KWP de Nissan `17 FF 00` / `18 00 FF 00`. Decodificar el DTC: los 2 primeros bytes
  → letra (P/C/B/U) + 4 dígitos; el tercero es el tipo de falla (mostrarlo como sufijo, ej. `C1103-1F`), y el
  byte de estado → "activo ahora" (bit 0) / "guardado" (bit 3) / "pendiente" (bit 2).
- Respuestas multi-cuadro ISO-TP: con `ATCAF1` el ELM las une; parsear con cuidado las líneas `0:`, `1:`…
- Borrar por módulo: UDS `14 FF FF FF` (con sesión si hace falta) o KWP `14 FF 00`; motor con `04`.
  Siempre con **confirmación** en pantalla. Después de borrar, volver a leer y mostrar si el código regresó.
- Seguridad: **solo** servicios de lectura y de borrar códigos (`3E`, `10 C0`/`10 01`, `19`, `17`, `18`,
  `14`, `01/02/03/04/07/09/0A`). Nada de escribir, programar, actuadores, `27`, `2E`, `31`, `11` (reset),
  ni sesiones de programación.

### 3. Descripciones sin internet
- Tabla en código (o `assets/dtc.txt` con `código|descripción`) con descripciones en español de los códigos
  **genéricos SAE** más comunes (P0xxx, P2xxx, U0xxx, C0xxx, B0xxx) y los de Nissan que conozcas con certeza
  (por ejemplo C1103/C1104/C1105/C1106 = circuito del sensor de rueda DD/DI/TD/TI, C1109, C1115…).
- Si un código no está en la tabla: "Código del fabricante (sin descripción)". **No inventes descripciones.**

### 4. Pantalla
- En la hoja **Motor**, un botón **"Escanear todo"** que abre una hoja nueva "Diagnóstico":
  - progreso del escaneo (módulo por módulo);
  - lista de módulos: nombre, ✔ sin códigos / ⚠ N códigos / "no contestó";
  - al tocar un módulo: sus códigos con descripción, tipo (activo/guardado/pendiente/permanente) y botón
    "Borrar códigos de este módulo";
  - sección Motor: monitores de preparación y cuadro congelado;
  - botón "Borrar todos" (confirmación).
- Guardar el último informe (fecha + códigos) para verlo sin conectar.
- El ⚠ del dock Motor también se enciende si el último escaneo tiene códigos activos.

### 5. Registro
`adb logcat -s SentraScan`: cada comando y respuesta cruda, y por qué un módulo no contestó.

## No tocar
- `BtLink.java`, `CarAudio.java`, `build.ps1`, `AndroidManifest.xml`. En `ObdService` solo lo necesario para
  prestar el `Link` y para el punto 1; no cambiar el transporte blink.

## Entrega
- Aquí no hay Android SDK: no compiles, pero entrega Java 8 válido con APIs de Android ≤ 29.
- Agrega en `docs/especificaciones.md` una sección "Escáner de módulos" (cómo funciona, ids, servicios usados).
- No hagas commit. Al final, resumen corto y dudas.
