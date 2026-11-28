# Estado del Proyecto — Soleil Recomp (Android)

> Última actualización: **Fase 4P verificada en Android** (commit `b823a28`, APK `soleil-recomp-fase4p-debug.apk`) — ajustado en `16:9` el dosel lateral de árboles en primer plano (Campo de entrenamiento Rafresa y bosques con `Map 1F`) con límite idéntico al de `4:3`, manteniendo `8:7` y `1:1` intactos.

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
- **Fase 4N (commit `1fcd6c4`, probada en Android — RG Rotate, Retroid Pocket Classic y Retroid Pocket DUO):**
  - Interfaz limpia sin botón `Menú` (menú por `Select`), detección automática de resolución por consola, arranque directo en pantalla completa y remapeo de botones A/B/C verificados (OK).
  - Rendimiento y audio ya correctos en todas las consolas, detectándose solo una ligera pérdida puntual de suavidad de movimiento (micro-judder por desfase entre hilo libre y VSync de 60 Hz).
  - La sonda `Diag M1 PB0 R06 A524=0001 A=2102 B=0000 W=2102 Sp=0` reveló al instante la causa exacta del glitch de la casa inicial: `verifySoleilWorldMapPlaneB()` aceptaba `0x0000 == 0x0000` como coincidencia y activaba falsamente el renderizado de caminos del Mapa del Mundo (`isWorldMap = true`) sobre la casa inicial usando restos de `WRAM $FF6C08`.
- **Fase 4O (commit `b13b5d7`, probada y verificada en Android — RG Rotate, Retroid Pocket Classic y Retroid Pocket DUO):**
  1. **Eliminación 100% definitiva del glitch de las 6 barras en la casa inicial (`vdp.cpp`, `vdp.h`, `engine.cpp`):**
     - `verifySoleilWorldMapPlaneB()` exige `expected != 0U` y `prepareFrameMapContext()` solo evalúa el mapa del mundo cuando `WRAM $FFA524 == 0` (Plane B activo). Casa inicial 100% limpia desde el primer arranque (OK).
     - Retirada la sonda temporal `Diag ...` dejando la cabecera limpia (OK).
  2. **Movimiento 100% fluido y sedoso a 60 fps acoplado a VSync en hilo dedicado (`ViewportView.kt`):**
     - En pantallas de 60 Hz (`Choreographer` + `Semaphore`), el hilo dedicado `SoleilEmuThread` se sincroniza exactamente 1:1 con cada VSync sin cargar el hilo UI y sin micro-tirones (OK).
     - En pantallas de 90/120 Hz mantiene el reloj a 60.00 Hz con ajuste ultra-suave (±0,15 ms).
  3. **Cabecera y APK etiquetadas con Fase 4O (`MainActivity.kt`, `android-apk.yml`, `build.gradle.kts`):**
     - Título visible `Soleil 4O` y artefacto `soleil-recomp-fase4o-debug.apk` (`versionCode = 18`, `versionName = "0.5.15-fase4o"`).
- **Fase 4P (commit `b823a28`, probada y verificada en Android):**
  1. **Límite exacto de los árboles laterales en primer plano en `16:9` (`vdp.h`, `vdp.cpp`):**
     - En el Campo de entrenamiento Rafresa y los demás bosques con dosel lateral en Plane A (`$FFA4DC = 1`, modo parallax `$FFA54A = 2`, `Map 1F` de `512 px`: `96 px` árbol izquierdo + `320 px` centro transparente + `96 px` árbol derecho), solo en `16:9` (`426 px`) el hueco central transparente se ensancha dinámicamente `106 px` (`renderW - activeW`) sin envoltorio y su desplazamiento horizontal se remapea al rango original de `4:3`.
     - En ambos extremos (izquierdo y derecho), los árboles laterales quedan exactamente en el mismo límite sobre el área jugable que en `4:3`, eliminando el árbol envuelto en el borde izquierdo y la invasión extra en el derecho (OK). `4:3`, `8:7` y `1:1` no se modifican (OK).
  2. **Cabecera y APK etiquetadas con Fase 4P (`MainActivity.kt`, `android-apk.yml`, `build.gradle.kts`):**
     - Título visible `Soleil 4P` y artefacto `soleil-recomp-fase4p-debug.apk` (`versionCode = 19`, `versionName = "0.5.16-fase4p"`).

## 3. Resumen del estado actual (listo para continuar mañana)
- **Vídeo y proporciones:** `4:3`, `16:9`, `8:7` y `1:1` exactos sin deformación, detección automática de pantalla de la consola y arranque directo en Pantalla Completa (`Full`).
- **Calidad gráfica:** Sin glitches en casa inicial, sin parpadeos, sin franjas verdes en bordes de mapa, sin popping de sprites, HUD anclado arriba en `8:7`/`1:1`, pantalla de título, selector de partida y menús de pausa/inventario/guardar limpios.
- **Rendimiento y audio:** Emulación en hilo dedicado acoplado a VSync de 60 Hz, audio FM + PSG a 44.100 Hz estéreo sin cortes y movimiento totalmente fluido en Anbernic RG Rotate, Retroid Pocket Classic y Retroid Pocket DUO.
- **Controles e interfaz:** Menú accesible con **`Select`** (y `Atrás`), sin botón flotante `Menú`, controles táctiles auto-ocultos con mando físico, soporte de 6 botones y remapeador **`Botones`** (`A → B → C`, `Start`, `Menú`) guardado por consola.
- **Guardado:** SRAM automática (`soleil_save.srm`) y ROM guardada localmente en la app.

## 4. Notas técnicas
- En este PC Windows no hay Java/C++/CMake locales; toda la compilación de APK ocurre en **GitHub Actions** (`ubuntu-latest`).
- Git está instalado en `C:\Program Files\Git\cmd\git.exe` y el repositorio apunta a `origin` (`https://github.com/toretto-encoder/soleil-recomp.git`, rama `main`).
- Mantener siempre `rom_local/` y `third_party/` fuera de Git.
