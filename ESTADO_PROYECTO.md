# Estado del Proyecto — Soleil Recomp (Android)

> Última actualización: **Fase 4E** lista y subida a GitHub para compilación de APK y pruebas en Android.

## 1. ROM local analizada (NO está en GitHub)
- Archivo local: `rom_local/Soleil (Spain).md` (siempre bloqueada en `.gitignore`).
- Edición oficial de España (`GM MK-01182-00`, octubre 1994), 2 MB exactos (`2048 KB`), formato binario directo (no SMD).
- Región: **Europa PAL (50 Hz)** (`Region: E`), pero el motor corre **siempre a 60 Hz** dejando `$A10001 = 0xE0` para superar el chequeo PAL de arranque (`0x0003AC`).
- Checksum oficial verificado: `0x9878` (OK). **Ojo:** el juego ejecuta una autocomprobación de checksum al arrancar (`0x000328–0x000352`) contra `$018E`; `RomImage::patchWord16` actualiza `$018E` en memoria automáticamente.
- Guardado: **SRAM de 8 KB** en bytes impares (`0x200001–0x203FFF`).
- Controles: mando estándar de **3 botones** (Cruceta + A, B, C + Start).

## 2. Fases completadas y verificadas en Android
- **Fase 0:** Base C++20 + Android Kotlin/JNI/NDK 27 + CI automático en GitHub Actions con verificación anti-ROM.
- **Fase 1:** Cargador de ROM persistente (`ACTION_OPEN_DOCUMENT`) + proporciones exactas sin deformación (`4:3`, `16:9`, `8:7`, `1:1`).
- **Fase 2:** CPU 68000 (**Musashi**), VDP por scanline, bus Mega Drive y mandos táctiles + físicos/Bluetooth.
- **Fase 3:** Audio completo (**Z80** + **YM2612 ymfm** + **PSG SN76489** a 44.100 Hz estéreo), guardado automático **SRAM** (`soleil_save.srm`) y cabecera compacta.
- **Fase 4A:** Modo H32 (`256×224`) sin franjas negras en `4:3` y **Modo Pantalla Completa (`Full`)** con botón `Menú`, tecla `Atrás` y `Select` en mando físico (OK).
- **Fase 4B:** Firma Debug fija (`android/app/debug-test.keystore`, alias `androiddebugkey`) + renderizado extendido desde WRAM (`$FF0000`, `$FF2C04`) en `16:9`, `8:7` y `1:1`.
- **Fase 4C (commit `329eda8`):** Modo 60 Hz validado.
- **Fase 4D (commit `dc7b08c`, probada en Android):**
  - 60 Hz fijos y definitivos (OK).
  - Eliminación total del popping de sprites en los 58 puntos de recorte de la ROM (OK).
  - Fondos de interiores (casa inicial) y bordes de fin de escenario limpios sin rayas (OK).
  - HUD completo arriba del todo y alineado (manzana azul, `x0`, corazones, `MAX`, oro) en `8:7` y `1:1` (OK).
- **Fase 4E (pendiente de prueba en Android):**
  1. **Eliminación del parpadeo puntual a negro (`vdp.cpp`):**
     - `tryActivateSoleilMap()` ahora prueba la predicción continua del fotograma anterior (`prevCtx`) **antes** de comprobar `($A502 & 0xF000) == planeBase` (evitando perder 1 fotograma cuando el 68000 envuelve `$A502` de `$CFxx -> $D0xx -> $C0xx` o `$C000 -> $BFFC -> $C07C` justo en la línea 0 a 60 Hz) y tampoco descarta el fotograma si `$A4E0` está brevemente activo.
  2. **Menú de guardar / inventario limpio (`vdp.cpp`):**
     - Soleil dibuja ese menú en la capa **Window** a pantalla completa (`R18 = 0x1F`) sin borrar el mapa anterior de Plane A VRAM/WRAM. Ahora `prepareFrameMapContext()` detecta cualquier Window a pantalla completa y desactiva la extensión de mapa, dejando bordes negros totalmente limpios en `16:9`, `8:7` y `1:1`.
  3. **Mapa general sin franjas amarillas ni parpadeo (`vdp.cpp`, `engine.cpp`):**
     - Replicada en `Vdp::sampleSoleilWorldMapPlaneB()` la subrutina `0x002ECE..0x00302A` de Soleil (WRAM `$FF6C08` + flags `$FFC800` + tabla ROM `$00111400`) para dibujar los caminos/rutas del Plane B directamente sin depender del envoltorio VRAM de 256px (eliminando la franja amarilla superior en `8:7`/`1:1` y el rectángulo amarillo inferior izquierdo en `16:9`).
  4. **Pantalla de título adaptada a todos los formatos (`vdp.cpp`):**
     - Detecta la pantalla de título (`$FFC84C == 0x00039C3A`) y extiende el fondo ilustrado sin deformación en `16:9` (espejado suave en los márgenes laterales exteriores), `8:7` y `1:1` (extensión limpia de cielo superior y horizonte inferior), manteniendo centrados los sprites del logo **SOLEIL** y el texto.

## 3. Notas técnicas
- En este PC Windows no hay Java/C++/CMake locales; toda la compilación de APK ocurre en **GitHub Actions** (`ubuntu-latest`).
- Git está instalado en `C:\Program Files\Git\cmd\git.exe` y el repositorio apunta a `origin` (`https://github.com/toretto-encoder/soleil-recomp.git`, rama `main`).
- Mantener siempre `rom_local/` y `third_party/` fuera de Git.
