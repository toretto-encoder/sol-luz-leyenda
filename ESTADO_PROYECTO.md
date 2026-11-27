# Estado del Proyecto — Soleil Recomp (Android)

> Última actualización: **Fase 4N** lista y subida a GitHub para compilación de APK (`soleil-recomp-fase4n-debug.apk`) y pruebas en Android.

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
- **Fase 4K (commit `6700115`, probada en Android — RG Rotate y Retroid Pocket Classic):**
  - Límites de cámara adaptados a `16:9`, `8:7` y `1:1` eliminando las franjas verdes en los bordes de los mapas (OK).
  - Detectados dos detalles a pulir: barras de glitch de Plane B al arrancar por primera vez en la casa inicial y cortes de audio/ralentizaciones en la Retroid Pocket Classic (1240×1080 AMOLED + Android 14).
- **Fase 4L (commit `e3aef81`):**
  1. **Corrección definitiva del glitch gráfico inicial en la casa (`vdp.h`, `vdp.cpp`):**
     - En interiores donde Soleil desactiva la capa secundaria Plane B (`WRAM $FFA524 == 0x0001`), el VDP ahora omite el renderizado de Plane B (evitando que restos de VRAM del arranque o de la pantalla de título/selector se pinten como 6 barras horizontales sobre la casa y una franja duplicada en el borde inferior en `1:1`).
     - Corregido también el hardware de **DMA Fill** en `Vdp::writeData16` / `Vdp::writeControl16` para limpiar todos los bytes solicitados (`length` completo con escritura al byte alto tras avanzar dirección, igual que una Mega Drive real).
  2. **Optimización integral del motor C++ y JNI (`memory_bus.h/cpp`, `rom.h/cpp`, `vdp.h/cpp`, `audio.h/cpp`, `psg.h/cpp`, `jni_bridge.cpp`, `CMakeLists.txt`):**
     - Rutas rápidas directas para ROM y Work RAM de 8/16/32 bits en `MemoryBus` eliminando millones de divisiones `% data_.size()` por segundo.
     - Tabla precalculada de colores CRAM RGBA (`cramRgba_[3][64]`), caché de tiles cada 8 píxeles en los bucles de scanline del VDP y eliminación del borrado redundante del framebuffer por fotograma.
     - Ratios de audio precalculados en `AudioSubsystem` y `Psg`, drenaje rápido de PCM (`clear()` + `SetShortArrayRegion`) y flag `-O3` en `soleil_android`.
  3. **Hilo dedicado de emulación y sincronización de audio estable para Retroid Pocket Classic y Android 14 (`ViewportView.kt`, `AudioOutput.kt`, `MainActivity.kt`):**
     - Emulación sacada del hilo de interfaz (`Choreographer`) a un hilo dedicado de alta prioridad (`SoleilEmuThread`, `THREAD_PRIORITY_URGENT_DISPLAY`) con doble búfer de `Bitmap`, caché del rectángulo de escalado (0 asignaciones por frame) y mandos atómicos sin bloqueos.
     - `AudioTrack` con colchón inicial de ~50 ms, modo `PERFORMANCE_MODE_LOW_LATENCY` (con fallback seguro) y ajuste suave de ritmo acoplado al nivel real del búfer de audio.
- **Fase 4M (commit `2eb92c2`, probada en Android):**
  - Eliminada definitivamente la pantalla roja de checksum al cambiar relación de aspecto durante el arranque y arranque ~2,5 s más rápido (OK).
  - Detectado que el glitch de las 6 barras en la casa inicial persiste pese a omitir Plane B con `$FFA524=1`, indicando origen en otra capa/sonda pendiente de lectura en vivo.
- **Fase 4N (pendiente de prueba en Android):**
  1. **Interfaz limpia sin botón flotante `Menú` (`MainActivity.kt`):**
     - Eliminado el botón flotante `Menú` de la esquina superior derecha; el menú se abre/cierra pulsando **`Select`** (y también con la tecla `Atrás` como respaldo táctil).
  2. **Detección automática de resolución de la consola y arranque directo en Pantalla Completa (`MainActivity.kt`):**
     - Detecta automáticamente la proporción real de pantalla del dispositivo (`1:1` en Anbernic RG Rotate `720×720`, `8:7` en Retroid Pocket Classic `1240×1080`, `4:3` en consolas clásicas y `16:9` en pantallas panorámicas) y arranca directamente en modo **Full** sin controles táctiles si hay mando físico conectado.
  3. **Soporte de mandos de 6 botones (Retroid Pocket Classic) y remapeador integrado (`MainActivity.kt`):**
     - Detección automática de mandos con `KEYCODE_BUTTON_C` (`A/B/C` nativos + `R1` para `C`) y botón **`Botones`** dentro del menú (`Select` → `Botones`) con asistente guiado **`A → B → C`** y remapeo individual de `A`, `B`, `C`, `Start` y `Menú` guardado por consola en `SharedPreferences`.
  4. **Máscara de 9 bits de sprites progresivos + sonda de diagnóstico en menú (`vdp.h`, `vdp.cpp`, `engine.cpp`):**
     - Aplicada la máscara oficial de 9 bits en coordenada Y de sprites en modo progresivo (`0x01FF`).
     - Añadida una línea compacta `Diag ...` visible solo al pulsar `Select` (invisible jugando) que inspecciona `(80, 10)` en tiempo real (`M`, `PB`, `Room`, `A524`, `Plane A`, `Plane B`, `WRAM`, `Sprites`, `Window`) para localizar el origen exacto de las 6 barras en la casa inicial al instante.
  5. **Cabecera y APK etiquetadas con Fase 4N (`MainActivity.kt`, `android-apk.yml`, `build.gradle.kts`):**
     - Título visible `Soleil 4N` y artefacto `soleil-recomp-fase4n-debug.apk` (`versionCode = 17`, `versionName = "0.5.14-fase4n"`).

## 3. Notas técnicas
- En este PC Windows no hay Java/C++/CMake locales; toda la compilación de APK ocurre en **GitHub Actions** (`ubuntu-latest`).
- Git está instalado en `C:\Program Files\Git\cmd\git.exe` y el repositorio apunta a `origin` (`https://github.com/toretto-encoder/soleil-recomp.git`, rama `main`).
- Mantener siempre `rom_local/` y `third_party/` fuera de Git.
