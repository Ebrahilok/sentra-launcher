# Encargo: arreglar lectura multi-cuadro del escáner (CarScan)

Prueba real 05/12 con motor encendido (log completo: `docs/encargos-codex/scan-2026-12-05-motor-encendido.log`).
ABS (0x740) y CVT (0x7E1) contestaron `19 02 FF` con respuestas ISO-TP multi-cuadro, pero la app dijo
"lectura incompleta". El ELM las devolvió **pegadas en una sola línea** sin saltos, ej. ABS:
`00B0:5902095103001:0951040009FFFF>` = longitud 0x00B, cuadro `0:` `59 02 09 51 03 00`, cuadro `1:` `09 51 04 00 09`
→ registros C1103-00 (estado 09) y C1104-00 (estado 09). CVT trae ~0xCB bytes con muchos registros.

Qué hacer en `CarScan.java` (solo ahí, y su prueba):
- Parsear multi-cuadro con o sin saltos de línea: primer campo = longitud en hex (3 dígitos), luego segmentos
  `N:` con N = 0..F (cíclico), cada uno con hasta 7 bytes (el 0 trae 6). Cortar a la longitud indicada; ignorar el
  relleno `AA`/`FF` sobrante y el `>` final.
- `59 02 <mask>` + registros de 4 bytes (3 DTC + estado). Estado 0x00 = no mostrar como código (sin falla).
- Probar con las dos respuestas reales del log (escribe una prueba Java simple `main` en `tools/` o test JUnit-free).
- Texto: "1 código" / "N códigos" (singular/plural).
- En la hoja de Motor, el `07` devolvió `47 01 01 01` = pendiente **P0101**: verifica que se muestre como pendiente.
No toques el transporte ni `ObdService`. No commit. Resumen y dudas al final.
