# Sentra Launcher

Launcher (pantalla de inicio) hecho a la medida para el estéreo Android de un **Nissan Sentra 2015**.
Reemplaza la pantalla de fábrica del estéreo por una más limpia, legible bajo el sol y fácil de usar manejando.

## Qué tiene

- **Tema día y noche** que cambian solos (día de 7:00 a 19:00) o se fijan con el botón ◐.
  Día: perla y dorado, con máximo contraste para leerse bajo el sol. Noche: grafito y dorado.
- **Velocímetro por GPS** con brújula.
- **Mapa de Culiacán sin internet** (tiles de Esri descargados con `tools/fetch_tiles.py`). Tocarlo abre Waze.
- **Rendimiento km/l por tanque**: un servicio cuenta los kilómetros por GPS y, al cargar gasolina, se anotan los litros.
- **Reproductor** que muestra lo que suena: música del teléfono por Bluetooth, radio FM o memoria USB.
- **Mini widgets propios** para Bluetooth, Radio FM y USB, en lugar de las apps de fábrica del estéreo.
- **Cajón de apps** con todas las aplicaciones instaladas.

## Estéreo probado

| Dato | Valor |
|---|---|
| Fabricante del software | xyauto / xygala |
| Procesador | Qualcomm "Bengal" (Snapdragon) |
| Android | 11 |
| Pantalla | 1280 × 720, 160 dpi, 60 Hz |

Cómo se controla el Bluetooth y la radio del estéreo: ver [`docs/especificaciones.md`](docs/especificaciones.md).

## Compilar e instalar

Se compila **sin Gradle**, con las herramientas del Android SDK (aapt2, javac, d8, apksigner):

```powershell
powershell -ExecutionPolicy Bypass -File build.ps1            # solo compila -> SentraLauncher.apk
powershell -ExecutionPolicy Bypass -File build.ps1 -Install   # compila e instala por adb
```

Requisitos: Android SDK con `platforms;android-35` y build-tools, JDK 17 o más nuevo.
El workflow `.github/workflows/apk.yml` compila el APK en cada push y lo publica en Releases.

### Primera instalación en el estéreo

1. En el estéreo: menú de fábrica **701 → Configuraciones USB → modo dispositivo** (no "Host") y activar *Depuración USB*.
2. Conectar la laptop por USB e instalar con `build.ps1 -Install`.
3. Dar los permisos que no se pueden pedir desde la pantalla:

```sh
adb shell pm grant com.ebrah.sentra android.permission.ACCESS_FINE_LOCATION
adb shell pm grant com.ebrah.sentra android.permission.READ_EXTERNAL_STORAGE
adb shell pm grant com.ebrah.sentra android.permission.READ_LOGS
adb shell cmd notification allow_listener com.ebrah.sentra/com.ebrah.sentra.MediaListener
adb shell cmd package set-home-activity com.ebrah.sentra/.MainActivity
```

4. Mapa sin internet: `py -I tools/fetch_tiles.py tiles` y luego
   `adb push tiles/. /sdcard/Android/data/com.ebrah.sentra/files/tiles/`.
5. Regresar el USB a **Host** en el menú 701 para que vuelvan a funcionar las memorias USB y CarPlay.

### Volver al launcher de fábrica

```sh
adb shell cmd package set-home-activity com.android.launcher/com.xyauto.common.activity.MainActivity
```

## Créditos

- Mapas: © Esri, HERE, Garmin, © colaboradores de OpenStreetMap.
- Imagen del carro: derivada de "2013 Nissan Sentra SR front left.jpg" de Mr.choppers, Wikimedia Commons, CC BY-SA 3.0 (recortada, oscurecida y con placa; se genera con `tools/make_car.py`, no se sube porque lleva la placa).
- Hecho con ayuda de Claude.
