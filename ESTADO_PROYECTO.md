# Estado del Proyecto — Soleil Recomp (Android)

> Última actualización: **Fase 4K** lista y subida a GitHub para compilación de APK (`soleil-recomp-fase4k-debug.apk`) y pruebas en Android.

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
- **Fase 4E (commit `9db42ee`, probada en Android):**
  - Eliminación total del parpadeo a negro en todas las relaciones de aspecto (OK).
  - Menú de guardar / inventario limpio con bordes negros sin restos de mapa (OK).
- **Fase 4F (commit `0a84a5c`, probada en Android):**
  - Mapa exterior / general perfecto sin parpadeos, sin franjas amarillas y sin caminos clonados (OK).
  - Pantalla de título sin letras reflejadas ni rayas blancas verticales (OK).
  - Nombre y versión de APK sincronizados con la fase (OK).
- **Fase 4G (commit `81408f2`, probada en Android):**
  - Destello de inicio, logo SEGA y fundidos a pantalla completa (OK).
  - Menú de pausa / inventario / guardar con muro de ladrillos a pantalla completa sin deformación (OK).
  - Ocultado automático de controles táctiles al pulsar mando físico (OK).
- **Fase 4H (commit `ba395b5`, probada en Android):**
  - Reaparición automática de controles táctiles al tocar la pantalla (OK).
  - Detección de la cuadrícula granate en el selector de partida (OK, faltaba eliminar el margen negro interior de 8 px).
- **Fase 4I (commit `b979626`, probada en Android):**
  - Eliminados los huecos negros en el selector de partida, detectándose que el marco original ocupaba `312×208` descentrado dentro de `320×224`.
- **Fase 4J (commit `54bfd05`, probada en Android):**
  - Marco del selector de partida expandido y centrado al 100% en `4:3` (`320×224`) y totalmente simétrico en `16:9`, `8:7` y `1:1` (OK).
- **Fase 4K (pendiente de prueba en Android):**
  1. **Límites de cámara adaptados a relaciones de aspecto extendidas (`memory_bus.cpp`, `memory_bus.h`, `engine.cpp`, `vdp.cpp`, `vdp.h`):**
     - En `16:9` (`±53 px` horizontal), `8:7` (`±19 px` vertical) y `1:1` (`±37 px` vertical), la cámara objetivo de Soleil (`$FFA520`, `$FFA522`) se detiene exactamente al llegar el borde extendido al límite real del mapa o sub-sala (`$FFA4FA..$FFA500` en mapas jugables y `512×512` en el mapa general), sin tocar los límites de movimiento del héroe (`$B116..$B122`), el HUD ni el recorte de sprites.
     - Elimina por completo las franjas verdes lisas que aparecían al acercarse a los bordes izquierdo, derecho, superior o inferior de mapas como el Campo de Entrenamiento Refresa.
     - Si una sala/mapa es más pequeña que la ventana extendida, la centra simétricamente y usa color liso solo cuando el tile exterior `(0,0)` es uniforme (interiores como la casa inicial), cayendo a negro limpio en mapas exteriores texturizados para que nunca aparezca el verde lima de `regs_[7]`.
  2. **Cabecera y APK etiquetadas con Fase 4K (`MainActivity.kt`, `android-apk.yml`, `build.gradle.kts`):**
     - Título visible `Soleil Recomp 4K` y artefacto `soleil-recomp-fase4k-debug.apk` (`versionCode = 14`, `versionName = "0.5.11-fase4k"`).

## 3. Notas técnicas
- En este PC Windows no hay Java/C++/CMake locales; toda la compilación de APK ocurre en **GitHub Actions** (`ubuntu-latest`).
- Git está instalado en `C:\Program Files\Git\cmd\git.exe` y el repositorio apunta a `origin` (`https://github.com/toretto-encoder/soleil-recomp.git`, rama `main`).
- Mantener siempre `rom_local/` y `third_party/` fuera de Git.
