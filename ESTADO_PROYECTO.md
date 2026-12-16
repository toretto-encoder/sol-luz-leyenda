# Estado del Proyecto — Sol, Luz y Leyenda (Trilogía RPG Mega Drive para Android)

> Última actualización: **Versión v1.0.4 (`versionCode = 155`, corrección del texto centrado `"PRESS"` / `"START BUTTON"` en el modo demo de *The Story of Thor* en `16:9` y `16:10`, sobre la base v1.0.3 con soporte `16:10`)**. Motor gráfico/audio de los 3 juegos 100 % intacto.

## 1. ROMs locales analizadas (NUNCA suben a GitHub — bloqueadas en `.gitignore`)
- **`rom_local/Soleil (Spain).md`**: `2 MB` (`GM MK-01182-00`, oct 1994), binario directo, Región `'E'` (PAL → motor a 60 Hz), 3 botones (`'J'`), SRAM `8 KB` (`0x200001–0x203FFF`), checksum `0x9878`.
- **`rom_local/Story of Thor.bin`**: `3 MB` (`GM MK-1354 -00`, nov 1994), binario directo, Región `'8'` (PAL Europa hex → motor a 60 Hz), mando **6 botones (`'J6'`)**, SRAM `8 KB` en `0x200001–0x203FFF` (comparte dirección con el 3.er MB de ROM, conmutada por `$A130F1`), checksum `0x04B6`.
- **`rom_local/Light Crusader (Europe) (En,Fr,De,Es).md`**: `2 MB` (`GM MK-01187-00`, mar 1995), binario directo, Región `'A'` (PAL Europa multidioma hex → motor a 60 Hz con selector de español), 3 botones (`'J'`), SRAM `8 KB` (`0x200001–0x203FFF`), checksum `0x8109`.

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
- **Fase 5A (commit `77d091d`, probada y verificada en Android — las 3 ROMs cargando, launcher OK, Debug OK, 6 botones de *Story of Thor* OK en Retroid Pocket Classic):**
  1. **Launcher funcional de la trilogía (`MainActivity.kt`, `NativeEngine.kt`, `strings.xml`):**
     - Pantalla inicial **«Sol, Luz y Leyenda»** con 3 tarjetas independientes (*Soleil*, *The Story of Thor*, *Light Crusader*), navegable con cruceta + A/Start o táctil, ROM y archivo `.srm` propios por juego (heredando automáticamente `soleil_local_rom.bin` y `soleil_save.srm`).
     - Botón **`Juegos`** en la barra de menú para guardar SRAM y volver al launcher.
  2. **Compatibilidad hardware de la trilogía (`rom.h/cpp`, `memory_bus.h/cpp`, `engine.h/cpp`):**
     - Detección automática de `GameId` (`Soleil`, `StoryOfThor`, `LightCrusader`) y regiones PAL hexadecimales `'8'` y `'A'` manteniendo ejecución a 60 Hz.
     - Banco SRAM `$A130F1` iniciando desactivado para cartuchos >2 MB (`Story of Thor`, 3 MB) para no solapar el 3.er MB de ROM.
     - Protocolo oficial de **mando de 6 botones** (`X/Y/Z/Mode`) en `MemoryBus` + mapeo automático para Retroid Pocket Classic y asistente `X → Y → Z` en **`Botones`**.
  3. **Modo Depuración («Modo Dios») temporal (`memory_bus.cpp`, `engine.cpp`, `jni_bridge.cpp`, `ViewportView.kt`, `MainActivity.kt`):**
     - Botón **`Debug`** controlado por `DEBUG_TOOLS_ENABLED`: velocidad rápida (`1x`/`2x`/`3x`) para los 3 juegos, y en *Soleil* Modo Dios (vida infinita), Desbloquear todo (8 manzanas + 9999 oro + todos los animales), navegación de salas (`-1`/`+1`) y teletransporte a zonas destacadas o a cualquiera de las 140 salas (`0x00..0x8B`).
  4. **APK etiquetada con Fase 5A (`build.gradle.kts`, `android-apk.yml`):**
     - Nombre de app `Sol, Luz y Leyenda`, artefacto `sol-luz-leyenda-fase5a-debug.apk` (`versionCode = 20`, `versionName = "0.6.0-fase5a"`).
- **Fase 5B (commit `cd2c210`, probada y verificada en Android):**
  1. **Eliminación de ralentizaciones originales de Mega Drive — Overclock seguro del 68000 (`vdp.h/cpp`, `engine.h/cpp`, `jni_bridge.cpp`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Activo por defecto (y conmutable desde **`Debug`** como `Sin ralentizaciones (Turbo 68K)`): duplica ciclos del 68000 en scanlines activas cuando H-Int está inactivo y cuadruplica en VBlank (`~17,5 MHz` efectivos, `~2,3×` la CPU original) manteniendo audio Z80/YM2612/PSG y efectos H-Int a `1×`. Verificado en abejas, bolas de fuego y bloques en *Soleil* sin atascos (OK).
  2. **Controles táctiles de 6 botones para *The Story of Thor* (`TouchControlsView.kt`, `MainActivity.kt`):**
     - Disposición automática de 6 botones (`A/B/C` abajo, `X/Y/Z` arriba + `MODE` y `START`) en juegos `'J6'`, conservando 3 botones en *Soleil* y *Light Crusader* (OK).
  3. **APK etiquetada con Fase 5B (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase5b-debug.apk` (`versionCode = 21`, `versionName = "0.6.1-fase5b"`).
- **Fase 5C (commit `32614a9`, verificada en Android):**
  1. **Bruma/viento lateral en Playa Anémona (`0x1C`) y Tormenta (`0x57`) en `16:9` (OK).**
  2. **Arena del jefe Baron (`0x78`) con océano infinito continuo sin parpadeo ni franjas negras (OK).**
  3. **Interiores (casas de piedra, cabañas, árbol del conejo) limpios sin basura a la derecha (OK).**
- **Fase 5D (commit `05677cf`, probada y verificada en Android):**
  1. **Extensión real con tiles y fondos continuos en arenas de jefe y salas estrechas — cero franjas negras en `16:9` (`vdp.h`, `vdp.cpp`):**
     - **Jefes de mazmorra (`0x7A..0x7E` — Ojo, Manos, Nota, Manzanas, Araña):** `FillExteriorMeta` continúa a ambos lados la roca musgosa exterior (`metatile 0x002`).
     - **Jefe Pulpo (`0x39`):** `PulpoCliff` mantiene cueva azul arriba (`y<=8`) y continúa el acantilado y suelo verde limpio sin duplicar erizos (`cols 1 / 18`) abajo (`y>=9`) (OK).
     - **Jefe Leviatán (`0x58` y `0x02`):** `LeviatanPiers` extiende el parapeto superior verde azulado (`y=0..1`) y pilares de piedra adoquinada azul (`metatile 0x130`) enmendando puentes y estanques.
     - **Jefe Final (`0x7F`):** `FinalBossCosmic` espeja simétricamente los ladrillos cósmicos de Plane B a la izquierda y continúa los octógonos de cristal azul cada `64 px` en Plane A (`y>=10`) (OK).
     - **Madre Monstruo / Corazón (`0x81`) y Altar de Cristal (`0x11` / `0x03`):** detección de perímetro de color sólido real mediante `sampleActiveLayerRgb()` en los 6 puntos exteriores, rellenando sin costuras en morado-azulado y verde azulado oscuro respectivamente.
     - **Bosque morado (`0x4E`) y resto de pasillos estrechos texturizados:** `RepeatBorder32Px` continúa orgánicamente los 2 metatiles laterales (`32 px`) a izquierda y derecha (OK).
  2. **Atajos temporales L2 / R2 de cambio rápido de sala en *Soleil* (`MainActivity.kt`):**
     - Controlados por `DEBUG_TOOLS_ENABLED` (se retirarán automáticamente en Fase 8) y compatibles con botones digitales y gatillos analógicos (con antirebote de `200 ms`) y aviso instantáneo de sala actual (OK).
  3. **APK etiquetada con Fase 5D (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase5d-debug.apk` (`versionCode = 23`, `versionName = "0.6.3-fase5d"`).
- **Fase 5E (commit `45a0189`, probada y verificada en Android — `16:9` de *Soleil* finalizado al 100%):**
  1. **Pinchos negros continuos en Jefes Manos (`0x7B`) y Nota Musical (`0x7C`) (`vdp.h`, `vdp.cpp`):**
     - Nuevo modo `SoleilOobMode::BossSpikes`: continúa a ambos lados el borde superior oscuro (`y=0`, metatile `0x020`) y los pinchos negros del borde (`y>=1`, metatile `0x100`) sin textura marrón (OK). Ojo (`0x7A`), Manzanas (`0x7D`) y Araña (`0x7E`) conservan `FillExteriorMeta` (OK).
  2. **Muros laterales sólidos en la sala del Leviatán (`0x58` y `0x02`) (`vdp.h`, `vdp.cpp`):**
     - `SoleilOobMode::LeviatanWalls` continúa el muro tallado verde azulado superior a ambos lados (remate superior liso en `y=0..7` y bloques tallados `32×16` repetidos en vertical sin ondas de agua), eliminando la sensación de muro invisible (OK).
  3. **Número de sala en vivo junto a la versión en el menú — arquitectura multi-juego (`memory_bus.h/cpp`, `engine.cpp`, `MainActivity.kt`):**
     - `MemoryBus::getCurrentRoomId()` centraliza el identificador de sala por `GameId` (*Soleil* `$FFFE76` activo desde ya; *The Story of Thor* y *Light Crusader* listos para conectar en Fases 6 y 7) en una cabecera de 2 filas compactas legible incluso en `1:1` y `8:7` (OK).
  4. **Opción Salir de la app (`MainActivity.kt`):**
     - Botón rojo **`Salir`** en la cabecera del menú en partida (guarda SRAM + confirmación) y botón **`Salir de la app`** en el launcher (OK).
  5. **APK etiquetada con Fase 5E (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase5e-debug.apk` (`versionCode = 24`, `versionName = "0.6.4-fase5e"`).
- **Fase 5F (commit `ac95a81`, probada en Android — jefes verificados OK):**
  1. **Cielo azul continuo sin envoltorio vertical en Plane B (`vdp.h`, `vdp.cpp`):**
     - Detección por firma directa de `MapB` en WRAM `$FF6C04` (`0x1B`, `0x04`, `0x2D`, `0x3B`): fija `worldY = 0` arriba cuando `mdY + wrappedVScrollB < 0` y continúa `ty=15` abajo en `1:1`.
  2. **Cárcel (`0x2C` y `0x88`) sin espejado superior/inferior (`vdp.cpp`):**
     - Eliminado el espejado de `RepeatBorder32Px` (refinado en Fase 5G con ladrillos oscuros en lugar de negro plano).
  3. **Jefes Manos (`0x7B`) y Nota Musical (`0x7C`) con estatuas completas arriba (`vdp.cpp`) (OK).**
  4. **Jefes Oruga/Ojo (`0x7A`), Manzanas/Corazones (`0x7D`) y Araña (`0x7E`) sin corte superior + Pulpo (`0x39`) (`vdp.cpp`) (OK).**
- **Fase 5G (commit `f31ad02`, probada y verificada en Android — *Soleil* CERRADO al 100 % en `4:3`, `16:9`, `8:7` y `1:1`):**
  1. **Cielo azul continuo en la Torre de Babel / Jefe Cuerda Roxie (`0x24` / `0x47`, `MapB 0x59`) (`vdp.h`, `vdp.cpp`):**
     - `MapB 0x59` coloca 16 px de cielo azul (`0x0D7`) en `ty=15` y hierba verde (`0x107`) en `ty=14`. Añadida firma `(topMeta=0x0D7, row14Meta=0x107, botMeta=0x0D7)` con `planeBSkyShiftY = 16` y `planeBBottomRowY = 224`, continuando el cielo azul arriba y la hierba abajo sin costuras en `8:7` y `1:1` (OK).
  2. **Ladrillos de piedra oscuros en la Cárcel (`0x2C` y `0x88`) (`vdp.h`, `vdp.cpp`):**
     - Nuevo modo `SoleilOobMode::JailDarkBricks`: rellena arriba y abajo con los propios ladrillos de piedra de la cárcel (`metatile 0x005`) usando nivel de sombra `0` (50 % de brillo, respetando HUD al 100 %) para un acabado oscuro elegante en lugar de negro plano (OK).
  3. **Columna central continua en la sala `0x38` y las 17 salas con el mismo fondo (`MapA 0x42` y `0x58`) (`vdp.h`, `vdp.cpp`):**
     - Nuevo modo `SoleilOobMode::CabinColumn`: en `ty < 0` (`8:7` y `1:1`), clona verticalmente los metatiles `0x003` (col 9) y `0x004` (col 10) de la columna central de madera y conserva el fondo uniforme (`0x000`) en el resto, cubriendo automáticamente las 18 salas (`0x35..0x38`, `0x4A..0x4D`, `0x4F`, `0x5B`, `0x5E..0x61`, `0x6F..0x72`) (OK).
  4. **APK etiquetada con Fase 5G (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase5g-debug.apk` (`versionCode = 26`, `versionName = "0.6.6-fase5g"`).
- **Fase 6A (commit `9040def`, probada en Android — rendimiento fluido en las 3 consolas, Modo Debug y salto de zonas OK):**
  1. **Análisis interno completo de `rom_local/Story of Thor.bin` (3 MB, `GM MK-1354 -00`, 6 botones):**
     - Estructuras de tilemap completo sin compresión en WRAM: **`$FF1716`** (Plane A, `$C000`) y **`$FF173E`** (Plane B, `$E000`), con puntero directo a palabras VDP de 16 bits en `+$16` (`$FF3FAC+`), dimensiones en tiles (`+$20`, `+$22`), stride shift (`+$24`), cámara (`+$00`, `+$04`) y límites reales de sala (`$FF177A` = `ancho-320`, `$FF177C` = `alto-240`).
     - Zona actual en **`$FF0E40`** (`(área << 8) | sala`, estado de juego `$FF10AE` = `0x08`/`0x0C`), tabla oficial de desarrollo en **`$05D918`** con las **186 zonas válidas** y coordenadas de entrada, 9 recortadores de sprites en `0x00AD60..0x00B91A`, y variables de jugador (`$FF1A70..$FF1A76` HP/SP, `$FF0D7A` 4 espíritus + flag Area Select, `$FF0D82..$FF0DBA` armas infinitas/objetos/gemas).
  2. **Modo Depuración completo para *The Story of Thor* (`rom.h/cpp`, `memory_bus.h/cpp`, `engine.h/cpp`, `jni_bridge.cpp`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Número de zona en vivo en cabecera (`Thor 6A · Zona XX-YY`), **Modo Dios** (HP y SP infinitos), **Desbloquear todo** (4 Espíritus, 7 armas con usos infinitos, 16 objetos, gemas al máximo y Max HP/SP), salto rápido de zona con **`L2`/`R2`**, selector de zonas destacadas y selector dinámico de las **186 zonas** leídas en vivo desde la ROM local (trampolín seguro en memoria hacia el cargador oficial `$00CBB8`).
  3. **Primera versión jugable en pantalla extendida (`16:9`, `8:7` y `1:1`) (`vdp.h/cpp`, `rom.cpp`, `memory_bus.cpp`):**
     - Perfil `ThorMapContext` completamente aislado del código de *Soleil*: renderizado directo desde los tilemaps WRAM de Plane A y Plane B con verificación en vivo de 12 puntos contra VRAM (manteniendo títulos, diario, mapa del mundo y finales centrados y limpios).
     - Recorte suave de cámara en `16:9`, `8:7` y `1:1` (trampolín en memoria en `$00D250`) y ampliación de los 9 recortadores de sprites (cero popping lateral/vertical) + omisión segura del bucle de checksum en arranque (`0x000354`).
  4. **APK etiquetada con Fase 6A (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase6a-debug.apk` (`versionCode = 27`, `versionName = "0.7.0-fase6a"`).
- **Fase 6B (commit `0329d0f`, probada en Android):**
  1. **Eliminación definitiva de los glitches laterales (`16:9`) y superiores/inferiores (`8:7` y `1:1`) tras entrar en interiores como la casa del anciano (`0F-00`) (`vdp.h`, `vdp.cpp`) (OK).**
  2. **HUD vertical anclado a los extremos reales en `16:9` (`vdp.cpp`) (OK, refinado en 6C).**
  3. **Disolución suave en los bordes superior e inferior en `1:1` y `8:7` (`vdp.cpp`) (OK en intro del espíritu, restringida en 6C para dejar título y diario con bordes limpios).**
  4. **APK etiquetada con Fase 6B (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase6b-debug.apk` (`versionCode = 28`, `versionName = "0.7.1-fase6b"`).
- **Fase 6C (commit `306933e`, APK `sol-luz-leyenda-fase6c-debug.apk` probada en `16:9` — pulido fino de `16:9`, `8:7` y `1:1` en *The Story of Thor*, *Soleil* 100 % intacto):**
  1. **Fin del salto de 1 frame del HUD a posición `4:3` al cambiar de lado en `16:9` (`vdp.cpp`):**
     - En VBlank (`0x00239C`), *The Story of Thor* anima el HUD deslizándolo fuera de un borde (`0x0020 -> 0x0000`) y saltando al borde opuesto (`0x0158 -> 0x0138`) justo después del DMA de la tabla de sprites SAT, provocando 1 frame de desfase al leer `$FF185A` en WRAM.
     - Ahora cada sprite del HUD (`0x0781..0x07A7`, `0x05C7`, alta prioridad) se desplaza según su propia coordenada `sprX` real en SAT (`sprX < 160` → `-offsetX`; `sprX >= 160` → `+offsetX`), quedando 100 % sincronizado frame a frame en ambos lados (jugador y barra de jefe).
  2. **Fin del recorte a `4:3` al cambiar de zona en `16:9` / `8:7` / `1:1` (`vdp.h`, `vdp.cpp`):**
     - Al cambiar de zona, el juego inicia un fundido a negro asíncrono (`0x002E56`) y acto seguido borra `$FF1716`/`$FF173E` y sobreescribe `$FF3FA8+` descomprimiendo los tiles de la nueva zona (`0x00D604..0x00D694`) mientras la sala anterior sigue visible en VRAM fundiéndose a negro.
     - `Vdp` conserva una instantánea ligera `thorSavedWram_` de los tilemaps activos y, si la lectura viva falla durante el fundido, la re-verifica en vivo contra la VRAM actual para mantener el fotograma extendido intacto durante todo el fundido (ampliando además la tolerancia de salto de cámara `deltaH <= 160`, `deltaV <= 128`).
  3. **Difuminado suave en `8:7` y `1:1` solo en la intro del espíritu (`vdp.cpp`):**
     - `thorSoftEdge` se activa exclusivamente cuando `$FF10AE == 0x0010` (secuencia narrativa inicial con el espíritu en llamas), devolviendo bordes negros limpios y nítidos a la pantalla de título (`$FF10AE == 0x0004`) y al selector de diario/archivo (`$FF10AE == 0x0008`).
  4. **APK etiquetada con Fase 6C (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase6c-debug.apk` (`versionCode = 29`, `versionName = "0.7.2-fase6c"`).
- **Fase 6D (en curso — pulido visual de salas estrechas y jefe serpiente de piedra en `16:9`, `8:7` y `1:1` en *The Story of Thor*, *Soleil* 100 % intacto):**
  1. **Jefe serpiente de piedra (`07-04 BOSS`) 100 % nativo a pantalla completa en `16:9` (`vdp.h`, `vdp.cpp`):**
     - `07-04` usa Plane B (`256×32` = `2048×256 px`) para el pasillo y Plane A (`128×64` = `1024×512 px`) para la cabeza/cuello de la serpiente gigante (`44 tiles = 352 px` en `cols 32..75`), con la cámara fijada en `x = 1728` (`2048 - 320`).
     - Ahora `extendRightBay16` continúa sin costuras la bahía arquitectónica final de 16 tiles (`cols 240..255`: 2 pilares + hornacina con estatua + suelo adoquinado de periodo 8) hasta el borde derecho de `16:9` y deja de recortar Plane A en `mdX = 320`, mostrando toda la serpiente unida a su mandíbula y sin corte recto vertical.
  2. **Extensión real de agua/fondos envolventes de Plane B en bordes abiertos (`vdp.h`, `vdp.cpp`):**
     - Detección automática por lado (`openLeftPlaneB` / `openRightPlaneB`) cuando Plane A es transparente en el borde y Plane B tiene tiles reales envolventes (ej. agua animada del foso a la izquierda de `0C-08` y a la derecha de `0C-0A`), dibujando Plane B a brillo completo hasta el borde real de `16:9`.
  3. **Disolución atmosférica suave con textura reflejada en las ~90 salas estrechas de `320 px` (`vdp.h`, `vdp.cpp`):**
     - En salas donde el juego solo dibujó `40 tiles` (`320 px`, `maxCamX == 0`, como `05-00`, `08-01`, `08-06`, `0A-03`, `0A-0A`, `0B-07`, `0B-0C`, `0C-04`, `0C-06`, `0C-07`, borde derecho de `0C-08`) y en bordes verticales estrechos de `8:7`/`1:1`, los tiles exteriores se reflejan sin estiramientos y se disuelven suavemente a lo largo de `32 px` (`4 px` interiores + `28 px` exteriores, sin oscurecer sprites ni HUD) hacia negro profundo o el morado oscuro de cueva (`<= 48` leído en vivo de CRAM para acompañar fundidos), eliminando todos los cortes rectos bruscos y bloques lisos verdes/caqui.
  4. **APK etiquetada con Fase 6D (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase6d-debug.apk` (`versionCode = 30`, `versionName = "0.7.3-fase6d"`).
- **Fase 6E (en curso — fondo sólido uniforme en cabañas e interiores cerrados en `16:9`, `8:7` y `1:1`, *Soleil* 100 % intacto):**
  1. **Detección automática de perímetro sólido uniforme (`vdp.h`, `vdp.cpp`):**
     - Muestrea ambos bordes laterales (`x = 0, 3` y `x = 316, 319` cada 8 px) y los bordes superior/inferior (`y = 0, 3` y `y = 220, 223`) mediante `sampleActiveLayerRgb()`.
     - En interiores cerrados rodeados por un mismo color sólido (como la cabaña del anciano `0F-00`, `0F-01`, `06-xx`, etc.), extiende ese color sólido exacto a toda la pantalla en `16:9`, `8:7` y `1:1` sin degradado a negro (actualizándose en vivo también durante el fundido al salir de la cabaña).
     - En todas las demás salas estrechas con bordes texturizados o cortados (`0C-04`, `0C-06`, `0C-07`, `05-00`, `08-06`, `0A-0A`, `0B-07`, `0B-0C`, borde derecho de `0C-08`) conserva la disolución suave de Fase 6D, y mantiene intactos `07-04` (jefe serpiente) y `0C-08`/`0C-0A` (agua Plane B).
  2. **APK etiquetada con Fase 6E (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase6e-debug.apk` (`versionCode = 31`, `versionName = "0.7.4-fase6e"`).
- **Fase 6F (en curso — pulido final de transiciones, `11-00`, `0F-00` y jefes `1:1`/`8:7` en *The Story of Thor*, *Soleil* 100 % intacto):**
  1. **Fin del parpadeo al cambiar de zona en todas las resoluciones (`vdp.cpp`):**
     - Durante partida (`$FF10AE == 0x08/0x0C`), cuando el juego apaga el display (`R1 bit 6 = 0`) tras restaurar la paleta en `$00230C` y cambiar `R7` en `$00D886` (como `00-01 -> 00-06` o `09-00 -> 09-01`), se pinta negro puro en lugar del color restaurado de `CRAM[R7]`.
     - Además, `renderScanline()` lee siempre los tilemaps WRAM desde la instantánea `thorSavedWram_` tomada en la línea 0, evitando parpadeos/desgarros si `$00D660` sobrescribe `$FF3FA8+` a mitad de fotograma (como `00-01 -> 00-07` o `0B-0B -> 0B-0C`).
  2. **Zona `11-00` (`KOYA.CLIFF1`) y `11-01` (`KOYA.CLIFF2`) a pantalla completa `16:9` (`vdp.h`, `vdp.cpp`):**
     - Ampliado el muestreo de verificación de Thor a 18 puntos (`x = 16, 48, 120, 200, 272, 304`) y permitido activar el plano primario transparente cuando el plano secundario (cielo/nubes) coincide con tiles reales no vacíos contra VRAM, evitando que caiga a 4:3 con franjas negras.
  3. **Salida limpia de la cabaña del anciano (`0F-00`) y demás interiores en `8:7` y `1:1` (`vdp.cpp`):**
     - Los bordes sólidos exteriores (`solidLeft/Right/Top/Bottom`) tapan ahora todos los sprites que no sean el HUD (`!sprIsHud[dstX]`), evitando que las piernas de Ali asomen por debajo de la puerta al salir de la cabaña.
  4. **Bordes verticales limpios en los jefes `0C-15` y Jefe Final `0B-0F` en `1:1` y `8:7` (`vdp.cpp`):**
     - Sustituida la reflexión vertical por fijación de la fila límite exacta (`bT` arriba, `bB - 1` abajo) con disolución suave hacia negro, eliminando reflejos invertidos del jefe y de las calaveras/acantilados.
     - En `0B-0F` ("Bienvenido a la nada"), los límites verticales se ajustan al cuadro activo de `224 px` para evitar que Plane B (`f16 = 0303`) envuelva las columnas azules inferiores sobre la frente del jefe.
  5. **APK etiquetada con Fase 6F (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase6f-debug.apk` (`versionCode = 32`, `versionName = "0.7.5-fase6f"`).
- **Fase 6G (en curso — correcciones detectadas tras completar *The Story of Thor*, *Soleil* 100 % intacto):**
  1. **Fin del parpadeo lateral en `0C-06` en `16:9` (`vdp.h`, `vdp.cpp`):**
     - Histéresis por zona (`thorCtx_.roomId`): si ya se detectó borde sólido en la sala actual, se mantiene mientras el color dominante de ambos bordes laterales coincida en ≥ 80 % de las muestras (actualizando el color en vivo), evitando que las motas sueltas del suelo marrón alternen entre marrón sólido y degradado a negro.
  2. **Análisis del jefe Golem de piedra (puertas que desaparecen):**
     - Confirmado en la ROM original: las puertas y antorchas son sprites y se alcanza el tope software de **80 sprites** (`cmpi.w #$0050,d2` en 12 puntos `0x00A548..0x00B8D6`, buffer SAT `$FF13CC..$FF164B`). Solucionable en Fase 6H ampliando el límite por encima de 80 sprites si el usuario lo desea.
  3. **Glitch en escena de créditos finales (pendiente de prueba rápida):**
     - La escena no usa el perfil extendido `16:9` (franjas negras laterales); pendiente comprobar si se reproduce en `4:3` o con `Turbo 68K` desactivado.
  4. **APK etiquetada con Fase 6G (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase6g-debug.apk` (`versionCode = 33`, `versionName = "0.7.6-fase6g"`).
- **Fase 6H (en curso — cierre definitivo de *The Story of Thor*, *Soleil* 100 % intacto):**
  1. **Degradado constante sin saltos en `0C-06` (`vdp.cpp`):**
     - El borde sólido uniforme (`solidLeft`/`solidRight`) se restringe a salas cerradas de una pantalla (`maxCamY == 0`, como cabañas `0F-00`, `0F-01`, `06-xx`), de modo que pasillos verticales con muros distintos arriba como `0C-06` mantienen el degradado suave continuo de principio a fin sin cambios bruscos.
  2. **Fin definitivo del glitch en créditos finales (`vdp.h/cpp`, `engine.cpp`):**
     - `Turbo 68K` se desactiva automáticamente durante las secuencias cinemáticas y créditos de *The Story of Thor* (`!vdp_.isThorMapActive()`), conservando toda la velocidad Turbo 68K durante el juego real y dejando *Soleil* 100 % intacto.
  3. **Ampliación del límite original de 80 a 127 sprites + acceso directo al Golem (`memory_bus.h/cpp`, `rom.cpp`, `vdp.cpp`, `MainActivity.kt`):**
     - Tabla SAT reubicada a un buffer virtual extendido de `1024 B` (`$00A13100..$00A134FF`), DMA de VBlank actualizado (`0x001FB8`), los 12 topes `0x0050` elevados a `0x007F` (127 sprites) y VDP configurado a 127 sprites totales/por línea para *The Story of Thor* (puertas y antorchas del Golem de piedra siempre visibles).
     - Añadidos accesos directos en el menú **Debug** a `0C-14 — Jefe Golem de Piedra (12-20 BOSS)` y `0C-06 — Puente Fortaleza`.
  4. **Opción A — Haz de luz cálida sutil en salidas inferiores (`vdp.h`, `vdp.cpp`):**
     - Lee automáticamente el script de salida activo de la sala (`$FF16EC`) y el mapa de colisiones en WRAM (`$FF1766`/`$FF1770`) para iluminar suavemente los `18 px` inferiores del suelo justo en el tramo transitable de cada salida hacia abajo (con respiración lenta y sin tapar sprites ni HUD), activo en `4:3`, `16:9`, `8:7` y `1:1`.
  5. **APK etiquetada con Fase 6H (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase6h-debug.apk` (`versionCode = 34`, `versionName = "0.7.7-fase6h"`).
- **Fase 6I (commit `6bde4ef`, probada en Android):**
  - El haz de luz cálida en `08-03` se vio exactamente como se buscaba (OK), pero reveló 3 errores técnicos que se corrigen en Fase 6J: `0C-06` usa Plane B como plano primario (`!primaryIsPlaneB` bloqueaba `extend0C06Sides`), el Jefe Golem de Piedra es `05-0A` (`05-10 BOSS`) y no `0A-0F`, y el mapa de colisiones usa los 4 bits bajos contra la tabla `$00987C` (`0x10` = muro, `0x01`/`0x81` = suelo) en la fila límite inferior (`ty = mapHTiles - 1`), no el bit 7.
- **Fase 6J (commit `8566387`, probada en Android):**
  - **`0C-06` (Puente Fortaleza) verificado OK y cerrado.**
  - Haces de luz en salidas inferiores operativos en todo el juego; revisión detallada en Android identificó falsos positivos por invasión de sala siguiente (`07-05`, `0C-15`), confusión `$41`/`$40` (`0C-03`), salas donde no conviene luz (`0C-14`, `0C-01`, `0B-0B..0D`), faltantes `0E-00`/`0E-01`, acceso al pasillo superior de `0A-0C` y defectos de borde en `12-00`.
- **Fase 6K (commit `9bb1f39`, probada en Android):**
  - Verificados los haces de luz en salidas inferiores salvo la parte izquierda de `0E-01`, detectado el recorte vertical en `8:7`/`1:1` y la persistencia del marcador rojo/amarillo en `12-00`, y localizada la condición exacta de Rock Monster II en `0A-00`.
- **Fase 6L (commit `830c468`, probada y verificada al 100 % en Android — *The Story of Thor* CERRADO, *Soleil* 100 % intacto):**
  1. **Acceso directo inmediato al Jefe Golem II (`Rock Monster II`) en `0A-00` (`memory_bus.cpp`, `MainActivity.kt`) — VERIFICADO OK:**
     - Localizado en el script de objetos de `0A-00` (`0x04C6C8..0x04C914`): Rock Monster II (`0x008C` con 3 puertas y 2 antorchas) solo aparece si los 11 flags de área `0x23..0x2D` en `$FF0E1C` están a `1` y el flag `0x35` (derrotado) está a `0`; en caso contrario salta a `0x04C816` y genera las 3 gárgolas.
     - Añadido el acceso directo Debug **`Jefe Golem II — Rock Monster II (0A-00)`** (`0x10A00`), que activa `$FF0E20 |= 0xF8`, `$FF0E21 |= 0x3F`, limpia `$FF0E22 & ~0x20`, preserva `$FF0E1C` fijando `$FF0E40 = 0x0A, $FF0E41 = 0xFF` y teletransporta directamente al combate en `(256, 208)`. Verificado en Android: límite de 127 sprites funcionando perfecto y cero sprites desaparecidos (OK).
  2. **Haz de luz exacto en `0E-01` (`vdp.cpp`) — VERIFICADO OK:**
     - Acotado exclusivamente al tramo de la alfombra roja central (`x = 208..304`, centrado en `256`), eliminando por completo la iluminación sobrante del suelo izquierdo (OK).
  3. **Corrección definitiva de `12-00` (`UCHI.ISLAND`) en `16:9`, `8:7` y `1:1` (`vdp.cpp`) — VERIFICADO OK:**
     - Restaurado el alto vertical completo en `8:7` y `1:1` (retirando el recorte `baseCamY..baseCamY+224` y los bordes negros `solidTop`/`solidBottom` de Fase 6K).
     - En `renderScanline()` (Plane A y Plane B), `evalThorCol()` y el muestreo WRAM se aplican también cuando `thorPriOriginX + mdX >= viewMaxX` (`thorOobX`), de modo que con `viewMaxX = 316` el borde derecho refleja agua limpia y funde a negro sin leer jamás los marcadores rojo/amarillo de `wx = 320..327` (OK).
  4. **APK etiquetada con Fase 6L (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase6l-debug.apk` (`versionCode = 38`, `versionName = "0.7.11-fase6l"`).
- **Fase 5H (en curso — pulido fino final de *Soleil* tras partida completa, *The Story of Thor* 100 % intacto):**
  1. **Arena de jefe Patoso / Marionetas en presente (`0x41`) y pasado (`0x74`, `MapA 0x4F`) (`vdp.h`, `vdp.cpp`):**
     - Nuevo modo `SoleilOobMode::PatosoArena`: cuando el combate bloquea la cámara en `(0x06B0, 0x02F0)` (`1712, 752`), fija `viewMinX = 1680` (`tx = 105`, conservando el muro vertical oliva real y la esquina de ladrillo) y `viewMaxX = 2048` (`tx = 128`, conservando el acantilado derecho único), rellenando ambos exteriores con tierra/meseta marrón uniforme (`metatile 0x01D`) para eliminar tanto la roca roja/lianas de la estancia contigua a la izquierda como el acantilado duplicado a la derecha.
  2. **Fin de combate del Jefe Leviatán (`0x8C` / 140, `MapA 0x02`) (`vdp.cpp`, `memory_bus.cpp`, `MainActivity.kt`):**
     - Incluida la sala `0x8C` en `fixedSingleScreen` y `SoleilOobMode::LeviatanWalls` (comparte exactamente el mismo mapa `0x15E1B8` que `0x02`), eliminando las franjas negras laterales y continuando los muros tallados a ambos lados igual que en `0x58`. Añadida también al selector Debug (`0x00..0x8C`).
  3. **Esquina inferior derecha de la Iglesia de Soleil (`0x07` presente y `0x85` pasado, `MapA 0x0E`) (`vdp.cpp`):**
     - Limitado `viewMaxY <= 480` (`ty < 30`) cuando `bestCamY < 480` en la nave superior, ocultando con el propio fondo verde sólido los restos de muro de otra estancia situados en `ty = 30..31, cols 22..30` sin afectar a la estancia inferior (`ty >= 48`).
  4. **Aclaración y limpieza de los 2 iconos no identificados en el menú (Mano y Ojo) (`memory_bus.cpp`):**
     - Identificados en la ROM original como dos iconos de depuración de los programadores de Nextech/Sega (`bit 3` Mano en `0x031C12` = desbloquear animales/flags internos; `bit 4` Ojo en `0x031C5E` = recarga/salida instantánea `$A4D6=0xFFFF`, descripción `? ? ? ?`). `applySoleilDebugUnlockAll()` ahora escribe `0x000FFFE7` (solo botones legales + los 15 animales reales incluyendo el Huevo en el bit 19, sin activar bits 3 ni 4).
  5. **Corrección en memoria del bug original de 1994 — Chica de Pueblo Soleil con texto duplicado de Ciro (`rom.cpp`):**
     - En `RomImage::scanSoleilSpritePatches()`, si coincide la firma exacta de 8 bytes `FF00 0019 0002 0000` en `0x0110F4..0x0110FA` (registro NPC de la chica fuera de la casa), parchea en memoria `0x0110F8` de `0x0002` (diálogo de Ciro el perro) a `0x0001` (texto ininteligible humano `<F3>` `"!$&,;$(=*&!'"`, con recálculo automático de checksum), dejando intacto al perro Ciro dentro de la casa (`0x01520E`).
  6. **APK etiquetada con Fase 5H (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase5h-debug.apk` (`versionCode = 39`, `versionName = "0.7.12-fase5h"`). Verificados OK en Android: Leviatán fin de combate (`0x8C`) y desaparición de los 2 iconos de depuración (Mano/Ojo).
- **Fase 5I (en curso — corrección exacta de Pueblo de Iris, destello 1 frame en Iglesia y accesos directos Debug con triggers listos, *The Story of Thor* 100 % intacto):**
  1. **Corrección exacta del bug original de 1994 en Pueblo de Iris (`rom.cpp`):**
     - Revertido el parche erróneo de `0x0110F8` (pertenecía a la tabla de entradas `0x00FDD6` de `0x20`) y aplicado el parche real en `0x015148` (`0x0002 -> 0x0001`, firma exacta `0001 0018 0002 0000` en el script `0x0150F0` de `Sala 0x19` Pueblo de Iris): el grupo de texto `0x18` compartía puntero `0x1C6CAE` con `0x19` (casa de Ciro), por lo que la chica fuera de la casa leía el diálogo de Ciro (`B628=2`) en lugar de `<F3>` (`B628=1`, `"!$&,;$(=*&!'"`). Ciro dentro de la casa (`0x01520E`, `Sala 0x48`) queda 100 % intacto.
  2. **Fin del destello de 1 fotograma al salir de la Iglesia (`vdp.cpp`):**
     - `isChurchMap0E` comprueba ahora además la firma directa de `MapA 0x0E` en WRAM (`512×1024`, `(0,0)=0x000`, `(6,24)=0x009`, `(7,24)=0x0B3`, `(22,30)=0x008`) y acota `viewMaxY <= 464`, evitando que asome 1 fotograma cuando `$FE76` ya cambió a `0x0001` durante el fundido de salida.
  3. **Accesos directos Debug «listos para probar» con flags y entradas exactas (`memory_bus.cpp`, `MainActivity.kt`, `INSTRUCCIONES.md`):**
     - Registrada en `INSTRUCCIONES.md` como regla permanente para todos los cambios futuros.
     - Añadidos al principio de **Debug → Saltar a zona destacada**: `★ Jefe Patoso / Marionetas — Presente` (`0x10041`, entrada `0x0B`, `flag 0x31=0`, `0xD3=0`, `0xCF=0`, `$C53F bit7=0`), `★ Jefe Patoso / Marionetas — Pasado` (`0x10074`, entrada `0x0B`, `flag 0xCF=1`, `0xD7=0`), `★ Jefe Maestro Marioneta — Presente` (`0x10042`), `★ Jefe Maestro Marioneta — Pasado` (`0x10075`), `★ Pueblo de Iris — Chica texto Ciro` (`0x10019`, entrada `3` justo delante de la chica y la casa de Ciro, `flag 0x7D=0`, `0x42=0`) y `★ Iglesia de Soleil — Salida inferior` (`0x07`).
  4. **APK etiquetada con Fase 5I (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase5i-debug.apk` (`versionCode = 40`, `versionName = "0.7.13-fase5i"`). Verificados OK en Android: niña de Pueblo de Iris, Iglesia sin parpadeo, arena de Patoso y accesos directos Debug.
- **Fase 5J (en curso — cierre definitivo de *Soleil*, *The Story of Thor* 100 % intacto):**
  1. **Muros laterales simétricos de ladrillo en Jefe Maestro Marioneta (`0x42` presente y `0x75` pasado, `MapA 0x50`) (`vdp.h`, `vdp.cpp`):**
     - Nuevo modo `SoleilOobMode::MarionetaArena`: cuando el combate bloquea la cámara en `(0x00B0, 0x0020)` (`viewMinX = 176`, `viewMaxX = 496`), cierra ambos laterales con el borde de muro vertical real (`metatile 0x07F` en `tx = 10` y `tx = 31`) y el muro de ladrillos de la sala (`metatile 0x0DE`) en el resto, eliminando las franjas verticales de sombra duplicadas y conservando ambas paletas (marrón en `0x42`, morado en `0x75`). Accesos directos ya disponibles al principio de **Debug → Saltar a zona destacada**.
  2. **APK etiquetada con Fase 5J (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase5j-debug.apk` (`versionCode = 41`, `versionName = "0.7.14-fase5j"`). Descartados los ladrillos laterales a petición del usuario para conservar el mapa real sin cambios.
- **Fase 5K (en curso — cierre definitivo de *Soleil*, *The Story of Thor* 100 % intacto):**
  1. **Sala de Maestro Marioneta (`0x42` presente y `0x75` pasado, `MapA 0x50`) sin cambios visuales al iniciar/terminar el combate (`vdp.cpp`):**
     - Conserva la vista completa del mapa real `[0..512)×[0..512)` incluso cuando `0x028EB0` bloquea la cámara en `(176, 32)` durante el combate, evitando cualquier cambio visual brusco a la izquierda y continuando suelo uniforme `0x01D` más allá del borde derecho real (`x >= 512`) sin añadir ladrillos ni duplicar sombras.
  2. **APK etiquetada con Fase 5K (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase5k-debug.apk` (`versionCode = 42`, `versionName = "0.7.15-fase5k"`).
- **Fase 5L (en curso — cierre definitivo de *Soleil*, *The Story of Thor* 100 % intacto):**
  1. **Fin del desplazamiento de cámara al iniciar Maestro Marioneta (`0x42` y `0x75`) (`memory_bus.cpp`):**
     - Al comenzar el combate, `0x028EB0` bloquea `$A4FA=$A4FC=176`, lo que en `16:9` movía la cámara de `139` a `176` (`+37 px` a la derecha) sacando el muro derecho `37 px` hacia dentro. Ahora `clampSoleilCameraTarget` acota `0x42`/`0x75` con `[0..mapMax]` y `pad` (`camX <= 139` en `16:9`), manteniendo el muro derecho a ras de pantalla sin moverse ni 1 píxel (y verificando en `0x024420` que la rutina usa su registro interno `d2` y termina siempre sin bloqueos).
  2. **APK etiquetada con Fase 5L (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase5l-debug.apk` (`versionCode = 43`, `versionName = "0.7.16-fase5l"`).
- **Fase 5M (en curso — cierre definitivo de *Soleil*, *The Story of Thor* 100 % intacto):**
  1. **Acotado de `$A4FA` en `MemoryBus::write16` para Maestro Marioneta (`0x42` y `0x75`) (`memory_bus.cpp`):**
     - El motor de cámara del 68000 en `0x018950` compara `$A4F2` con `$A4FA` y forzaba la cámara hasta `176` aunque `$A520` estuviera acotado a `139`. Ahora `write16` también limita `$A4FA <= mapMax - padX` (`139` en `16:9`) en `0x42` y `0x75`, manteniendo el muro derecho a ras de pantalla sin moverse ni 1 píxel al empezar el combate y conservando `$A4FC` intacto para los límites del jugador (`0x018874`).
  2. **APK etiquetada con Fase 5M (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase5m-debug.apk` (`versionCode = 44`, `versionName = "0.7.17-fase5m"`). Verificado OK en `16:9` y `4:3`.
- **Fase 5N (commit `ac0a208`, probada y verificada al 100 % en Android — *Soleil* CERRADO DEFINITIVAMENTE, *The Story of Thor* 100 % intacto):**
  1. **Oclusión limpia tras los muros superior e inferior en Maestro Marioneta (`0x42`/`0x75`) en `8:7` y `1:1` (`vdp.cpp`) — VERIFICADO OK:**
     - Por encima del muro superior (`ty < 0` en `1:1`), `SoleilOobMode::MarionetaArena` continúa con ladrillos (`0x0DE`) con prioridad alta (`0x8000`) en lugar de suelo.
     - En `renderScanline()` (`outH > 224`), los muros superior (`soleilWorldY < 16`) e inferior (`soleilWorldY >= 256`, respetando el hueco de la puerta `tx = 22..23`) reciben prioridad alta (`0x8000`), de modo que el Maestro Marioneta y la marioneta quedan ocultos de forma natural tras los ladrillos sin sobrepasar el muro ni tapar el HUD. `4:3` y `16:9` no se modifican.
  2. **APK etiquetada con Fase 5N (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase5n-debug.apk` (`versionCode = 45`, `versionName = "0.7.18-fase5n"`).
- **Fase 7A (commit `aca0ba2`, probada en Android — primera base jugable OK, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Análisis interno completo de `rom_local/Light Crusader (Europe) (En,Fr,De,Es).md` (2 MB, `GM MK-01187-00`, Treasure 1995):**
     - Tabla oficial de **8 plantas y 360 salas** en `0x007152` (`P0` Ciudad: 24, `P1..P6` B1..B6: 48/50/63/53/63/54, `P7` Final: 5, `0` entradas vacías).
     - Estado principal en `$FFEA04` (`0x001C`/`0x0020` = partida activa), planta/sala actual en `$FFF016` (`planta<<8 | sala`), recarga limpia oficial de sala (`0x003598`) mediante `$FFF016`, `$FFEFE0=0` y `$FFEA06=0x002A`.
     - Motor isométrico completo en WRAM (`2048×1024 px` por plano): cuadrícula de macrobloques `16×16` (`128×64 px` por chunk) en **`$FFFF0E00`** (Plane B) y **`$FFFF0F00`** (Plane A), tabla de 256 chunks en **`$FFFF1000`** (`128 B/chunk`) y pares de tiles VDP en **`$FFFF5000`**, con origen de cámara `($FFC8BC + 0x0480, $FFC8BE + 0x01E0)` (`$FFEA3A/$FFEA3E` y `$FFEA22/$FFEA26`).
     - Recorte de sprites en `0x0017D0..0x0017E4` ya con margen nativo amplio (`-128..+448 px` en X, `-128..+352 px` en Y), cero popping en `16:9`/`8:7`/`1:1`.
     - Variables de Sir David: lista enlazada de entidades en `$FFD000` (tipo `0`, HP actual en `+$38`), Max HP en `$FFEB00 × 10`, Oro en `$FFF028`, 4 elementos mágicos en `$FFF130..$FFF133` y equipamiento completo en `$FFF134..$FFF137` (`0xFF`, `0x1F`, `0x1F`, `0x07`).
  2. **Modo Depuración completo para *Light Crusader* (`rom.h/cpp`, `memory_bus.h/cpp`, `engine.cpp`, `MainActivity.kt`):**
     - Planta y sala en vivo en cabecera (`Light 7A · P0-00`), **Modo Dios** (HP y magias infinitas), **Desbloquear todo** (990 HP, 9999 oro, 4 magias ×99 y todo el equipamiento), salto rápido con **`L2`/`R2`**, selector de las **360 salas** y accesos directos en **Debug → Saltar a zona destacada de Light Crusader** (incluyendo ciudad, castillo, inicio de cada planta `B1..B6`, final `P7` y salas especiales Plane A).
  3. **Primera versión jugable en pantalla extendida (`16:9`, `8:7` y `1:1`) 100 % aislada (`vdp.h/cpp`, `rom.cpp`):**
     - Perfil `LightCrusaderMapContext` completamente aislado de *Soleil* y *The Story of Thor*: renderizado directo desde `$FFFF0E00`/`$FFFF0F00` + `$FFFF1000` + `$FFFF5000` con verificación en vivo de 16 puntos contra VRAM (manteniendo título, idiomas, guardado, inventario y créditos centrados y limpios).
     - HUD superior (`Window R18=4`, `32 px`): extendido limpiamente en los laterales en `16:9` y anclado arriba del todo (`dstY = 0..31`) en `8:7` y `1:1` revelando más mazmorra isométrica debajo.
     - Omisión segura del bucle de checksum en arranque (`0x00038C..0x0003AE`).
  4. **APK etiquetada con Fase 7A (`build.gradle.kts`, `android-apk.yml`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Artefacto `sol-luz-leyenda-fase7a-debug.apk` (`versionCode = 46`, `versionName = "0.8.0-fase7a"`).
- **Fase 7B (en curso — pulido visual integral de *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **HUD `16:9` limpio y centrado (`vdp.cpp`):**
     - Eliminado el estiramiento horizontal de bordes (`std::clamp(mdX, 0, 319)`) que generaba franjas doradas estiradas a la izquierda y un hueco azul vacío a la derecha; el HUD `320×32` ahora flota centrado y nítido mientras el escenario isométrico y sprites se muestran de forma natural en las esquinas superiores izquierda y derecha.
  2. **Fin de sprites duplicados/fuera de escena en `16:9` (`rom.cpp`):**
     - Helper seguro en cola de ROM (`0x1FFD00`) conectado a los 4 puntos `andi.w #$01FF,d0` (`0x001844`, `0x0018D4`, `0x00193A`, `0x001A2A`): cualquier sprite fuera de `[1..511]` se aparca en `rawX = 1` (`sprX = -127`, oculto) en lugar de envolver 512 px hacia el margen contrario de `16:9` (fin de jardineras/vacas fantasma).
  3. **Fin de sprites cortados arriba y restos abajo en `1:1` y `8:7` (`vdp.cpp`):**
     - Ignorada la máscara fija de hardware Sprite 0+1 (`rawX = 0`, `Y = 0`, `32 px`) cuando el HUD se reubica arriba en modos extendidos, recortando sprites únicamente sobre el rectángulo real del HUD (`lcTopHudLine && mdX in [0..319]`): columnas, guardias y NPCs completos en `1:1` y `8:7`.
     - Añadido bloqueo de envoltorio VRAM fuera de `[0..319]×[0..223]` cuando `planeAActive` o `planeBActive` no están activos, eliminando restos de texto/tiles abajo en `1:1`.
  4. **Transiciones de sala sin parpadeo a `4:3` (`vdp.h`, `vdp.cpp`):**
     - Instantánea consistente de WRAM (`lcSavedWram_`) tomada en línea 0, verificación ampliada a 20 puntos (`5×4`) y re-verificación automática contra `lcSavedWram_` cuando el 68000 empieza a sobrescribir `$FFFF0E00+` durante el fundido de cambio de sala; display apagado (`R1 bit 6 = 0`) en partida pintado en negro puro.
  5. **Barrido horizontal isométrico suavizado (`rom.cpp`):**
     - Helpers de proyección isométrica en punto fijo de 32 bits (`0x1FFD20` para sprites en `0x0017B2` y `0x1FFD50` para cámara en `0x005A14`) que restan `isoX - isoY` y promedian `(isoX + isoY)/2` en 16.16 antes de truncar a píxeles, eliminando el batido alterno `2-4-2-4 px` (vibración a 30 Hz) al caminar en horizontal sin alterar velocidad ni físicas.
  6. **Accesos directos Debug y APK Fase 7B (`MainActivity.kt`, `NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Añadidos al principio de **Debug → Saltar a zona destacada de Light Crusader** los accesos directos `[7B]` (`P0-09`, `P0-0A`, `P0-01`, `P0-00`).
     - Título `Light 7B` y artefacto `sol-luz-leyenda-fase7b-debug.apk` (`versionCode = 47`, `versionName = "0.8.1-fase7b"`). Verificados OK en Android: barrido horizontal muy suave, HUD centrado `16:9`, sin objetos extraños fuera de escena en `16:9`.
- **Fase 7C (en curso — fin de artefactos `1:1`/`8:7`, transiciones `16:9`, warps Debug en suelo y menús/HUD en castellano en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Fin definitivo de artefactos inferiores en `1:1` y `8:7` (`vdp.cpp`):**
     - `sampleLightCrusaderTile()` devuelve `0` fuera del lienzo real `[0..2047]×[0..1023]`, evitando que al llegar a `worldY >= 1024` en la parte baja de `1:1`/`8:7` (`P0-09`, `P0-0A`) `(worldY >> 6) & 15` envuelva hacia `gy = 0` dibujando el borde superior del mapa abajo a la izquierda.
     - Además, en el bucle de sprites se omiten sprites con `(word0 & 0xFE00) != 0` en modos extendidos de *Light Crusader* para impedir envoltorios verticales de 9 bits en `1:1` y `8:7`.
  2. **Fin del corte momentáneo a `4:3` en `16:9` al entrar en salas (`vdp.cpp`):**
     - Ampliado `tryActivateLightCrusaderPlane()` con un fallback rápido de los 16 cuadrantes `512×256` dentro de `2048×1024` cuando el scroll cambia de cuadrante 1 frame antes que `$FFEA3A`/`$FFC8BC`, ajustado el umbral de verificación para salas pequeñas/oscuras (`matches >= 12` con `nonZero >= 2`) y mantenida la continuidad de `lcCtx_.active` durante el cambio de sala (`$FFEA06 >= 0x2A`).
  3. **Saltos Debug sobre suelo válido en las 360 salas (`rom.h`, `rom.cpp`, `memory_bus.cpp`):**
     - `scanLightCrusaderData()` lee la primera puerta oficial (`0xCxxx`) de cada sala en la tabla `0x007152` (358/360 salas, fallback `0x0080, 0x0080`) y `warpLightCrusaderRoom()` escribe `(spawnX, spawnY)` en `$FFEB30/$FFEB32` antes de disparar `$FFEA06 = 0x002A`, evitando que Sir David aparezca flotando en el vacío.
  4. **Traducción al castellano de menús y HUD de *Light Crusader* (`rom.cpp`, `vdp.cpp`):**
     - Traducidos en memoria todos los menús del juego (Inicio, Cargar/Copiar/Borrar partida, Menú principal, Inventario, Equipo, Magia, Mapa, Modo, Guardar, Idioma, Vida/Oro/Tiempo/Piso), alojando las 5 etiquetas más largas (`INICIO`, `INVENTARIO`, `GUARDAR`, `EQUIPO`, `MAPA`) en el hueco libre verificado `0x027D50..0x027DC0`.
     - Franja roja del HUD traducida en vivo en `Vdp::renderScanline()` (`VIDA JUGADOR`, `MAGIA`, `VIDA ENEMIGO`) cuando el idioma está en Español (`$FFFFF1 == 3`), usando los índices vivos de CRAM (compatible con fundidos y con `4:3`, `16:9`, `8:7` y `1:1`).
  5. **Corrección del bypass de checksum en arranque (`rom.cpp`, hotfix commit `0e89a75`):**
     - Corregida la dirección exacta del bucle de checksum (`0x00038E..0x0003AE`, antes apuntaba 2 bytes antes a `0x00038C`) y recalculado el checksum de cabecera (`0x00018E`) en memoria tras aplicar las traducciones de menús, eliminando el pantallazo rojo en el arranque.
  6. **Accesos directos Debug y APK Fase 7C (`MainActivity.kt`, `NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Accesos directos `[7C]` al principio de **Debug → Saltar a zona destacada de Light Crusader** (`P0-09`, `P0-0A`, `P0-01`, `P0-00`, `P1-00`).
     - Título `Light 7C` y artefacto `sol-luz-leyenda-fase7c-debug.apk` (`versionCode = 48`, `versionName = "0.8.2-fase7c"`, commit `0e89a75`).
- **Fase 7D (en curso — corrección de HUD legible, traducción de magias y categorías de equipo, edificios/texturas completos y transiciones sin parpadeo a `4:3` en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **HUD en castellano 100 % legible (`vdp.cpp`):**
     - Limpia las 7 líneas completas de la franja roja (`hudWinY = 25..31`, eliminando el resto superior del texto inglés en `y = 25` y el recorte inferior en `y = 31`) y dibuja una fuente `5×5` centrada en `y = 26..30` con el color más luminoso vivo de la paleta del HUD (`VIDA JUGADOR`, `MAGIA`, `VIDA ENEMIGO`), acompañando los fundidos en `4:3`, `16:9`, `8:7` y `1:1`.
  2. **Traducción completa de submenús de Magia, Equipo e Inventario (`rom.cpp`):**
     - Traducidos en memoria los **16 conjuros de magia** (`0x163E7E..0x163F2E`: `SIN MAGIA`, `VIENTO`, `FUEGO`, `TERREMOTO`, `CURAR`, `TORBELLINO`, `METEORO`, `GUARDIAN`, `HIELO`, `TRUENO`, `SANAR`, `AGUJAS`, `ESCUDO`, `EXORCISMO`, `CONFUSION`, `JUICIO`).
     - Traducidas las **16 categorías de equipo e inventario** (`0x1B21D0..0x1B21EE` → `0x1B2258..0x1B22C9`: `ELEM.`, `ARMA`, `ARMADURA`, `GUANTE`, `AMULETO`, `BOTA`, `COMIDA`, `BEBIDA`, `MEDICINA`, `LLAVE`, `ESPECIAL`, `NOTAS`, `ARMAS`, `ESCUDO`, `AMULETOS`, `GUANTES`), además de `PULSA START` (`0x0238AA`) y `CIUDAD` (`0x02784C`).
  3. **Fin de edificios y texturas desaparecidos en `16:9`, `8:7` y `1:1` (`vdp.h`, `vdp.cpp`):**
     - En Fase 7C, exigir `nonZero >= 1` en los 20 puntos centrales desactivaba `lcCtx_.planeAActive` cada vez que los edificios de Plane A solo asomaban por los bordes (`mdX < 0`, `mdX >= 320`, `mdY < 0`, `mdY >= 224`), recortando casas y torres exactamente al marco `4:3`.
     - Ahora, una vez verificado Plane B, Plane A acepta candidatos directos con `matches >= 18` aunque `nonZero == 0` y toma la cámara verificada de Plane B como referencia, manteniendo la exigencia `nonZero >= 1` solo en el fallback de 16 cuadrantes.
  4. **Fin de parpadeos/cortes a `4:3` al cambiar de sala (incl. salida de la sala de guardado del castillo) (`vdp.h`, `vdp.cpp`):**
     - `lcSavedWram_` solo se sobrescribe cuando Plane B se verifica en vivo (evitando corromper la instantánea durante el cambio de sala).
     - Durante los 1–6 frames de transición/limpieza de VRAM con HUD activo (`hasGameplayTopHud`), se conservan activos `planeBActive`/`planeAActive` desde la instantánea previa (`holdFrames < 6`) o se activan de inmediato en el primer frame de entrada con coincidencia parcial (`>= 8/20`).
  5. **Accesos directos Debug y APK Fase 7D (`MainActivity.kt`, `NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Accesos directos `[7D]` al principio de **Debug → Saltar a zona destacada de Light Crusader** (`P0-09`, `P0-02` guardado castillo, `P0-01`, `P0-0A`, `P0-00`, `P1-00`).
     - Título `Light 7D` y artefacto `sol-luz-leyenda-fase7d-debug.apk` (`versionCode = 49`, `versionName = "0.8.3-fase7d"`, commit `44b09b2`). Verificados OK en Android: edificios completos y textos/HUD en castellano muy legibles.
- **Fase 7E (en curso — fin del artefacto inferior en `1:1`, transiciones limpias sin suciedad en `16:9`/`8:7`/`1:1` y retirada de accesos rápidos de *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Eliminación definitiva del artefacto verde inferior izquierdo en `1:1` (`vdp.h`, `vdp.cpp`):**
     - En salas grandes como `P0-09`, las copas de árboles/arbustos que sobresalen por encima de `worldY = 0` envuelven módulo `1024` hacia el fondo de `gy = 15` (`worldY = 1008..1023`), quedando separadas de la sala por filas vacías y asomando en `mdY = 258..266` (solo visible en `1:1`).
     - `computeBottomWrapCutoff()` calcula automáticamente por columna de chunk (`maxWorldYByCol[16]`) la fila vacía que separa la sala real del envoltorio en `gy = 15`, recortando limpiamente esos restos en `mdY >= 224` sin tocar el mapa real.
  2. **Transiciones de sala 100 % limpias sin suciedad en `16:9`, `8:7` y `1:1` (`vdp.h`, `vdp.cpp`):**
     - Desactivados `holdFrames < 6` y `partialMatches >= 8` (que arrastraban índices de la sala saliente en `lcSavedWram_` o coincidencias `0 == 0` sobre VRAM ya reescrita con los gráficos de la nueva sala).
     - Invalidación inmediata de `lcSavedWram_` en estados de carga de sala (`$FFEA06 = 0x00, 0x02, 0x06, 0x20, 0x28, 0x2E`), al cambiar de sala en `0x04`/`0x2C` y al apagar display (`R1 bit 6 = 0`), manteniendo el HUD anclado arriba y pintando negro puro (sin tiles ni sprites residuales) fuera de `4:3` y en `mdY < 32` (`8:7`/`1:1`) durante los frames de transición (`P0-09 -> P0-0A`, `P0-0D -> P0-0C`, etc.).
  3. **Retirada temporal de accesos rápidos de *Light Crusader* (`MainActivity.kt`):**
     - Eliminada la opción `Saltar a zona destacada de Light Crusader...` y `LIGHT_CRUSADER_CURATED_ROOMS` del menú Debug (conservando `Turbo 68K`, `Modo Dios`, `Desbloquear todo`, `Velocidad rápida`, `-1/+1` y selector de salas, y sin tocar *Soleil* ni *The Story of Thor*).
  4. **APK Fase 7E (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7E` y artefacto `sol-luz-leyenda-fase7e-debug.apk` (`versionCode = 50`, `versionName = "0.8.4-fase7e"`, commit `6f6cf59`). Detectadas dos regresiones en Android: invalidar `lcSavedWram_` en `$FFEA06 = 0x2C` cortaba el fundido de salida a `4:3` (porque `0x006FEE` descomprime la sala nueva en WRAM al inicio de `0x2A` antes del fundido), y comprobar `w0 != 0` en lugar de tiles visualmente negros impedía recortar el resto verde en `1:1`.
- **Fase 7F (en curso — corrección exacta de transiciones y artefacto `1:1` en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Fundido de salida a pantalla completa restaurado + fin de suciedad en carga (`vdp.h`, `vdp.cpp`):**
     - Restaurado el uso de `lcSavedWram_` durante todo el fundido de salida (`$FFEA06 = 0x2C`, sin exigir `lcSavedRoomId == roomId` porque `0x003594` cambia `$FFF016` en `0x2A`), manteniendo la invalidación y negro limpio exclusivamente en los estados de carga `0x00/0x02/0x06/0x20/0x28/0x2E` y display apagado (`R1 bit 6 = 0`), sin `holdFrames` ni `partialMatches`.
  2. **Recorte exacto por columna de 16 px con detección visual de negro en `gy = 15` (`vdp.h`, `vdp.cpp`):**
     - `maxWorldYByPair[128]` evalúa cada columna de 16 px en `gy = 15` comprobando `isVramTileBlank` + píxeles negros en CRAM (cuando la paleta está encendida), eliminando el resto verde inferior izquierdo en `1:1` (`P0-09`) aunque los tiles vacíos usen índices distintos de `0x0000`.
  3. **APK Fase 7F (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7F` y artefacto `sol-luz-leyenda-fase7f-debug.apk` (`versionCode = 51`, `versionName = "0.8.5-fase7f"`, commit `be80046`). Descartada tras confirmar en Android que persistía el recorte a `4:3` en transiciones y el resto verde en `1:1`.
- **Fase 7G (en curso — restauración de base sólida Fase 7D + sonda diagnóstica temporal de solo lectura en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Restauración limpia de `vdp.h`/`vdp.cpp` a Fase 7D (`44b09b2`):**
     - Deshechos los experimentos de 7E/7F para recuperar de inmediato el comportamiento verificado de 7D (sin recortes a `4:3` en transiciones, edificios completos, HUD y textos en castellano, manteniendo retirados los accesos rápidos de *Light Crusader*).
  2. **Sonda diagnóstica temporal de solo lectura (`vdp.h`, `vdp.cpp`, `engine.cpp`):**
     - Añade a la línea de estado del menú (`Select`, solo en *Light Crusader*) `LC:...` (capa exacta `A`/`B`/`S`, coordenadas y tile/sprite del primer píxel no negro en `mdX=0..48, mdY=248..270`) y `TR:...` (traza de los últimos 8 estados `$FFEA06`, fuente `1/2/H/P/0`, planos y máscara de paletas encendidas durante transiciones). Se retirará en 7H tras aplicar el arreglo definitivo.
  3. **APK Fase 7G (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7G` y artefacto `sol-luz-leyenda-fase7g-debug.apk` (`versionCode = 52`, `versionName = "0.8.6-fase7g"`, commit `18607f0`). Sonda verificada en Android: identificó exactamente el resto verde de `P0-0C` en `1:1` (`LC:A(41,248) w=(692,909) e=2001`, `gy = 14`, aislado en el vacío negro) y la costura en `mdX = 8` / `mdY < 32` durante transiciones en `P0-0D`.
- **Fase 7H (en curso — fin definitivo de costuras en transiciones y de restos aislados en `1:1`/`8:7` en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Fin definitivo de costuras/mezcla de salas en transiciones (`16:9`, `8:7` y `1:1`) (`vdp.h`, `vdp.cpp`):**
     - Durante el fundido de salida (`$FFEA06 = 0x02, 0x04, 0x2A, 0x2C`), *Light Crusader* ya descomprimió la sala entrante en `workRam_` (`0x006FEE`) mientras VRAM sigue mostrando la sala saliente. Ahora `prepareLightCrusaderFrameContext()` omite la comprobación de `workRam_` viva durante `0x02/0x04/0x2A/0x2C` y usa exclusivamente `lcSavedWram_`, impidiendo que una falsa coincidencia sobre zonas negras sobrescriba `lcSavedWram_` con la sala nueva (causa exacta de la costura en `mdX = 8` en `16:9` y `mdX < 8 / mdY < 32` en `1:1` en `P0-0D`).
     - En estados de carga de VRAM con pantalla negra (`$FFEA06 = 0x00, 0x06, 0x20, 0x28, 0x2E` o display apagado `R1 bit 6 = 0`), se invalida `lcHasSavedWram_` y se retiran `holdFrames` y `partialMatches` para impedir que la sala anterior se filtre en `0x08`. Además, el fallback de 16 cuadrantes exige `>= 16/20` coincidencias y `>= 3` tiles no vacíos.
  2. **Eliminación definitiva de restos aislados en el borde inferior de `1:1` y `8:7` (`vdp.h`, `vdp.cpp`):**
     - `computeLightCrusaderBottomMask()` ejecuta un BFS 8-conectado de `40×12` tiles (`mdY = 192..287`, sembrado desde `mdY = 192..223`) una sola vez por fotograma al entrar en `mdY >= 224`, recortando automáticamente cualquier tile aislado en el vacío negro inferior (como `LC:A(41,248) w=(692,909)` en `P0-0C` o copas envueltas en `P0-09`) sin tocar ninguna sala conectada (ni `4:3` ni `16:9`).
  3. **Retirada de la sonda diagnóstica temporal (`vdp.h`, `vdp.cpp`, `engine.cpp`):**
     - Retirado `lcDiag_` y `LC:... | TR:...` dejando la cabecera limpia.
  4. **APK Fase 7H (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7H` y artefacto `sol-luz-leyenda-fase7h-debug.apk` (`versionCode = 53`, `versionName = "0.8.7-fase7h"`, commit `21a4f37`). Verificados OK en Android: transiciones 100 % limpias y eliminación total del resto verde inferior en `1:1`.
- **Fase 7I (en curso — jardineras de `P0-05` desde el primer frame, corrección de Modo Dios y sprites durante Terremoto en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Objetos de Plane A en los bordes visibles desde el primer fotograma (`P0-05` en `16:9`) (`vdp.cpp`):**
     - En `tryActivateLightCrusaderPlane()`, cuando `hasRefCam == true` (Plane B ya verificado), ahora se evalúa `considerAligned(refCamX, refCamY, allowZeroNonZero)` **en primer lugar** (antes que `prevActive` y `wramCamXA/Y`). Así, cuando los 20 puntos centrales de Plane A están vacíos (`0 == 0`, como las 4 jardineras de `P0-05` situadas en `mdX >= 310`), Plane A siempre hereda el cuadrante exacto de Plane B en lugar de empatar a `20/20` en un cuadrante vacío antiguo.
  2. **Corrección del Modo Dios en *Light Crusader* (`memory_bus.cpp`):**
     - La rutina oficial `0x0043B8` identifica a Sir David comprobando 1 byte (`cmp.b (a0),d3`), no 2 bytes (`read16 == 0x0000`). Corregido a `rom_->read8(descPtr) == 0x00U`, ampliado el recorrido de entidades (`iter < 128 && entAddr <= 0xE700U`) y sincronizada también la copia de vida `$FFF010`.
  3. **Sprites durante la magia Terremoto (`vdp.cpp`):**
     - Sustituida la exclusión `lcWrappedY = ((word0 & 0xFE00U) != 0U)` por lectura con signo de 16 bits (`static_cast<int>(static_cast<int16_t>(word0)) - 128`) en `useLcExt && !interlace2`, evitando tanto envoltorios verticales como ocultaciones puntuales si el temblor de cámara activa bits altos en `word0`.
  4. **APK Fase 7I (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7I` y artefacto `sol-luz-leyenda-fase7i-debug.apk` (`versionCode = 54`, `versionName = "0.8.8-fase7i"`, commit `bbdd967`). Verificado OK en Android: jardineras de `P0-05` completas desde el primer fotograma.
- **Fase 7J (en curso — pulido definitivo de Modo Dios en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Modo Dios fiable e inmediato en *Light Crusader* (`memory_bus.cpp`, `engine.cpp`, `MainActivity.kt`):**
     - Corregido el avance de bloques libres en la lista de entidades `$FFD000` (`((hdr & 0x8000U) != 0U) ? (hdr & 0x1FFFU) : hdr`, igual que `0x0043B2` en la ROM) para que nunca pierda a Sir David cuando hay bloques libres `>= 0x2000`.
     - `applyLightCrusaderGodModeFrame()` se ejecuta al activar Modo Dios, al inicio del fotograma y justo antes de VBlank (`line == 223`) para restaurar vida y magia antes del refresco del HUD.
     - Añadido indicador visual `· DIOS` en la cabecera de *Light Crusader* (`Light 7J · P2-15 · DIOS`) mientras Modo Dios está activo (controlado por `DEBUG_TOOLS_ENABLED`).
  2. **Análisis de sprites en *Terremoto* (`P2-15`):**
     - Verificado en la ROM (`0x0013F8..0x001880`): *Light Crusader* gestiona el puntero SAT `$FFC6E4` en 16 bits (`movea.w`) pegado a variables activas de WRAM (`$FFC400+`), por lo que se mantiene el tope seguro original de 80 sprites sin arriesgar corrupción de memoria.
  3. **APK Fase 7J (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7J` y artefacto `sol-luz-leyenda-fase7j-debug.apk` (`versionCode = 55`, `versionName = "0.8.9-fase7j"`, commit `8d62e5c`).
- **Fase 7K (commit `703e1db`, verificada en Android):**
  - Modo Dios reparado mediante registro virtual `$A130EC` + trampolín 68000 (`0x0122C2 -> 0x1FFD00`) y curación directa vía `$FFAA0A`/`$FFE88C`/`$FFE88A`. Verificado OK en Android (invulnerabilidad y vida/magia infinitas operativas).
- **Fase 7L (commit `f439188`, VERIFICADA AL 100 % EN ANDROID — arreglos de inventario + Doble Salto + accesos directos 6 botones en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Categorías de objetos completas en el inventario (`rom.cpp`):**
     - Actualizadas las **5 tablas de offsets relativos** (`0x1B1E3E`, `0x1B21D0`, `0x1B2620`, `0x1B29B0` [ES] y `0x1B2D36`) que apuntan al bloque compartido `0x1B2258..0x1B22C9`, corrigiendo definitivamente las palabras cortadas (`E`, `IDA`, `AL`, `EBIDA`) por `LLAVE`, `COMIDA`, `ESPECIAL`, `BEBIDA`, `NOTAS`, etc. **Verificado OK en Android.**
  2. **Corrección de dobles pulsaciones en el inventario (`rom.cpp`):**
     - Trampolín `0x001DFC -> 0x1FFD80` en la rutina original de auto-repetición de menús: limpia `($EBA1).w` al soltar la cruceta para que el temporizador (`$EBA0`) no se acumule entre toques cortos consecutivos en la misma dirección. **Verificado OK en Android.**
  3. **Mecánica de Doble Salto en Debug / futuro Cheat (`rom.cpp`, `memory_bus.h/cpp`, `engine.h/cpp`, `jni_bridge.cpp`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Trampolín `0x00DB92 -> 0x1FFDA0` controlado por `$A130EE` (activación) y `$A130EA` (usado en el salto actual, restablecido automáticamente al tocar suelo o cambiar de sala). Activación desde el menú Debug con indicador `· 2xSALTO` en la barra superior (se mantendrá como **Cheat** opcional en Fase 8). **Verificado OK en Android.**
  4. **Mando de 6 botones con accesos directos `X` (Mapa), `Y` (Inventario) y `Z` (Magia) (`rom.cpp`, `memory_bus.h/cpp`, `MainActivity.kt`):**
     - Habilitado soporte de 6 botones en *Light Crusader* (`h.hasSixButton = true` en `rom.cpp`, manteniendo el sondeo interno del juego en 3 botones para evitar conflictos) y lectura edge-triggered en `$A130E8` / `$A130E6` mediante trampolines `0x00378A -> 0x1FFDE0`, `0x003AB4 -> 0x1FFE20` y `0x003B0A -> 0x1FFE50` (abrir y cerrar directamente Mapa `0x027172`, Inventario `0x026812` y Magia `0x026D12`). Etiquetas actualizadas en el menú `Botones`. **Verificado OK en Android.**
  5. **APK Fase 7L (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7L` y artefacto `sol-luz-leyenda-fase7l-debug.apk` (`versionCode = 57`, `versionName = "0.8.11-fase7l"`, commit `f439188`). **Verificada al 100 % en Android.**
- **Fase 7M (en curso — pulido borde inferior `1:1`/`8:7`, marcas `S`/`H` en el mapa y Cheats Sin viento / Sin hielo en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Fin de dientes y parpadeo en bordes inferiores en `1:1` y `8:7` (`vdp.cpp`):**
     - `computeLightCrusaderBottomMask()` muestrea ahora las 4 esquinas de cada celda `8×8` (`my0 = 192 + ry*8`, `my1 = my0 + 7`, además de `mx0`/`mx1`) en lugar de solo el punto medio vertical `my + 4`, impidiendo que el desplazamiento de cámara recorte dientes de 1–4 px en los bordes diagonales inferiores (`P3-0B`, `P3-21`, etc.) y conservando el bloqueo de restos aislados en el vacío.
  2. **Marcas de salas de guardado (`S`) y fuentes curativas (`H`) en el mapa (`rom.h/cpp`, `memory_bus.h/cpp`, `vdp.h/cpp`, `engine.cpp`):**
     - `scanLightCrusaderData()` detecta automáticamente en las 360 salas todos los puntos de guardado (`0xC001`, 10 salas en `P0..P6`) y fuentes curativas (`0x3003`, 15 salas en `P1..P6`), calculando su centro exacto en la cuadrícula `16×16` del mapa (`0x0002803E`).
     - Hook ligero `0x027318 -> 0x1FFE80` (`$A130E0`) para detectar con precisión cuándo está abierta la pantalla de Mapa; `Vdp::renderScanline()` dibuja una **`S`** dorada y una **`H`** verde menta (`5×5` con contorno oscuro y fundido acoplado a CRAM) únicamente en las salas ya descubiertas (`$FFF180 + floor*8 + (room>>3)`).
  3. **Cheats Sin viento y Sin suelo de hielo resbaladizo en Debug / futuros Cheats Fase 8 (`rom.cpp`, `memory_bus.h/cpp`, `engine.h/cpp`, `jni_bridge.cpp`, `NativeEngine.kt`, `MainActivity.kt`):**
     - **Sin viento (`$A130E2`):** hooks `0x00AE88 -> 0x1FFED0`, `0x00AE70 -> 0x1FFEF0` (`B02E`: viento constante en `P1-27`, `P2-2B/2C/2E`, `P3-35/36`) y `0x00AFEC -> 0x1FFF10` (`B075`: viento a ráfagas en `P4-08`), anulando empuje y partículas de viento en tiempo real.
     - **Sin suelo de hielo (`$A130E4`):** hooks `0x00DE70 -> 0x1FFE90` y `0x00E5BA -> 0x1FFEB0`, enmascarando el bit 1 de `$FFEB38` (flag de inercia/deslizamiento sobre hielo) en tiempo real sin necesidad de salir de la sala.
     - Añadidos indicadores `-VIENTO` / `-HIELO` en cabecera y accesos directos de prueba en **Debug → ★ Saltar a zona destacada (pruebas 7M)** (`P3-0B`, `P3-21`, `P1-29`, `P1-2A`, `P1-27`, `P4-08`, `P4-1C`).
  4. **APK Fase 7M (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7M` y artefacto `sol-luz-leyenda-fase7m-debug.apk` (`versionCode = 58`, `versionName = "0.8.12-fase7m"`, commits `55bd3c2`/`45cd52f`). Verificado OK en Android: fin de dientes en `1:1`/`8:7` y Sin viento en `P4-08`. Detectados desfases de 2 bytes en los hooks de mapa (`0x027318 -> 0x02731A`) e hielo (`0x00DE70 -> 0x00DE6E`) y solapamiento de `B02E` con corrientes de agua (`P1-27`).
- **Fase 7N (en curso — corrección exacta de marcas `S`/`H` en mapa, Cheat Sin hielo y natación en agua intacta en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Activación real de marcas `S` y `H` en el mapa (`rom.cpp`):**
     - Corregida la dirección exacta del hook `jsr $000221C6` en `0x02731A` (antes `0x027318`), activando `$A130E0` cada fotograma mientras el Mapa está abierto.
  2. **Activación real del Cheat Sin suelo de hielo (`rom.cpp`):**
     - Corregida la dirección exacta del hook `move.b ($EB38).w, d7; bsr.w $00E05A` en `0x00DE6E` (antes `0x00DE70`), enmascarando el bit 1 de `$FFEB38` junto a `0x00E5BA`.
  3. **Natación en salas de agua 100 % intacta (`rom.cpp`):**
     - Retirado el hook sobre `B02E` (`0x00AE70`/`0x00AE88`, corrientes de agua en `P1-27`, `P2-2B/2C/2E`, `P3-35/36`) para que Sir David nunca camine sobre el agua; **Sin viento** actúa exclusivamente sobre `B075` (`0x00AFEC`).
  4. **APK Fase 7N (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7N` y artefacto `sol-luz-leyenda-fase7n-debug.apk` (`versionCode = 59`, `versionName = "0.8.13-fase7n"`, commit `4da89c7`). **Verificados OK en Android:** marcas `S`/`H` en mapa, Cheat Sin suelo de hielo y Sin viento en `P4-08`.
- **Fase 7O (commit `98f70ea`, VERIFICADA AL 100 % EN ANDROID — eliminar corriente de agua manteniendo la natación intacta en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Sin corriente en salas de agua conservando la natación (`rom.cpp`, `MainActivity.kt`):**
     - En `B02E` (`P1-27`, `P2-2B/2C/2E`, `P3-35/36`), el hook ahora intercepta exclusivamente `0x00AEA8` (`jsr $0001673A`, el empuje de corriente) y `0x00AE70` (partículas de corriente), retornando directo a `0x00AEAE` (`bset #5,$0007(a4)` + evento `$36`) para que Sir David nade con total libertad sin ser arrastrado y sin caminar sobre el agua. Opción renombrada a **Sin viento ni corrientes (Cheat)**. **Verificado OK en Android.**
  2. **APK Fase 7O (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7O` y artefacto `sol-luz-leyenda-fase7o-debug.apk` (`versionCode = 60`, `versionName = "0.8.14-fase7o"`, commit `98f70ea`). **Verificada al 100 % en Android.**
- **Fase 7P (en curso — sprites completos del Jefe Escorpión `P4-2C` en `16:9`/`8:7`/`1:1` y opción `FULLCHEAT` en Debug de *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Sprites completos en `P4-2C` (Jefe Escorpión) en todas las relaciones de aspecto (`vdp.cpp`):**
     - En `Vdp::renderScanline()`, en hardware real Mega Drive los bits 9..15 de `word0` se ignoran (`word0 & 0x01FFU`), mientras que `static_cast<int16_t>(word0) - 128` en `useLcExt` ocultaba sprites multiparte que dejan bits altos en `word0` (causando partes desaparecidas del escorpión en `16:9`, `8:7` y `1:1`, pero no en `4:3`). Ahora se usa siempre `(word0 & 0x01FFU) - 128` dentro de `mdY = 0..223` (100 % fiel a `4:3`) y solo se filtran envoltorios genuinos en las franjas verticales extendidas (`mdY >= 224` con `signedY in [-160..-1]` o `mdY < 0` con `signedY in [512..639]`).
  2. **Acceso rápido `★ FULLCHEAT` en el menú Debug de *Light Crusader* (`MainActivity.kt`):**
     - Activa de un solo toque **Modo Dios**, **Doble Salto**, **Sin viento ni corrientes**, **Sin suelo de hielo** y **Desbloquear todo** (y añade `P4-2C` al selector de zonas destacadas de prueba).
  3. **APK Fase 7P (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7P` y artefacto `sol-luz-leyenda-fase7p-debug.apk` (`versionCode = 61`, `versionName = "0.8.15-fase7p"`, commit `f3f78d2`). Verificado `FULLCHEAT` OK; confirmado que el torso del escorpión en `P4-2C` seguía cortándose fuera de `4:3` porque se dibuja sobre **Plane A** en VRAM (`0x0055DC`), no como sprites.
- **Fase 7Q (en curso — solución definitiva del Jefe Escorpión `P4-2C` y jefes sobre Plane A en `16:9`/`8:7`/`1:1` de *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Soporte completo de jefes dinámicos sobre Plane A en VRAM (`vdp.h`, `vdp.cpp`):**
     - En *Light Crusader*, Treasure dibuja el cuerpo gigante del Jefe Escorpión (`P4-2C`, rutina `0x0055DC`) sobre **Plane A** (`planeABase`, `512×256` px en VRAM) desplazando `$FFEA22`/`$FFEA26` de forma independiente a Plane B (`$FFEA3A`/`$FFEA3E`), mientras pinzas y cola son sprites.
     - Antes, al detectarse Plane A distinto del mapa estático `$FFFF0F00`, `vdp.cpp` omitía Plane A fuera de `4:3` (`!inActiveArea && !lcCtx_.planeAActive`) o lo sustituía por tiles vacíos de WRAM cuando coincidía por ceros, haciendo desaparecer el torso gigante al cruzar los bordes `4:3` en `16:9`, `8:7` y `1:1`.
     - Añadido `lcCtx_.planeABossVram` en `prepareLightCrusaderFrameContext()` cuando Plane A tiene scroll independiente de Plane B (`wramCamXA != wramCamXB || wramCamYA != wramCamYB`), renderizando directamente la tabla VRAM `512×256` de Plane A en toda la pantalla extendida sin recortes.
  2. **APK Fase 7Q (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7Q` y artefacto `sol-luz-leyenda-fase7q-debug.apk` (`versionCode = 62`, `versionName = "0.8.16-fase7q"`, commit `d0b4445`). Verificado el torso completo del Escorpión en `P4-2C`; detectado envoltorio de 512 px de Plane A VRAM en el borde opuesto de `16:9`.
- **Fase 7R (en curso — eliminación del envoltorio 512×256 de Plane A VRAM en jefes como el Escorpión `P4-2C` en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Recorte de copias fantasma por envoltorio de Plane A VRAM (`vdp.h`, `vdp.cpp`):**
     - En `prepareLightCrusaderFrameContext()`, cuando `lcCtx_.planeABossVram` está activo, se calcula el centro real sin envoltorio del jefe (`bossScreenCenterX`, `bossScreenCenterY`) a partir del mayor hueco vacío de la tabla `64×32` de `planeABase` y continuidad respecto al fotograma anterior.
     - En `Vdp::renderScanline()`, solo se dibuja Plane A dentro de la ventana centrada en el jefe (`|mdX - bossScreenCenterX| < 240` y `|mdY - bossScreenCenterY| < 120`), eliminando al 100 % las copias envueltas a ±512 px horizontal o ±256 px vertical en el vacío de `16:9`, `8:7` y `1:1`.
  2. **APK Fase 7R (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7R` y artefacto `sol-luz-leyenda-fase7r-debug.apk` (`versionCode = 63`, `versionName = "0.8.17-fase7r"`, commit `72453cb`). Descartada tras confirmar en Android que el rastreador modular `hScrollA` derivaba ±512 px al nacer el jefe fuera de pantalla (ocultando el cuerpo en `P4-2C`/`P5-2A` y cortando el tanque en `P5-38`).
- **Fase 7S (en curso — posición exacta de jefes en Plane A desde WRAM `$FFEA22`/`$FFEA26`/`$FFE874`/`$FFE876` y protección total de la zona `4:3` en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Centro exacto sin envoltorio desde WRAM y cero recortes dentro de `4:3` (`vdp.cpp`):**
     - La rutina oficial `0x0055DC` almacena directamente `$FFEA22 = -(bossScreenX + 128 + $FFE874)` y `$FFEA26 = -(bossScreenY + 128 + $FFE876)` en 16 bits con signo. `prepareLightCrusaderFrameContext()` calcula ahora `bossScreenCenterX`/`bossScreenCenterY` directamente de esos registros (sin heurísticas ni deriva ±512 px).
     - El recorte anti-envoltorio (`|mdX - bossScreenCenterX| >= 240` o `|mdY - bossScreenCenterY| >= 120`) solo se aplica **fuera de `4:3`** (`!inActiveArea`), garantizando que nunca oculte ningún píxel dentro de `0..319 × 0..223` (`P4-2C`, `P5-2A`, `P5-38`).
     - Si Plane A no coincide con `$FFFF0F00` estando Plane B activo (p. ej. jefes en VRAM sin `0x0055DC`), también activa `planeABossVram` para no cortar en `mdX = 0` (`P5-38`).
  2. **APK Fase 7S (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7S` y artefacto `sol-luz-leyenda-fase7s-debug.apk` (`versionCode = 64`, `versionName = "0.8.18-fase7s"`, commit `72f1e6e`). Eliminó copias fantasma pero recortaba los jefes fuera de `4:3` por desfase del rango vertical `±120`.
- **Fase 7T (en curso — jefes sobre Plane A completos en toda la sala extendida y cero copias en el vacío negro en *Light Crusader*, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Enmascarado directo sobre la sala (`prioBuf[dstX] == 0U`) fuera de `4:3` (`vdp.h`, `vdp.cpp`):**
     - Retirado el recorte por coordenadas `bossScreenCenterX/Y`: cuando `lcCtx_.planeABossVram` está activo (`P4-2C` Escorpión, `P5-2A` Masa, `P5-38` Tanque y cualquier otro jefe de Plane A), Plane A VRAM se dibuja completo en toda la sala extendida (`16:9`, `8:7` y `1:1`) siempre que haya suelo/pared de sala debajo (`prioBuf[dstX] != 0U`), y se oculta automáticamente en el vacío negro exterior (`prioBuf[dstX] == 0U`), eliminando cualquier copia envuelta a `±512 px` sin recortar nunca al jefe en `mdX = 0` o `mdX = 320`.
  2. **APK Fase 7T (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7T` y artefacto `sol-luz-leyenda-fase7t-debug.apk` (`versionCode = 65`, `versionName = "0.8.19-fase7t"`, commit `29c4901`). Eliminó copias en el vacío negro; detectado que al descomponerse la Masa (`P5-2A`) la forma grande aparecía aparcada en el borde derecho de `16:9` (`0x005608` aparca Plane A en `($E874 + $E0)` justo fuera de `4:3`).
- **Fase 7U (en curso — supresión de Plane A aparcado `0x005604` para Masa `P5-2A` + mini-sonda temporal solo en `P4-2C`/`P5-2A`/`P5-38`, *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Supresión de líneas/jefes aparcados en Plane A (`0x005604..0x00562C`) (`vdp.h`, `vdp.cpp`):**
     - La rutina oficial `0x005604` rellena todas las líneas sin jefe (y las 224 líneas completas cuando `$FFE882 == 0` o `bit 7($FFE878) == 0`, como al descomponerse la Masa en `P5-2A`) con `HScrollA = ($E874 + $E0) & $3FF`, aparcando Plane A justo fuera del borde derecho de `4:3` (visible en `16:9`).
     - Ahora `Vdp::renderScanline()` omite Plane A cuando `planeABossHidden` está activo o cuando `hScrollA == bossParkedH` (a más de 24 px del `bossRealH` real), y retira el fallback `planeABossVram = !planeAActive` para dejar 100 % intactas las salas normales.
  2. **Mini-sonda temporal de solo lectura (`vdp.h`, `vdp.cpp`, `engine.cpp`):**
     - Muestra en la línea de estado del menú (únicamente en `P4-2C`, `P5-2A` y `P5-38`) los valores en vivo de `pA/pB/V/H`, `R11`, `$EA22/$EA26`, `$EA3A/$EA3E`, `$E874/$E876`, `$E882/$E878`, `HScrollA` y `VSRAM` para cerrar cualquier fleco restante del Escorpión o el Tanque en un solo paso.
  3. **APK Fase 7U (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7U` y artefacto `sol-luz-leyenda-fase7u-debug.apk` (`versionCode = 66`, `versionName = "0.8.20-fase7u"`, commit `f5d63d9`). Verificada **Masa `P5-2A` OK**; la sonda reveló en un solo paso las dos causas exactas restantes: el **Tanque (`P5-38`)** usa el mapa completo WRAM `$FFFF0F00` (`0x0057AE`), y el **Escorpión (`P4-2C`)** usa H-Int (`$C7B0`/`$C7B2`, `EA22=FF00`, `H=100`) con tabla de recorte `4:3` en `0x005924`.
- **Fase 7V (en curso — solución definitiva de los 3 jefes Plane A: Escorpión `P4-2C`, Masa `P5-2A` y Tanque `P5-38`, y retirada de la sonda temporal; *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Jefe Escorpión (`P4-2C`) sin recortes `4:3` (`rom.cpp`, `vdp.h`, `vdp.cpp`):**
     - Ampliada la tabla de recorte en memoria `0x005924` (`0100 0200 0080 0180` → `0180 0300 0100 0280`) para que `0x005758` nunca aparque el cuerpo del escorpión en `H=0x0100` mientras sea visible en `16:9`, `8:7` o `1:1`.
     - En `Vdp::renderScanline()`, soporte explícito del modo H-Int (`planeABossHInt`, `bossParkedH = 0x0100`, `bossRealH = $FFC7B2`) para dibujar también la franja superior `mdY < 0` en `1:1`/`8:7` y suprimir líneas aparcadas en `0x0100`.
  2. **Tanque (`P5-38`) completo desde WRAM `$FFFF0F00` sin recuadros de hierba (`vdp.cpp`):**
     - `prepareLightCrusaderFrameContext()` evalúa ahora `tryActivateLightCrusaderPlane(0x0F00U, ...)` también cuando Plane A tiene scroll propio (`hasRefCam = !planeAIndependent`), activando el mapa completo `$FFFF0F00` para el tanque en `16:9`, `8:7` y `1:1`.
  3. **Retirada de la sonda temporal y APK Fase 7V (`vdp.h`, `vdp.cpp`, `engine.cpp`, `NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7V` y artefacto `sol-luz-leyenda-fase7v-debug.apk` (`versionCode = 67`, `versionName = "0.8.21-fase7v"`, commit `cd6a52d`). Verificado **Escorpión `P4-2C` sin cortes ni desapariciones** y **Masa `P5-2A` OK**; detectados dos últimos detalles: copias del escorpión envueltas en el vacío negro dentro de `mdX = 0..319` (`!inActiveArea` no filtraba `prioBuf == 0`) y recorte superior del tanque (`mdY < 32` a los lados del HUD) porque `$EA26 = 0x0570` (`1392 >= 1024`) requería envolver `& 1023` para activar el mapa WRAM `$FFFF0F00`.
- **Fase 7W (en curso — remate final de Escorpión `P4-2C` y Tanque `P5-38` + sonda de diagnóstico fija durante toda la Fase 7 en *Light Crusader*; *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Escorpión (`P4-2C`) sin copias en el vacío negro en toda la pantalla (`vdp.cpp`):**
     - La máscara `prioBuf[dstX] == 0U` para `planeABossVram` se aplica ahora en toda la pantalla (también dentro de `mdX = 0..319`), bloqueando cualquier copia envuelta a `±512 px` en el vacío negro exterior mientras mantiene el escorpión 100 % entero dentro de la sala.
  2. **Tanque (`P5-38`) completo incluso en `mdY = 0..31` a los lados del HUD (`vdp.cpp`):**
     - `prepareLightCrusaderFrameContext()` aplica `& 2047` / `& 1023` a `wramCamXA`/`wramCamYA` cuando Plane A tiene scroll propio (`0x0570 & 1023 = 0x0170`), activando el mapa completo WRAM `$FFFF0F00` (`planeAActive = true`) para el tanque en `16:9`, `8:7` y `1:1`.
  3. **Sonda de diagnóstico permanente durante toda la Fase 7 (`vdp.h`, `vdp.cpp`, `engine.cpp`):**
     - Mantiene visible la línea `B:...` en la cabecera de *Light Crusader* en todas las salas hasta el cierre de Fase 7 (se retirará junto con `DEBUG_TOOLS_ENABLED` en Fase 8).
  4. **APK Fase 7W (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7W` y artefacto `sol-luz-leyenda-fase7w-debug.apk` (`versionCode = 68`, `versionName = "0.8.22-fase7w"`, commit `6c1959e`). Verificados **Tanque `P5-38` OK**, **Masa `P5-2A` OK** y **Escorpión `P4-2C` sin copias en el vacío**; solo quedaba un pequeño recorte de 8 px arriba a la izquierda del HUD (`mdY = 0..7`) antes del primer H-Int del Escorpión.
- **Fase 7X (en curso — remate de los últimos 8 px superiores del Escorpión `P4-2C` en `mdY < 32` con sonda fija Fase 7; *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Franja superior `mdY < 32` en jefes H-Int (`vdp.cpp`):**
     - Ampliado `effHScrollA` de `mdY < 0` a `mdY < 32` cuando `hScrollA == bossParkedH` y `$FFC7B0 <= 4`, eliminando el recorte de 8 px arriba a la izquierda/derecha del HUD en `16:9` antes del primer H-Int (`0x0058CE`).
  2. **APK Fase 7X (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7X` y artefacto `sol-luz-leyenda-fase7x-debug.apk` (`versionCode = 69`, `versionName = "0.8.23-fase7x"`, commit `5e43309`). **Verificado OK en Android** (Escorpión `P4-2C`, Masa `P5-2A` y Tanque `P5-38` listos; sonda fija mantenida durante toda la Fase 7).
- **Fase 7Y (en curso — Dragón `P5-31`, `YES` → `SI` en diálogos de *Light Crusader*, viento `1:1`/`8:7` en *Soleil* y nuevo icono de la APK; *The Story of Thor* 100 % intacto):**
  1. **Jefe Dragón (`P5-31`) en *Light Crusader* sin alas fantasma ni desapariciones (`vdp.cpp`, `rom.cpp`):**
     - `prepareLightCrusaderFrameContext()` reconoce ahora también a `EA22 == 0xFEC0` como jefe H-Int (aparcado en `bossParkedH = 0x0140`), activando `planeABossHidden = true` cuando `$C7B0 == 0 && $C7B2 == bossParkedH` (rutina `0x005DA4` al quedar el dragón fuera de pantalla) para eliminar por completo el ala roja que asomaba sobre la pared derecha en `16:9`.
     - Ampliados en memoria los límites de recorte `4:3` del dragón en `0x005D3A` (`0100/0200` → `0180/0300`) y `0x005D50` (`0080/01E0` → `0100/0280`) para que cuerpo y alas no desaparezcan prematuramente en los bordes de `16:9`, `8:7` y `1:1`.
  2. **Traducción `YES` → `SI` en diálogos de *Light Crusader* (`rom.cpp`):**
     - Parcheado en memoria `0x1B2A53` (`"YES"` → `"SI"`, bloque español compartido con `NO`), traduciendo los botones de elección de todos los diálogos (`P0-16`, confirmaciones, tiendas, etc.).
  3. **Viento continuo en las franjas superior e inferior de *Soleil* (`0x1C` / `0x57`) en `1:1` y `8:7` (`vdp.cpp`):**
     - En `Vdp::renderScanline()`, cuando `widenWindOverlayMode != 0` y `R11 = 0x03` (scroll horizontal por línea), `hScrollY` envuelve módulo `224` (`((mdY % 224) + 224) % 224`) en lugar de acotarse a `[0, 223]`, animando el viento de forma idéntica y uniforme en toda la pantalla de `1:1` y `8:7` (`4:3` y `16:9` intactos).
  4. **Nuevo icono oficial de la APK (`mipmap-*`, `ic_launcher_background.xml`, `ic_launcher.xml`, `ic_launcher_round.xml`, `AndroidManifest.xml`):**
     - Generados todos los tamaños Android (`mdpi`..`xxxhdpi`) adaptativos + legacy cuadrado/redondo a partir de `icono.png` sobre fondo degradado índigo-violeta radial.
  5. **Protección anti-copyright de `bso/` (`.gitignore`), accesos directos Debug y APK Fase 7Y (`MainActivity.kt`, `NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Añadidos `bso/`, `*.ogg`, `*.mp3`, `*.wav`, `*.flac` e `icono.png` a `.gitignore`.
     - Accesos directos al principio de **Debug → Saltar a zona destacada** en ambos juegos (`★ [7Y] Jefe Dragón — P5-31`, `★ [7Y] Tienda diálogo SI/NO — P0-16`, `★ [7Y] Playa Anémona — Viento 1:1 / 8:7`, `★ [7Y] Playa tormenta — Viento 1:1 / 8:7`).
     - Título `Light 7Y` y artefacto `sol-luz-leyenda-fase7y-debug.apk` (`versionCode = 70`, `versionName = "0.8.24-fase7y"`). Verificados OK en Android: viento de *Soleil* en `1:1`/`8:7`, nuevo icono de APK y eliminación del ala suelta en `P5-31`.
- **Fase 7Z (en curso — remate Dragón `P5-31`, botón gráfico `[ YES ]` → `[ SI ]` y teletransportes Debug limpios en *Light Crusader*; *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Jefe Dragón (`P5-31`) sin desapariciones de cuerpo/alas (`rom.cpp`):**
     - Corregido el desfase de 2 bytes en el parche de límites `4:3` del Dragón (`0x005D38`/`0x005D3A`/`0x005D3E` y `0x005D4E`/`0x005D50`/`0x005D54`), activando los márgenes ampliados (`0x0180`/`0x0300` en X, `0x0100`/`0x0280` en Y) para evitar que `0x005DA4` oculte el cuerpo del dragón cuando vuela cerca de los bordes en `16:9`, `8:7` y `1:1`.
  2. **Botón gráfico 4bpp `[ YES ]` → `[ SI ]` en todos los diálogos (`rom.cpp`):**
     - Localizados en la tabla de iconos (`0x04FCCA`, IDs `0x25`/`0x26`/`0x27`) los 3 estados descomprimidos de `4×2` tiles (`0x1AB436` activo, `0x1AB536` inactivo y `0x1AB636` pulsado) y parcheados en memoria con el rótulo **`SI`** centrado en el mismo estilo serif, sombra y piedra biselada que `NO`.
  3. **Teletransportes Debug de *Light Crusader* sin fallos gráficos (`memory_bus.cpp`):**
     - `warpLightCrusaderRoom()` escribe ahora `$FFEFE0 = 0xFFFF`, `$FFEFEA = 0`, `$FFC766 = 0` y `$FFE882 = 0` para forzar siempre la recarga del tileset de VRAM de la planta destino (incluida Ciudad `P0`, cuyo ID de tileset es `0`) y apagar cualquier H-Int de jefe de la sala anterior.
  4. **APK Fase 7Z (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7Z` y artefacto `sol-luz-leyenda-fase7z-debug.apk` (`versionCode = 71`, `versionName = "0.8.25-fase7z"`, commit `fb9e578`). Verificados OK en Android: botón gráfico `[ SI ]` / `[ NO ]` y teletransportes Debug limpios; detectado que ampliar el límite vertical del Dragón (`P5-31`) hacía que el Plane A de `256 px` envolviera hacia abajo (`V=0B5`/`088`) al desbordarse `d4` en `0x005D80`.
- **Fase 7Z2 (en curso — solución definitiva sin envoltorio del Jefe Dragón `P5-31` en `16:9`/`8:7`/`1:1` de *Light Crusader*; *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Ventana directa sin envoltorio `[0..320) × [0..208)` para el Dragón (`P5-31`) (`vdp.h`, `vdp.cpp`):**
     - Añadido `planeABossDragon` (`EA22 == 0xFEC0`) usando las coordenadas completas con signo `bossRealH = int16($C7B2)` y `bossRealY = int16($EA26)`: solo dibuja Plane A dentro de `rawX = mdX - bossRealH in [0..320)` y `rawY = mdY + bossRealY in [0..208)` (la altura exacta `0x00D0` del dragón) con `effHScrollA = bossRealH`, eliminando tanto los cortes superiores como cualquier envoltorio vertical u horizontal sin depender del H-Int.
  2. **APK Fase 7Z2 (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Light 7Z2` y artefacto `sol-luz-leyenda-fase7z2-debug.apk` (`versionCode = 72`, `versionName = "0.8.26-fase7z2"`, commit `29e8d45`). **Verificado OK en Android — *Light Crusader* COMPLETADO Y CERRADO AL 100 %** (el usuario hará un repaso final tranquilo en `1:1` de los 3 juegos mientras avanzamos con Fase 8).
- **Fase 8A (en curso — BSO alternativa local `.ogg` en modo híbrido para *Soleil*, arquitectura reutilizable para los 3 juegos; *The Story of Thor* y *Light Crusader* 100 % intactos):**
  1. **Análisis del driver Z80 de *Soleil* (`0x1EE000`) y silenciado híbrido selectivo en C++ (`audio.h`, `audio.cpp`, `engine.h`, `engine.cpp`, `jni_bridge.cpp`):**
     - Intercepta comandos del buzón Z80 `$A01FFF` (`0x01..0x40` pista BGM, `0xFE` parar, `0xFC`/`0xFD` fundido rápido/lento con seguimiento en vivo de `$15A3`/`$15A9` 0..12, `0xFF` pausa/reanudar) y mapea las **26 pistas BGM exactas** de *Soleil* (Banco 7 `0x01..0x11` + Banco 6 `0x21..0x29`).
     - Usando la bandera nativa del driver `z80Ram_[0x15A6]` (`0 = BGM`, `1 = SFX`), silencia únicamente los canales de música FM (YM2612 Key-On `0x28` y TL `0x40..0x4F`), PSG (volumen `0x90`) y percusiones DAC (`$1FF8`) cuando suena un `.ogg` emparejado, conservando el **100 % de los SFX originales de Mega Drive** y volviendo automáticamente al audio Mega Drive si una pista no tiene `.ogg`.
  2. **Reproductor `.ogg` nativo y menú BSO en Android (`BsoPlayer.kt`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Selector persistente de carpeta (`ACTION_OPEN_DOCUMENT_TREE` + `DocumentsContract`, sin dependencias externas, con escaneo tolerante de nombres y 1 nivel de subcarpeta) que detecta hasta `26/26` pistas `.ogg`.
     - Botón **`BSO`** (`BSO♪` activo) en la barra de menú de *Soleil* con selector **Original (MD) / Remasterizada (.ogg)**, deslizador de **Volumen BSO (0–100 %)** persistente, fundidos sincronizados y pausa/silencio sincronizados con la app y el botón `Audio`.
     - Añadidos accesos directos **`★ [8A]`** en **Debug → Saltar a zona destacada** y el nuevo **`★ [8A] Probador de pistas BSO (26 pistas)`** en el menú Debug de *Soleil* para comprobar cada pista y alternar MD / `.ogg` al instante.
  3. **Protección CI anti-BSO y APK Fase 8A (`build.gradle.kts`, `android-apk.yml`):**
     - Añadida verificación automática anti-`bso/` y anti-`.ogg`/`.mp3`/`.flac` en GitHub Actions.
     - Título `Soleil 8A` y artefacto `sol-luz-leyenda-fase8a-debug.apk` (`versionCode = 73`, `versionName = "0.9.0-fase8a"`, commit `c8aead7`). Verificado en Android: carpeta `.ogg` detectada y modo híbrido con SFX funcionando.
- **Fase 8B (en curso — volumen BSO por defecto al 40 %, recarga limpia de BGM al teletransportar y lista Debug de las 22 zonas de pista BSO para auditar 1 a 1):**
  1. **Volumen BSO por defecto al 40 % (`BsoPlayer.kt`):**
     - Ajustado `DEFAULT_VOLUME_PERCENT = 40` (clave `bso_volume_v2_`) para equilibrar la BSO remasterizada con los SFX de Mega Drive.
  2. **Recarga garantizada de BGM en teletransporte Debug y lista limpia de 22 zonas BSO (`memory_bus.cpp`, `MainActivity.kt`):**
     - `warpSoleilRoom()` limpia `$FFAC02 = 0` antes de disparar la transición para que el juego siempre envíe la pista real de la sala destino al Z80.
     - Reemplazada la lista de accesos directos Debug de *Soleil* por **1 acceso directo por cada una de las 22 zonas con pista BGM** (`BGM 0xXX — Nombre (Sala)`), además del probador de las 26 pistas (`0x01..0x29`).
  3. **APK Fase 8B (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Soleil 8B` y artefacto `sol-luz-leyenda-fase8b-debug.apk` (`versionCode = 74`, `versionName = "0.9.1-fase8b"`, commit `36aa802`).
- **Fase 8C (en curso — corrección `0x08 Overworld Map` ↔ `0x27 Opening` verificada por código/duración Z80 + reproductor `.ogg` nativo con bucles exactos al sample `LOOPSTART` / `LOOPLENGTH` / `LOOPEND`):**
  1. **Corrección del intercambio `0x08` ↔ `0x27` (`BsoPlayer.kt`, `MainActivity.kt`):**
     - Verificado en el código 68K y por duración exacta de bucle Z80 que `0x08` (`0x001580` / sala `0x00`, bucle `60,9 s`) es **`Overworld Map.ogg`** (`59,9 s`) y `0x27` (`0x036F06`, intro `80,7 s`) es **`Opening.ogg`**.
  2. **Reproductor `.ogg` en streaming con bucles exactos al sample (`BsoPlayer.kt`):**
     - Sustituido `MediaPlayer` por decodificador nativo `MediaExtractor` + `MediaCodec` + `AudioTrack` (0 dependencias externas) que lee automáticamente `LOOPSTART`, `LOOPLENGTH` y `LOOPEND` de la cabecera Vorbis (`\x03vorbis`) de cada `.ogg`, reproduce la intro una sola vez y salta sin cortes ni clics al sample exacto `LOOPSTART` al llegar a `LOOPSTART + LOOPLENGTH` (respetando también pistas sin bucle como `Game Over.ogg`).
  3. **APK Fase 8C (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Soleil 8C` y artefacto `sol-luz-leyenda-fase8c-debug.apk` (`versionCode = 75`, `versionName = "0.9.2-fase8c"`, commit `a05a02a`). Verificado en Android: bucles exactos `LOOPSTART`/`LOOPLENGTH` funcionando y `Opening`/`Overworld Map` corregidos.
- **Fase 8D (en curso — emparejamiento 1:1 verificado por huella acústica chroma de las 26 pistas de *Soleil* + restauración instantánea de registros YM2612 al volver a Original MD):**
  1. **Corrección 1:1 de 5 pistas cruzadas mediante análisis acústico chroma (`BsoPlayer.kt`, `MainActivity.kt`):**
     - Corregidas `0x03` (`Battle Theme 2`), `0x0B` (`Monster Area`), `0x11` (`Burn Daisy`), `0x22` (`Water Lily`) y `0x23` (`Fortuneteller`) verificadas directamente comparando las notas FM de la ROM contra los 26 `.ogg` locales con `ffmpeg` + chroma. Actualizadas las 22 etiquetas de **Debug → Saltar a zona por cada pista BSO**.
  2. **Restauración instantánea de música Mega Drive al cambiar de Remasterizada → Original (`audio.h`, `audio.cpp`):**
     - Añadida caché sombra `ymShadowReg_[2][256]` con los valores reales escritos por el Z80 antes de silenciar BGM y `restoreSoleilBgmHardware()` para restaurar al instante los registros `TL` (`0x40..0x4F`) en los canales FM de música al volver a `Original (MD)` en mitad de cualquier sala (ej. San Cielo).
  3. **APK Fase 8D (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Soleil 8D` y artefacto `sol-luz-leyenda-fase8d-debug.apk` (`versionCode = 76`, `versionName = "0.9.3-fase8d"`, commit `7058892`). Verificado OK en Android: restauración instantánea a Original MD en San Cielo y 24/26 pistas correctas (solo quedaba `0x02` ↔ `0x03`).
- **Fase 8E (commit `b7091ae`, verificada al 100 % en Android — BSO híbrida de *Soleil* COMPLETADA Y CERRADA):**
  1. **Intercambio final `0x02` ↔ `0x03` (`BsoPlayer.kt`, `MainActivity.kt`):**
     - `0x02` → **`Battle Theme 2`** (`Sala 0x10`) y `0x03` → **`Soleil Plaza`** (`Sala 0x1B`), completando el 26/26 exacto.
  2. **Acceso directo Debug para `Battle Theme 3` (`MainActivity.kt`):**
     - Cambiado el salto de `BGM 0x21` de `0x58` (que en partidas con Leviatán derrotado redirige automáticamente a `0x8C` con `Root Temple`) a **`0x7F` (Jefe Final)** para que siempre suene `Battle Theme 3`.
  3. **APK Fase 8E (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Título `Soleil 8E` y artefacto `sol-luz-leyenda-fase8e-debug.apk` (`versionCode = 77`, `versionName = "0.9.4-fase8e"`, commit `b7091ae`). **Verificado OK al 100 % en Android — BSO híbrida de *Soleil* (26/26 pistas + bucles exactos + SFX originales + cambio instantáneo Original/Remasterizada) COMPLETADA Y CERRADA.**
- **Fase 8F (commit `586281e`, verificada al 100 % en Android — BSO híbrida de *The Story of Thor* COMPLETADA Y APROBADA + nuevo icono Android; *Soleil* y *Light Crusader* 100 % intactos):**
  1. **Análisis del driver de sonido Ancient 68K (`0x060000`) y silenciado híbrido selectivo en C++ (`rom.cpp`, `memory_bus.h/cpp`, `audio.h/cpp`, `engine.cpp`):**
     - Instalados dos trampolines en memoria (`0x06042A → 0x2FFCE0` en `$A130EC` para interceptar cada comando de sonido y `0x060090 → 0x2FFD00` en `$A130EE` para disparar pistas desde el probador Debug en cualquier pantalla).
     - Gestiona nativamente `0x0100..0x0121` (BGM), `0x0000` (parar), `0x05xx`/`0x0008` (guardar/restaurar BGM al sonar fanfarrias cortas como `Item get!` y `Magic jewel`) y el fundido en vivo desde `$FF008E` (`0..126`).
     - Silencia únicamente los canales de música: FM0/FM1/FM3/FM4 siempre, FM2 solo si no hay SFX FM activo (`($FF01B7 & 0x40) == 0`), PSG0/PSG1 siempre, PSG2/Ruido solo si no hay SFX PSG activo (`($FF0529 & 0x40) == 0`), y DAC `0x2A` solo si no hay voz/golpe SFX DAC activo (`$FF05C7 == 0`), conservando **100 % de los SFX y voces originales** y restaurando al instante todos los registros `TL` al volver a `Original (MD)`.
  2. **Emparejamiento exacto 30/30 + 4 fanfarrias originales en Android (`BsoPlayer.kt`, `MainActivity.kt`, `NativeEngine.kt`):**
     - Extraída directamente la tabla oficial Sound Test de la ROM (`0x03EEFA..0x03F1B0`): **30 pistas `.ogg`** (`0x0100..0x0121` con soporte `LOOPSTART`/`LOOPLENGTH` y alias `Intro`/`Introduction`, `Fireball`/`Fire Ball`) + **4 fanfarrias cortas siempre en Mega Drive original** (`0x0103 Triumph`, `0x0108 Item get!`, `0x010D Magic jewel`, `0x0114 Requiem`).
     - Volumen BSO por defecto al **40 %** (mismo valor que *Soleil*).
     - Reemplazados todos los accesos directos Debug de *The Story of Thor* por los **18 accesos de zona BSO** y añadido el **`★ [8F] Probador de pistas BSO (30 .ogg + 4 MD)`** al principio del menú Debug de *Thor*.
  3. **Nuevo icono Android, protección `bso_sot/` y APK Fase 8F (`mipmap-*`, `ic_launcher_background.xml`, `.gitignore`, `build.gradle.kts`, `android-apk.yml`):**
     - Regenerados los 15 PNG de icono (`mdpi`..`xxxhdpi`, adaptativo + legacy cuadrado y redondo) a partir del nuevo `icono.png` (espada con gemas Sol/Rubí/Zafiro sobre medallón de piedra).
     - Añadidos `bso_sot/` y `bso_lc/` a `.gitignore` y verificación anti-`bso_sot/` en CI.
     - Título `Thor 8F` y artefacto `sol-luz-leyenda-fase8f-debug.apk` (`versionCode = 78`, `versionName = "0.9.5-fase8f"`). **Verificado OK en Android — BSO híbrida de *The Story of Thor* APROBADA.**
  4. **Pendientes anotados para próximas fases (sin compilar aún):**
     - Fijar el volumen por defecto de la BSO de *The Story of Thor* al **35 %** (manteniendo *Soleil* al 40 %).
     - Mantener continuidad en todas las BSO remasterizadas al cambiar entre `Original (MD)` ↔ `Remasterizada (.ogg)` (que el `.ogg` siga por donde iba en lugar de reiniciar desde el principio al pasar de Original a Remasterizada).
     - Corregir detalles gráficos en `1:1` y `8:7` en *The Story of Thor* pendientes de reporte tras el repaso completo del usuario a `1:1`.

- **Fase 8G (en curso — volumen BSO 35 % en *Thor*, continuidad `Original (MD)` ↔ `Remasterizada (.ogg)` y `One Shot` + `★ FULLCHEAT` para los 3 juegos):**
  1. **Volumen BSO por defecto al 35 % en *The Story of Thor* (`BsoPlayer.kt`):**
     - `defaultVolumeFor(slot)` fija **35 %** para *The Story of Thor* (con clave dedicada `bso_volume_v3_2`) manteniendo **40 %** para *Soleil*.
  2. **Continuidad al alternar `Original (MD)` ↔ `Remasterizada (.ogg)` en todos los juegos (`BsoPlayer.kt`):**
     - Reloj interno de pista sincronizado con `trackId`/`changeSeq` y pausas/fundidos: al pasar de `Original (MD)` a `Remasterizada (.ogg)` a mitad de cualquier tema, `OggLoopStream` salta directamente al sample equivalente (`initialElapsedMs`, envolviendo dentro del bucle `LOOPSTART`..`LOOPEND` si corresponde) en lugar de reiniciar la canción desde `0:00`.
  3. **Modo `One Shot` (1 golpe) para los 3 juegos (`memory_bus.h/cpp`, `engine.h/cpp`, `rom.cpp`, `jni_bridge.cpp`, `NativeEngine.kt`):**
     - Registro virtual universal `$00A130DE` (`0 = normal`, `1 = One Shot`) compartido por los 3 juegos:
       - ***Soleil***: trampolín `0x01C506 → 0x1F7C00` en la resta universal de HP de entidades (`$FFC800`, respetando entidades invencibles `$FFFF`).
       - ***The Story of Thor***: trampolines `0x00C07A → 0x2FFD40`, `0x00C178 → 0x2FFD80` y `0x0115BA → 0x2FFDC0` en los escritores de daño `$0086(a0)`, elevando los bits de daño a `$0FFF` (`4095`) solo en enemigos/jefes (excluyendo a Ali `$FF19E8`, al Espíritu `$FF1AA4` y golpes de daño 0, preservando bits elementales `12..15`).
       - ***Light Crusader***: desacoplado el trampolín `0x1FFD40` de Modo Dios para leer `$00A130DE` de forma independiente.
  4. **`★ FULLCHEAT` unificado y etiquetas en cabecera en los 3 juegos (`MainActivity.kt`):**
     - Añadidos **`★ FULLCHEAT`** y **`One Shot (1 golpe — enemigos/jefes)`** al menú Debug de *Soleil*, *The Story of Thor* y *Light Crusader*, mostrando `· DIOS` y `· 1-HIT` en vivo en la cabecera.
  5. **APK Fase 8G (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8G`, `Thor 8G`, `Light 8G` y artefacto `sol-luz-leyenda-fase8g-debug.apk` (`versionCode = 79`, `versionName = "0.9.6-fase8g"`).
  6. **Pendientes anotados para próxima fase (sin compilar aún):**
     - Mostrar el **título de la canción que está sonando** arriba en la barra de menú para identificar fácilmente cualquier tema.
     - Corregir detalles gráficos de *The Story of Thor* en `1:1` y `8:7` que el usuario detallará tras su repaso completo.
- **Fase 8H (en curso — BSO híbrida `.ogg` para *Light Crusader* al 40 % + título de la canción actual en la barra de menú de los 3 juegos; *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Driver SMPS-68K de *Light Crusader* (`0x0673CE`) y silenciado híbrido selectivo en C++ (`audio.h/cpp`, `memory_bus.h/cpp`, `engine.cpp`):**
     - Intercepta en `MemoryBus::write8` los comandos activos de `$FFFFF809` (`0x81..0xA0` = 32 BGM, `0x04` = parar) y el fin de fundido en `$FFFFF804` (`0x28 → 0x00`), más el estado de pausa en `$FFFFF807 == 0xFF` — sin necesidad de parches en ROM.
     - Usa la bandera nativa del driver `$FFFFF80E` (`0x00` = BGM, `0x80` = SFX, `0x40` = Special SFX) para silenciar únicamente FM (`0x28` Key-On y `0x40..0x4F` TL), PSG (`0x90`) y percusiones DAC de BGM (`$A01FFD == 0x01`), conservando el **100 % de los SFX FM/PSG/DAC (`$A01FFD == 0x80`)** y restaurando al instante todos los registros `TL` desde `ymShadowReg_` al volver a `Original (MD)`.
  2. **Emparejamiento 1:1 de las 28 pistas `.ogg` + 4 pistas en Mega Drive original (`BsoPlayer.kt`, `MainActivity.kt`, `NativeEngine.kt`):**
     - Verificado 1:1 por huella acústica chroma y por la tabla de salas `0x007152`: las **28 pistas `.ogg`** de `bso_lc/` (con soporte `LOOPSTART`/`LOOPLENGTH`, volumen por defecto **40 %**, continuidad `Original ↔ Remasterizada` y alias `The Merchant` / `The Merchan`) + **4 pistas sin `.ogg`** (`0x9F` Interiores Green Row, `0x8F`, `0x9E`, `0x8E`) que reproducen automáticamente el audio original de Mega Drive.
     - Añadido **`★ [8H] Probador de pistas BSO (28 .ogg + 4 MD)`** y los **23 accesos directos de zona BSO** al principio de **Debug → Saltar a zona destacada** en *Light Crusader*.
  3. **Título de la canción actual en vivo arriba en la barra de menú (`BsoPlayer.kt`, `MainActivity.kt`):**
     - Muestra `· ♪ <Título de la canción>` en la cabecera superior de los 3 juegos (*Soleil*, *The Story of Thor* y *Light Crusader*) actualizándose en vivo en cada cambio de pista.
  4. **Protección CI anti-`bso_lc/` y APK Fase 8H (`build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8H`, `Thor 8H`, `Light 8H` y artefacto `sol-luz-leyenda-fase8h-debug.apk` (`versionCode = 80`, `versionName = "0.9.7-fase8h"`).
- **Fase 8I (en curso — banner de canción siempre visible + cabecera `· FULLCHEAT` + corrección del Doble Salto en *Light Crusader*; *Soleil* y *The Story of Thor* 100 % intactos):**
  1. **Banner dedicado de canción a ancho completo y cabecera `· FULLCHEAT` (`MainActivity.kt`):**
     - Añadido `bgmBannerText` (dorado `#FACC15`, ancho completo) justo debajo de la fila de botones mostrando **`♪ 0xXX — <Nombre> [.ogg]`** o **`[MD]`** en los 3 juegos, visible siempre sin recortarse en `1:1`, `8:7` y `16:9`.
     - Compactada la cabecera de trucos en `titleView` a **`· FULLCHEAT`** cuando hay 2 o más trucos activos.
  2. **Corrección del Doble Salto en *Light Crusader* (`core/src/rom.cpp`):**
     - Reubicado el trampolín de `0x00DB92` a `0x1FFF40` (espacio libre): ahora exige `velZ <= 0` (`tst.w $0030(a5); bgt`) para no apilar dos impulsos ascendentes, bloquea el 2.º salto nadando (`btst #9, $0006(a5)`) y aplica un impulso controlado (`$00024000`, 2.25) en lugar de saltar a `0x00DBD4` (`$00030000` / `$00058000`), evitando que Sir David salte por encima de los muros perimetrales 3D y dispare cambios de pantalla fuera del área jugable.
  3. **APK Fase 8I (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8I`, `Thor 8I`, `Light 8I` y artefacto `sol-luz-leyenda-fase8i-debug.apk` (`versionCode = 81`, `versionName = "0.9.8-fase8i"`).
- **Fase 8J (en curso — corrección exacta de aparición en teletransportes Debug de *Light Crusader*):**
  1. **Desplazamiento interior `+48 px` en accesos directos de *Light Crusader* (`core/src/rom.cpp`):**
     - Al extraer `spawnX`/`spawnY` de registros de puerta de salida (`0xC000`, `0xC004`, `0xC00E`), aplica un desplazamiento interior de `+48 px` (`0x30`) según los 2 bits altos de dirección de `w1` (`0=Sur → Y-`, `1=Oeste → X+`, `2=Norte → Y+`, `3=Este → X-`) para que Sir David aparezca siempre dentro del área jugable y nunca sobre el disparador de salida.
     - Restaurado el trampolín de Doble Salto original (`0x1FFDA0`) tal como estaba en Fase 8H.
  2. **APK Fase 8J (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8J`, `Thor 8J`, `Light 8J` y artefacto `sol-luz-leyenda-fase8j-debug.apk` (`versionCode = 82`, `versionName = "0.9.9-fase8j"`).
- **Fase 8K (en curso — pulido `1:1`/`8:7` de *Soleil* + arreglo definitivo de `One Shot` en *Light Crusader*; *The Story of Thor* 100 % intacto):**
  1. ***Soleil* — Cielo continuo sin cortes cíclicos en Sala `0x27` (`1:1` y `8:7`) (`core/src/vdp.cpp`):**
     - `clampPlaneBVertical` interpreta ahora desplazamientos `relVScrollB >= planeHPx - 64` como scroll negativo (`relVScrollB - planeHPx`) y elimina el tope `relVScrollB < 64` en el borde inferior, evitando los fotogramas con envoltura arriba/abajo durante cada ciclo del cielo en `0x27`.
  2. ***Soleil* — Sombras de sprites sin ponerse por encima del personaje en `1:1` y `8:7` (`0x2F`, `0x8B` y general) (`core/src/vdp.cpp`):**
     - Los operadores Shadow/Highlight (`0x3E`/`0x3F`) dejan de marcar `sprOpaque[dstX] = true` (fidelidad VDP: una sombra nunca ocluye un sprite situado detrás en SAT) y, si un sprite real de *Soleil* dibuja en `mdY < 0` sobre un píxel donde se aplicó antes una sombra `0x3F`, se restaura `shBuf[dstX] = 1`.
  3. ***Soleil* — Fin del parpadeo antes de entrar a la Iglesia en `16:9`/`8:7`/`1:1` (`core/src/vdp.cpp`):**
     - `isChurchMap0E` comprueba exclusivamente la firma directa `512×1024` de `MapA 0x0E` en WRAM, evitando recortar `viewMaxY <= 464` durante 1 fotograma sobre Pueblo Soleil (`1024×1024`) cuando `$FE76` cambia a `0x0007` al iniciar el fundido de entrada.
  4. ***Soleil* — Partición correcta de palabras castellanas en `0x6E` (`"¡por"`) y `0x85` (`"hubo"`) (`core/src/rom.cpp`):**
     - Parcheados en memoria sin alterar longitudes ni punteros: `0x1CE286`/`0x1CE28B` (`"tienes una buena espada,\n¡por "`) y los 3 diálogos de `0x85` (`0x1D0062`, `0x1D01C6`, `0x1D033A`: `"Intenté hablarle, pero no\nhubo respuesta.\nProbablemente ya esté\nmuerto.\n"`).
  5. ***Light Crusader* — `One Shot` y `Modo Dios` (invulnerabilidad) funcionando al 100 % (`core/src/rom.cpp`):**
     - Reubicados `kGodInvulnStub` y `kGodOneHitStub` desde `0x1FFD00`/`0x1FFD40` (colisionaban con los helpers Fase 7B `kLcSpriteClampX`/`kLcEntProj32`/`kLcCamProj32`, impidiendo su instalación) a `0x1FFF40`/`0x1FFF80` (espacio libre `0xFF`).
  6. **Accesos directos Debug `★ [8K]` y APK Fase 8K (`MainActivity.kt`, `NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Añadidos los 6 accesos directos `★ [8K]` al principio de **Debug → Saltar a zona destacada** de *Soleil* (`0x27`, `0x2F`, `0x8B`, `0x6E`, `0x85`, `0x01`).
     - Títulos `Soleil 8K`, `Thor 8K`, `Light 8K` y artefacto `sol-luz-leyenda-fase8k-debug.apk` (`versionCode = 83`, `versionName = "0.9.10-fase8k"`). Verificados OK en Android: *Soleil* entrada a Iglesia sin parpadeo, texto `"hubo"` en `0x85` y `One Shot` en *Light Crusader*.
- **Fase 8L (en curso — fin del petardeo DAC BGM en *Light Crusader*, `Cemetery.ogg` → `0x9F`, solución global de sombras en *Soleil* `1:1`/`8:7` y sonda `S27`):**
  1. ***Light Crusader* — Fin total del petardeo en las 7 canciones `FM=6` (`core/src/audio.cpp`):**
     - Bloqueado el bloque completo `$A01FE0..$A01FFF` cuando `muteBgmChannels_ && $FFFFF80E == 0x00` (antes solo se bloqueaba `$A01FFD = 0x01`, por lo que las 7 escrituras restantes de `0x067514..0x067538` corrompían los punteros DAC del Z80), más silenciado limpio de `YM2612 0x2A` cuando no hay DAC SFX activo (conservando el 100 % de los SFX DAC).
  2. ***Light Crusader* — Reasignación `Cemetery.ogg` → `0x9F` (`BsoPlayer.kt`, `MainActivity.kt`):**
     - Confirmado por envolvente RMS (latido rítmico cada ~2,5 s): `Cemetery.ogg` asignado a **`0x9F`** (`P0-0D` y sus 19 salas), y `0x84` (Planta B1 `P1-00`) queda en Mega Drive original hasta disponer de `.ogg`.
  3. ***Soleil* — Solución global en ROM de sombras por encima del personaje en `1:1`/`8:7` (`core/src/rom.cpp`):**
     - Trampolín `0x1F7C40` enganchado en los 2 únicos puntos de ordenación Y (`0x01957E` y `0x0306C4`): sustituye `andi.w #$01FF, d5` por un sesgo `+128` para `d5 != 0` (manteniendo `d5 == 0` como `0` para sombras de fondo), evitando el envoltorio de `d5 < 0` a `508..511` en la franja superior `mdY < 0`.
  4. ***Soleil* — Sonda temporal `S27:` en Sala `0x27` (`vdp.h`, `vdp.cpp`, `engine.cpp`) y APK Fase 8L (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Muestra en la línea de estado únicamente en Sala `0x27` los registros en vivo (`R11`, `cB`, `tB`, `A56C`, `A54A`, `6C04`, `top`, `bot`, `vB`) para cerrar definitivamente el cielo de `0x27` en el siguiente paso.
     - Títulos `Soleil 8L`, `Thor 8L`, `Light 8L` y artefacto `sol-luz-leyenda-fase8l-debug.apk` (`versionCode = 84`, `versionName = "0.9.11-fase8l"`). Verificado OK en Android: desaparición total del petardeo en *Light Crusader*.
- **Fase 8M (en curso — *Light Crusader* `Grave Matters.ogg` → `0x84`, cierre definitivo del cielo de *Soleil* Sala `0x27` y cierre definitivo global de sombras en *Soleil* `1:1`/`8:7`; *The Story of Thor* 100 % intacto):**
  1. ***Light Crusader* — `Grave Matters.ogg` asignada a `0x84` (`P1-05` y las 48 salas de Mazmorra B1) (`BsoPlayer.kt`, `MainActivity.kt`):**
     - Verificado en la tabla de salas `0x007154` que `P1-05` y las 48 salas de B1 usan `0x84` (mientras `0x99` tiene 0 salas). Asignada `Grave Matters.ogg` → `0x84`, manteniendo `Cemetery.ogg` → `0x9F` (`P0-0D` y 19 salas) y moviendo `0x99` a `[MD]`.
     - Añadidos `★ [8M] BGM 0x84 — Grave Matters (P1-05)` y `★ [8M] BGM 0x9F — Cemetery (P0-0D)` al principio de **Debug → Saltar a zona destacada**.
  2. ***Soleil* — Cielo continuo sin cortes arriba ni abajo en Sala `0x27` (`1:1`/`8:7`) + retirada de sonda `S27:` (`vdp.h`, `vdp.cpp`, `engine.cpp`):**
     - La sonda `S27:` reveló que `MapB 0x04` (`top=0x3C0`, `bot=0x3F0`) es una capa de nubes envolventes de scroll vertical libre (`vB` recorriendo `0x000..0x3FF`), por lo que tener `clampPlaneBVertical = true` congelaba y estiraba la fila superior (`vB=3DB`) e inferior (`vB=0C4`). Retirada la firma `0x3C0/0x3F0` de `clampPlaneBVertical` y eliminada la sonda temporal `S27:`.
  3. ***Soleil* — Solución definitiva y global a las sombras de sprites por encima del personaje en `1:1`/`8:7` (`core/src/rom.cpp`):**
     - Confirmado en la ROM que las 10 rutinas de sombras de suelo (incl. `0x01D0D2` y `0x01D132`) pasan `d5 = 1` (no `0`). En Fase 8L, `d5 = 1` recibía `+128` (`129`), superando a cualquier sprite en `mdY <= 0` (`<= 128`).
     - Actualizado `kSoleilSpriteSortStub` (`0x1F7C40`): preserva `d5 <= 1` sin signo (`cmpi.w #$0001, d5; bls.s`) dejando siempre sombras (`1`) y suelo (`0`) detrás de todo, y desplaza el resto `+128` acotado a `[2..0x01FF]` usando `move.w` (sin tocar los 16 bits altos de `d5`).
  4. **APK Fase 8M (`NativeEngine.kt`, `MainActivity.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8M`, `Thor 8M`, `Light 8M` y artefacto `sol-luz-leyenda-fase8m-debug.apk` (`versionCode = 85`, `versionName = "0.9.12-fase8m"`). **Verificados OK al 100 % en Android: Palacio del Cielo (`0x27`) perfecto y las 3 BSO remasterizadas (*Soleil*, *The Story of Thor* y *Light Crusader*) completadas y cerradas.**
- **Fase 8N (en curso — sonda temporal `S2F:` en *Soleil* Sala `0x2F` para cerrar las sombras de sprites en `1:1`/`8:7`):**
  1. **Sonda temporal `S2F:` en Sala `0x2F` (`vdp.h`, `vdp.cpp`, `engine.cpp`):**
     - Imprime en la barra de estado (solo en Sala `0x2F`) `R12`, la palabra parcheada en `0x01957E` y los primeros 5 sprites de la franja superior derecha (`x >= 160, y < 16`) en orden exacto de la lista enlazada SAT (`#idx:y,x,t`).
  2. **APK Fase 8N (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8N`, `Thor 8N`, `Light 8N` y artefacto `sol-luz-leyenda-fase8n-debug.apk` (`versionCode = 86`, `versionName = "0.9.13-fase8n"`).
- **Fase 8O (en curso — cierre definitivo global de sombras de sprites en *Soleil* `1:1`/`8:7` + retirada de sonda `S2F:`; *The Story of Thor* y *Light Crusader* 100 % intactos):**
  1. ***Soleil* — Identificación exacta de sombras por tile `0x0014`/`0x8014` en `-4(a1)` (`core/src/rom.cpp`):**
     - Las dos capturas con `S2F:` (`R12=81`, `P=4EB9`, `#8:y-29,t04A8` + `#9:y-9,t0014`) confirmaron que el fallo ocurría exactamente al subir a `mdY = -32/-31`, donde `d5 = mdY + 32` vale `0` o `1` y entraba en el caso especial `d5 <= 1` reservado a las sombras.
     - El trampolín `kSoleilSpriteSortStub` (`0x1F7C40`) comprueba ahora directamente `cmpi.w #$0014, -4(a1)` / `cmpi.w #$8014, -4(a1)` (`word2` de SAT): si es una sombra de suelo fija `d5 = 0` (siempre detrás de todo), y para cualquier otro sprite aplica `+128` acotado a `[1..0x01FF]` con `move.w` (100 % monotónico en todo `mdY = -127..+383`).
  2. **Retirada de sonda temporal `S2F:` (`vdp.h`, `vdp.cpp`, `engine.cpp`) y APK Fase 8O (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8O`, `Thor 8O`, `Light 8O` y artefacto `sol-luz-leyenda-fase8o-debug.apk` (`versionCode = 87`, `versionName = "0.9.14-fase8o"`, commit `de1dd5a`). **VERIFICADO OK AL 100 % EN ANDROID — *Soleil* CERRADO DEFINITIVAMENTE al 100 % en todas las resoluciones (`4:3`, `16:9`, `8:7`, `1:1`) y con su BSO remasterizada perfecta.**
- **Fase 8P (en curso — pulido visual en `1:1` y `8:7` de *The Story of Thor*; *Soleil* y *Light Crusader* 100 % intactos):**
  1. ***The Story of Thor* — Retirada global de luces de salida inferior en `1:1` y `8:7` + supresión de `02-05` en todos los aspect ratios (`core/src/vdp.cpp`):**
     - La ayuda visual de haz cálido en salidas inferiores queda restringida a `4:3` y `16:9` (`224 px` de alto, donde el recorte de 60 Hz ocultaba los `16 px` inferiores de las puertas PAL 240p). En `8:7` (`262 px`) y `1:1` (`298 px`) el hueco de puerta ya es 100 % visible sin ayudas visuales, eliminando las barras flotantes en `0F-00`, `02-07`, `02-04`, `02-02`, `02-00`, `01-03`, `0E-00`, `0E-04`, `0E-01` y en el resto de salas del juego.
     - Añadida `02-05` (jefe previo a Efreet/Ardo, sin salida inferior válida) a `suppressBottomGlow` para suprimir las luces en **todos** los aspect ratios (`4:3`, `16:9`, `8:7` y `1:1`).
  2. ***The Story of Thor* — Fondos verticales limpios sin desvanecidos en `01-07` y `0E-04` en `1:1` y `8:7` (`core/include/soleil/vdp.h`, `core/src/vdp.cpp`):**
     - Habilitada la detección de borde superior sólido (`solidTop`) y `oobUseSolidRgba` también en salas de una pantalla (`maxCamY == 0`) con fondo sólido en Plane B (`openLeftPlaneB`/`openRightPlaneB`), activando además `clampBottomNoFade` cuando existe puerta/pasillo en el borde inferior: `01-07` (y salas interiores equivalentes) extiende el turquesa sólido arriba y abajo y prolonga el pasillo de la puerta limpiamente sin desvanecido a negro.
     - En `0E-04` (Sala de los 3 libros), fijados `solidTop = true` (borde gris oscuro `#242424` en vivo igual a los laterales) y `clampBottomNoFade = true` (continuación limpia de la puerta inferior y laterales oscuros), eliminando ambos desvanecidos en `1:1` y `8:7` sin alterar `16:9`.
  3. **Accesos directos Debug `★ [8P]` y APK Fase 8P (`MainActivity.kt`, `NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Añadidos los 11 accesos directos `★ [8P]` al principio de **Debug → Saltar a zona destacada** de *The Story of Thor* (`01-07`, `0E-04`, `02-05`, `0F-00`, `02-07`, `02-04`, `02-02`, `02-00`, `01-03`, `0E-00`, `0E-01`).
     - Títulos `Soleil 8P`, `Thor 8P`, `Light 8P` y artefacto `sol-luz-leyenda-fase8p-debug.apk` (`versionCode = 88`, `versionName = "0.9.15-fase8p"`, commit `57a1c36`). **Verificados OK en Android:** `02-05`, `0F-00`, `02-04`, `02-02`, `01-03`, `0E-00` y `0E-01`.
- **Fase 8Q (en curso — bordes verticales limpios sin estiramiento ni desvanecido en `01-07`, `0E-04`, `02-07` y `02-00` de *The Story of Thor*; *Soleil* y *Light Crusader* 100 % intactos):**
  1. ***The Story of Thor* — Repetición de tiles reales `8 px` en el borde inferior (`core/src/vdp.cpp`):**
     - `clampBottomNoFade` repite ahora los últimos `8 px` (`1 tile` real: `viewMaxY - 8 + ((thorPriWorldY - viewMaxY) & 7)`) en lugar de estirar 1 única línea de píxeles, prolongando limpiamente la puerta/pasillo en **`01-07`**, **`0E-04`** y **`02-07`** sin estiramiento ni desvanecido.
  2. ***The Story of Thor* — Reglas explícitas limpias para `01-07`, `02-07` y `02-00` (`core/src/vdp.cpp`):**
     - **`01-07`:** muestrea en vivo el turquesa de `(0, 4)` para rellenar arriba con turquesa sólido sin desvanecido (`solidTop = true`) y repite los `8 px` inferiores de tiles (turquesa + puerta).
     - **`02-07`:** vacío morado oscuro de cueva limpio arriba (`solidTop = true`) y repetición de `8 px` de tiles del pasillo de salida abajo (`clampBottomNoFade = true`).
     - **`02-00`:** vacío morado oscuro de cueva limpio arriba y abajo (`solidTop = true`, `solidBottom = true`), eliminando estiramiento y desvanecidos.
  3. **Limpieza de accesos Debug y APK Fase 8Q (`MainActivity.kt`, `NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Retirados todos los accesos directos antiguos y ya verificados de `THOR_CURATED_ZONES`, dejando únicamente los 4 accesos `★ [8Q]` (`01-07`, `0E-04`, `02-07`, `02-00`).
     - Títulos `Soleil 8Q`, `Thor 8Q`, `Light 8Q` y artefacto `sol-luz-leyenda-fase8q-debug.apk` (`versionCode = 89`, `versionName = "0.9.16-fase8q"`, commit `0c2ad47`).
- **Fase 8R (en curso — acotado exacto de puertas inferiores en `01-07` y `0E-04` + restauración del desvanecido suave en `02-07`/`02-00`; *Soleil* y *Light Crusader* 100 % intactos):**
  1. ***The Story of Thor* — Máscara lateral sólida en repetición inferior (`core/include/soleil/vdp.h`, `core/src/vdp.cpp`):**
     - Añadidos `bottomRepeatMinX` / `bottomRepeatMaxX` a `ThorMapContext`: para `thorPriWorldY >= viewMaxY`, solo el tramo central de la puerta repite los `8 px` de tiles reales, mientras que ambos laterales inferiores se rellenan con `thorOobRgba`.
     - **`01-07` (`128..191`):** turquesa sólido arriba y en ambos laterales inferiores (eliminando las grietas clonadas a la izquierda de la puerta) + continuación limpia del pasillo empedrado.
     - **`0E-04` (`136..183`):** gris oscuro `#242424` sólido arriba y en ambos laterales inferiores (eliminando los bloques morados clonados) + continuación limpia de las baldosas diagonales de la salida central.
  2. ***The Story of Thor* — Restauración del desvanecido suave en `02-07` y `02-00` (`core/src/vdp.cpp`):**
     - Retirados los cortes bruscos y repetición de `02-07` y `02-00` para conservar su desvanecido suave a morado oscuro (sin luz de salida en `1:1`/`8:7`).
  3. **APK Fase 8R (`MainActivity.kt`, `NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8R`, `Thor 8R`, `Light 8R` y artefacto `sol-luz-leyenda-fase8r-debug.apk` (`versionCode = 90`, `versionName = "0.9.17-fase8r"`, commit `5f44ce8`). **VERIFICADA OK EN ANDROID (`01-07`, `0E-04`, `02-07`, `02-00`).**
- **Fase 8S (en curso — retoques finales de `1:1`/`8:7` y fundido a blanco en *The Story of Thor*; `4:3`, `16:9`, *Soleil* y *Light Crusader* 100 % intactos):**
  1. **Cielos y valle continuos arriba sin corte en `1:1`/`8:7` (`core/include/soleil/vdp.h`, `core/src/vdp.cpp`):**
     - Nuevo `clampTopPlaneB` (solo `outH > 224`) en WRAM y VRAM para **`07-00`**, **`07-03`**, **`00-15`**, **`00-16`**, **`00-18`**, **`00-19`** y **`00-12`**: evita el envoltorio vertical de Plane B (`wyB < 0`) hacia la franja inferior del mapa (blanca/morada/lisa/marrón), continuando el cielo azul/amanecer/valle hasta arriba del todo; en **`00-19`** (`clampTopPlaneBTile = true`) repite el tile de 8 px para conservar la textura tramada del cielo.
     - Nuevo `openTopPlaneB` en **`07-00`** y **`07-03`** (solo `outH > 224`): desactiva el estirado de Plane A y el desvanecido superior a negro, dejando el cielo azul limpio hasta el borde superior.
  2. **Jefe Serpiente de Piedra (`07-04`) en `1:1`/`8:7` (`core/src/vdp.cpp`):**
     - Muestrea en vivo el verde oscuro de `(0, 4)`, activa `solidTop`/`solidBottom` sin desvanecidos y fija `[baseCamY .. baseCamY + 224)` para ocultar el trozo de mandíbula que asomaba en `mdY >= 236`, manteniendo `extendRightBay16` en `16:9` intacto.
  3. **Rocas fuera de escena en `0C-00` (`core/include/soleil/vdp.h`, `core/src/vdp.cpp`):**
     - `clipTopSprites` oculta los sprites no-HUD por encima de `mdY = 0` en `0C-00` solo en `1:1`/`8:7` (`outH > 224`), evitando ver las rocas esperando arriba antes de caer.
  4. **Fundido a blanco limpio tras derrotar a Agito (`core/src/vdp.cpp`):**
     - Detecta en vivo el ascenso simultáneo de los 3 canales RGB de la paleta de sprites/HUD (CRAM `49..63`, `min(R,G,B) >= 36`) para acompañar `thorOobRgba` hacia blanco puro al unísono con el fundido del juego, eliminando el degradado negro inferior.
  5. **Accesos directos Debug `★ [8S]` y APK Fase 8S (`MainActivity.kt`, `NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Reemplazados los accesos `★ [8R]` verificados por los 10 accesos `★ [8S]` (`07-00`, `07-03`, `07-04`, `00-15`, `00-16`, `00-18`, `00-19`, `00-12`, `0C-00`, `0B-0F`).
     - Títulos `Soleil 8S`, `Thor 8S`, `Light 8S` y artefacto `sol-luz-leyenda-fase8s-debug.apk` (`versionCode = 91`, `versionName = "0.9.18-fase8s"`, commit `d279466`). **Verificados OK en Android:** `07-00`, `07-03`, `07-04`, `00-15`, `00-16`, `00-18`, `00-19`.
- **Fase 8T (en curso — pulido final de `07-01`/`07-02`, valle de `00-12` y accesos Debug exactos de `0C-00` y Agito `0C-15`):**
  1. **`07-01` y `07-02` (`core/src/vdp.cpp`):** añadidos a `clampTopPlaneB` y `openTopPlaneB` igual que `07-00` y `07-03` (cielo azul continuo hasta arriba sin estirado ni desvanecido).
  2. **`00-12` (`core/include/soleil/vdp.h`, `core/src/vdp.cpp`):** sustituido el estirado de la línea superior por escalado vertical proporcional completo (`stretchTopPlaneB0012`) de todo el valle de Plane B `[0..104)` hasta `[-offsetY..104)` solo en `1:1`/`8:7`.
  3. **Accesos Debug exactos (`core/src/memory_bus.cpp`, `MainActivity.kt`):**
     - `0x10C00` (`★ [8T] 0C-00 — Evento rocas cayendo`): activa flags globales `0x91` (`$FF0DCE bit 1`) y `0x6E` (`$FF0DC9 bit 6`) y spawnea en `(376, 176)` justo bajo las 5 rocas (`x=298..456, z=224`).
     - `0x0C15` (`★ [8T] 0C-15 — Jefe Final Agito`, `12-21 BOSS`): corrige el acceso anterior (`0B-0F` era el jefe de los 3 ojos) para ir directo al combate final contra Agito.
  4. **APK Fase 8T (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8T`, `Thor 8T`, `Light 8T` y artefacto `sol-luz-leyenda-fase8t-debug.apk` (`versionCode = 92`, `versionName = "0.9.19-fase8t"`, commit `96ce8db`). **Verificados OK en Android:** `07-01`, `07-02`, `00-12` y Agito (`0C-15`).
- **Fase 8U (en curso — disparo exacto del evento de rocas en `0C-00` para verificación final):**
  1. **Warp Debug `0x10C00` (`core/src/memory_bus.cpp`, `MainActivity.kt`):**
     - En `0x04E794`, `12 00 01 01 00 91 00 22` salta a las 6 rocas (`0x04E7C6`, que terminan marcando `0F 00 00 91`) cuando el flag global `0x91` (`$FF0DCE bit 1`) está a **`0`** (no a `1`). Limpiado `flag 0x91 = 0` en `0x10C00` para disparar las 6 rocas cayendo al instante.
  2. **APK Fase 8U (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8U`, `Thor 8U`, `Light 8U` y artefacto `sol-luz-leyenda-fase8u-debug.apk` (`versionCode = 93`, `versionName = "0.9.20-fase8u"`, commit `7d6a1c1`). Evento de rocas activado OK; detectado que el recorte `clipTopSprites` las hacía aparecer en `mdY = 0` en lugar del borde superior de `1:1`/`8:7`.
- **Fase 8V (en curso — rocas `0C-00` cayendo desde el borde superior real + «Abrir todas las puertas» en Debug de *Light Crusader*):**
  1. ***The Story of Thor* — Altura Z elevada en memoria para las 6 rocas de `0C-00` (`core/src/rom.cpp`, `core/include/soleil/vdp.h`, `core/src/vdp.cpp`):**
     - Parcheadas en memoria las 6 alturas iniciales `Z` del script `0x04E7CA..0x04E83C` (`0x04E7D8`, `0x04E7EC`, `0x04E800`, `0x04E814`, `0x04E828`, `0x04E83C`) de `0x00E0` (`224 px`) a `0x0128` (`296 px`) y retirado `clipTopSprites`: las rocas quedan totalmente fuera de pantalla en `1:1`/`8:7` antes de caer y entran limpiamente desde el borde superior real.
  2. ***Light Crusader* — Opción Debug «Abrir todas las puertas» (`core/src/rom.cpp`, `memory_bus.h/cpp`, `engine.h/cpp`, `jni_bridge.cpp`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Registro virtual `$A130DC` + 2 trampolines en `0x1FFFB0..0x1FFFF5`: Hook 1 (`0x00CF0A`) abre todas las puertas cerradas/con llave/selladas al cargar la sala, y Hook 2 (`0x00CF52`) envía el mensaje oficial `#0x28 / #0x80` (`0x004364`) al tocar cualquier puerta cerrada/emboscada para abrirla al instante. Accesible como interruptor individual y dentro de `FULLCHEAT`.
  3. **APK Fase 8V (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8V`, `Thor 8V`, `Light 8V` y artefacto `sol-luz-leyenda-fase8v-debug.apk` (`versionCode = 94`, `versionName = "0.9.21-fase8v"`, commit `5947511`). **VERIFICADO OK EN ANDROID: *The Story of Thor* CERRADO DEFINITIVAMENTE AL 100 % en `4:3`, `16:9`, `8:7` y `1:1` y con su BSO remasterizada perfecta.**
- **Fase 8W (en curso — corrección exacta de «Abrir todas las puertas» en *Light Crusader*; *Soleil* y *The Story of Thor* 100 % intactos):**
  1. ***Light Crusader* — Polaridad real de abrir/cerrar puertas (`core/src/rom.cpp`):**
     - En `0x00CEE4..0x00CF00`, `0x00CEE8` (`ori.w #$8000, $06(a5)`) **cierra** la puerta (sprite visible + colisión sólida) y `0x00CEF6` (`andi.w #$7FFF, $06(a5); clr.b $20(a5)`) la **abre** (invisible + pasable). En Fase 8V estaba invertido.
     - Instalados 3 trampolines en `0x1FFFB0..0x1FFFFF` controlados por `$A130DC`: Hook 1 (`0x00CEE4`, `msg #$28`) redirige cualquier orden de cierre (rayos, puzles, emboscadas de enemigos, sellos, llaves) a `0x00CEF6` (abrir); Hook 2 (`0x00CF0A`) evita cerrar puertas al cargar la sala; Hook 3 (`0x00CF52`) abre al instante cualquier puerta ya cerrada al tocarla.
  2. **APK Fase 8W (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8W`, `Thor 8W`, `Light 8W` y artefacto `sol-luz-leyenda-fase8w-debug.apk` (`versionCode = 95`, `versionName = "0.9.22-fase8w"`, commit `97cc3cd`). El guard de `0x00CF52` falló por 2 bytes (`0C40 0005 6578` reside en `0x00CF54`).
- **Fase 8X (en curso — dirección exacta `0x00CF54` en «Abrir todas las puertas» de *Light Crusader*):**
  1. **`core/src/rom.cpp`:** corregido `0x00CF52` → `0x00CF54` (`0C40 0005 6578`) y comprobación de `$A130DC` antes de `cmpi.w #$0005, d0` para abrir cualquier puerta cerrada desde cualquier ángulo al tocarla, además de evitar que se cierren al entrar (`0x00CF0A`) o por puzles/enemigos (`0x00CEE4`).
  2. **APK Fase 8X (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8X`, `Thor 8X`, `Light 8X` y artefacto `sol-luz-leyenda-fase8x-debug.apk` (`versionCode = 96`, `versionName = "0.9.23-fase8x"`, commit `6ab5219`). Confirmó que los 3 hooks ejecutan y que `0x00CEF6` cierra las puertas (bloqueando la sala de guardado) y `0x00CEE8` las abre.
- **Fase 8Y (en curso — polaridad definitiva `0x00CEE8` = ABRIR en «Abrir todas las puertas» de *Light Crusader*):**
  1. **`core/src/rom.cpp` (`0x1FFFA8..0x1FFFFB`):** restaurada la polaridad real (`0x00CEE8` = abrir puerta) en los 3 hooks (`0x00CEE4`, `0x00CF0A` y `0x00CF54` → `0x00CF62`).
  2. **APK Fase 8Y (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8Y`, `Thor 8Y`, `Light 8Y` y artefacto `sol-luz-leyenda-fase8y-debug.apk` (`versionCode = 97`, `versionName = "0.9.24-fase8y"`, commit `5108ae1`). Parchear `0x00CEE4..0x00CEE9` pisaba `0x00CEE8` (destino directo de `0x00CF10`).
- **Fase 8Z (en curso — Hook 1 limpio en `0x00CEF6` sin pisar `0x00CEE8` en *Light Crusader*):**
  1. **`core/src/rom.cpp` (`0x1FFFA8..0x1FFFF7`):** movido Hook 1 a `0x00CEF6` (`026D 7FFF 0006`, verificado en ROM con 0 saltos internos), dejando `0x00CEE4..0x00CEF5` intacto: con cheat OFF el juego es 100 % idéntico al original; con cheat ON abre todas las puertas al instante.
  2. **APK Fase 8Z (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8Z`, `Thor 8Z`, `Light 8Z` y artefacto `sol-luz-leyenda-fase8z-debug.apk` (`versionCode = 98`, `versionName = "0.9.25-fase8z"`, commit `afe23c4`). Detectado salto a `0x00CFD0` en lugar de `0x00CFD2` en Hook 3 (`0x00CF54`).
- **Fase 8Z1 (en curso — retirada completa del parche de puertas de *Light Crusader* para volver al 100 % limpio y estable):**
  1. **Reversión total del parche `6b` (`core/src/rom.cpp`, `memory_bus.h/cpp`, `engine.h/cpp`, `jni_bridge.cpp`, `NativeEngine.kt`, `MainActivity.kt`):**
     - *Light Crusader* vuelve bit a bit a su código verificado de Fase 8M/8U (cero parches sobre puertas), conservando íntegros todos los cierres de *Soleil* y *The Story of Thor* (`0C-00` rocas `Z=296`, cielos `07-00..07-03`, `00-12`, `00-15`, `00-16`, `00-18`, `00-19`, `07-04`, Agito).
  2. **APK Fase 8Z1 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8Z1`, `Thor 8Z1`, `Light 8Z1` y artefacto `sol-luz-leyenda-fase8z1-debug.apk` (`versionCode = 99`, `versionName = "0.9.26-fase8z1"`, commit `0c47c46`).
- **Fase 8Z2 (en curso — «Abrir todas las puertas» seguro y verificado con solo 2 hooks en *Light Crusader*):**
  1. **`core/src/rom.cpp` (`0x1FFFA8..0x1FFFDB`):** únicamente 2 hooks verificados matemáticamente contra la ROM (`0x00CEF6` y `0x00CF0A`, sin tocar jamás `0x00CF54` ni `0x00CEE8`): con cheat OFF ejecuta exactamente las instrucciones originales; con cheat ON (`$A130DC != 0`) abre todas las puertas (rayos, puzles, enemigos, llaves y sellos) al entrar en cada sala.
  2. **APK Fase 8Z2 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8Z2`, `Thor 8Z2`, `Light 8Z2` y artefacto `sol-luz-leyenda-fase8z2-debug.apk` (`versionCode = 100`, `versionName = "0.9.27-fase8z2"`, commit `3cedf2e`). Verificado OK salida normal de sala de guardado y apertura automática de escaleras ocultas del cementerio; las puertas azules de `P1-02` y `P1-05` usan el controlador independiente `0x015784`.
- **Fase 8Z3 (en curso — Hook 3 en `0x01578E` para puertas azules bloqueadas de *Light Crusader*):**
  1. **`core/src/rom.cpp` (`0x1FFFDC..0x1FFFF5`):** añadido Hook 3 sobre `0x01578E` (`jsr 0x01B14A`, verificado al byte): con cheat OFF ejecuta exactamente el comprobador original; con cheat ON (`$A130DC != 0`) salta a `0x0157D0` abriendo al instante cualquier puerta azul de rayos (`P1-02`), enemigos, llaves o sellos (`P1-05`).
  2. **APK Fase 8Z3 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8Z3`, `Thor 8Z3`, `Light 8Z3` y artefacto `sol-luz-leyenda-fase8z3-debug.apk` (`versionCode = 101`, `versionName = "0.9.28-fase8z3"`, commit `3fd2512`). Verificadas OK las puertas blocadas (`P1-05`); las puertas de rayos/bombas usan el objeto puerta azul `0x0138A4`.
- **Fase 8Z4 (en curso — Hook 4 en `0x0138A8` sobre el objeto puerta azul deslizante de *Light Crusader*):**
  1. **`core/src/rom.cpp` (`0x1FFCC0..0x1FFCDF`):** añadido Hook 4 verificado en `0x0138A8` (`bsr 0x0138FA; bcc 0x0138CA`): con cheat OFF ejecuta el original; con cheat ON (`$A130DC != 0`) salta directo a `0x0138CA` eliminando al instante cualquier puerta azul de rayos (`P1-02`), bombas/explosiones, enemigos o interruptores al entrar en la sala.
  2. **APK Fase 8Z4 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8Z4`, `Thor 8Z4`, `Light 8Z4` y artefacto `sol-luz-leyenda-fase8z4-debug.apk` (`versionCode = 102`, `versionName = "0.9.29-fase8z4"`, commit `3f98a35`). Confirmado en la tabla de objetos de `P1-02` que las puertas reales son `0xB013`/`0xB00C`/`0xB00D` generadas en `0x006F86`.
- **Fase 8Z5 (en curso — solución raíz en el spawner de sala `0x006F86` de *Light Crusader*):**
  1. **`core/src/rom.cpp` (`0x1FFCC0..0x1FFCF3`):** sustituido el Hook 4 de `0x0138A8` por un hook verificado al byte en el generador oficial de objetos de sala `0x006F86`: con cheat OFF ejecuta exactamente el original; con cheat ON (`$A130DC != 0`) omite generar `0xB013` (34 puertas azules de rayos/enemigos/llaves), `0xB00C` (77 puertas de rejas/explosiones), `0xB00D` (10 compuertas selladas) y `0xB015` (61 bloqueos «Puerta blocada.»).
  2. **APK Fase 8Z5 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 8Z5`, `Thor 8Z5`, `Light 8Z5` y artefacto `sol-luz-leyenda-fase8z5-debug.apk` (`versionCode = 103`, `versionName = "0.9.30-fase8z5"`, commit `cd97c00`). **VERIFICADO OK AL 100 % EN ANDROID:** *Light Crusader* completado y verificado al 100 % en `1:1` (cero fallos detectados). **LOS 3 JUEGOS DE LA TRILOGÍA QUEDAN CERRADOS DEFINITIVAMENTE AL 100 % EN `4:3`, `16:9`, `8:7` Y `1:1`.**
  5. **Decisiones guardadas para futuras fases de Fase 8 (acordadas con el usuario):**
     - **Sistema de logros offline — Opción C (Híbrida, estilo PS5/Switch):**
       - Basado en los retos/sets de RetroAchievements de *Soleil*, *The Story of Thor* y *Light Crusader*, traducidos al castellano y con *triggers* en C++ calibrados directamente sobre las direcciones RAM/SRAM reales de nuestras 3 ROMs europeas/españolas (pausándose automáticamente si hay trucos/Modo Dios activos).
       - **Visual:** medalla personalizada apagada mientras el logro está bloqueado; al desbloquearlo salta notificación flotante (~3 s) sin pausar y guarda automáticamente una **captura en miniatura del fotograma exacto** en local (0 material con copyright en GitHub); en la vitrina se muestra la medalla (bronce/plata/oro/platino) + la captura real del momento con fecha y hora.
     - **Perfil con `@usuario` de Telegram + compartir logros:**
       - Perfil local con el `@usuario` de Telegram del jugador y botón «Compartir logros» que genera una tarjeta visual PNG con su `@usuario`, progreso de los 3 juegos y medallas para compartir directamente por Telegram (sin servidores).
     - **Exportar / Importar progreso entre consolas (`.sllbackup`):**
       - Archivo único exportable/importable entre RG Rotate, Retroid Pocket Classic y Retroid Pocket DUO (por Telegram Mensajes Guardados, Drive, SD o USB) con las 3 partidas SRAM, futuros Save States, perfil `@usuario`, logros desbloqueados (con fusión inteligente para no perder logros) y sus miniaturas.
     - **Diseño visual definitivo del Launcher y Menú en partida (*La Trinidad Dorada*) — APROBADO:**
       - Fondo ilustrado épico de ruinas y rayos dorados (sin personajes con copyright) + **3 medallones esculpidos en piedra y oro** (Sol/ámbar para *Soleil*, Brazalete/rubí para *The Story of Thor*, Espada y Escudo/zafiro para *Light Crusader*) recortados exactamente al anillo dorado exterior sin borde negro (`512×512` PNG transparentes listos).
       - **Distribución adaptativa:** en `16:9` 3 tarjetas verticales lado a lado; en `1:1`, `8:7` y `4:3` **Opción A (3 estandartes horizontales apilados)**. Paneles oscuros semitransparentes con bordes dorados limpios (sin esquinas interiores), aura dinámica del color de cada gema, texto de estado limpio (`ROM lista` sin tecnicismos como `60 Hz` / `127 sprites` / `HUD ES`) y menú superpuesto en partida (`Select`) con el mismo estilo grimorio.

- **Fase 9A (en curso — Diseño visual definitivo «La Trinidad Dorada»: Launcher adaptativo + Menú en partida estilo Grimorio; motor C++ de los 3 juegos 100 % intacto):**
  1. **Recursos gráficos propios de «La Trinidad Dorada» (`android/app/src/main/res/drawable-nodpi/`):**
     - Fondo ilustrado épico de santuario en ruinas con musgo y rayos dorados (`bg_trinidad.jpg`, sin personajes ni texto con copyright) + **3 medallones esculpidos en piedra y oro** recortados al anillo exterior en PNG transparente `512×512` (`medallion_soleil.png` Sol/ámbar, `medallion_thor.png` Brazalete/rubí, `medallion_crusader.png` Espada y Escudo/zafiro), 100 % coherentes con `icono.png`.
  2. **Launcher adaptativo y tema visual (`TrinidadTheme.kt`, `MainActivity.kt`, `NativeEngine.kt`):**
     - En **`16:9` (panorámico, `w/h >= 1.35`)**: 3 tarjetas verticales lado a lado con aura radial del color de cada gema y navegación con cruceta izquierda/derecha + `A`/`Start`.
     - En **`1:1`, `8:7` y `4:3`**: 3 estandartes horizontales apilados con medallón a la izquierda, texto limpio (`ROM lista · Partida guardada` / `ROM lista` / `Sin ROM`, sin tecnicismos) y navegación arriba/abajo (y también izquierda/derecha).
     - Paneles oscuros semitransparentes con bordes dorados limpios (sin esquinas interiores) y escala/aura activa sobre el juego seleccionado.
  3. **Menú en partida superpuesto estilo Grimorio (`MainActivity.kt`, `TrinidadTheme.kt`):**
     - `gameRootLayout` convertido a `FrameLayout` para que el menú (`Select` / `Atrás`) flote superpuesto sobre el juego sin encoger ni mover el `ViewportView`, con bordes dorados, mini-medallón del juego activo y botones estilo piedra tallada/oro metálico conservando todas las funciones actuales (`Debug` aún activo hasta el cierre de Fase 9).
  4. **APK Fase 9A (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9A`, `Thor 9A`, `Light 9A` y artefacto `sol-luz-leyenda-fase9a-debug.apk` (`versionCode = 104`, `versionName = "1.0.0-fase9a"`, commit `67da5d1` con artes originales aprobados).
- **Fase 9B (en curso — Pulido total del Launcher y Menú Grimorio «La Trinidad Dorada»; motor C++ 100 % intacto):**
  1. **Pantalla completa inmersiva 100 % en toda la app (`MainActivity.kt`, `themes.xml`):**
     - Oculta permanentemente las barras superior e inferior de Android en el Launcher, el juego y el Menú Grimorio (sin recortes en `1:1` RG Rotate ni franjas de sistema).
  2. **Adaptación automática de resolución en doble pantalla (`MainActivity.kt`):**
     - Lee `windowManager.currentWindowMetrics.bounds` (en lugar de `maximumWindowMetrics`) y activa modo `Auto` por defecto; al cambiar de pantalla (ej. `16:9` ↔ `4:3` en Retroid Pocket DUO) adapta automáticamente tanto el Launcher como la relación de aspecto del juego (manteniendo selector `Auto / 4:3 / 16:9 / 8:7 / 1:1` en el Grimorio).
  3. **Menú en partida estilo Grimorio centrado + «Continuar partida» en Launcher (`MainActivity.kt`, `TrinidadTheme.kt`):**
     - Sustituye las dos barras antiguas de Debug por un panel modal Grimorio centrado sobre la partida pausada/oscurecida (navegable con mando y táctil): `▶ Reanudar partida`, `Controles del juego`, `BSO`, `Sonido`, `Táctil`, `Relación de aspecto`, `Reiniciar juego`, `Debug` (temporal) y **`Volver al menú principal`** (retirados `Juegos` y `Salir` de dentro del juego).
     - Al volver al Launcher, la partida queda suspendida en memoria (guardando SRAM) y aparece **`▶ Continuar partida · <Juego>`** (y botón `Continuar` en su tarjeta) para reanudar exactamente en el mismo fotograma.
  4. **Controles en dos niveles + BSO por juego desde el Launcher (`MainActivity.kt`, `BsoPlayer.kt`):**
     - Botón **`Controles`** en el pie del Launcher para mapear globalmente `A/B/C/X/Y/Z/Mode/Start/Menú` compartido por los 3 juegos; dentro del Grimorio de cada juego, **`Controles del juego`** permite reasignar cada acción concreta (`Espada`, `Saltar`, `Magia`, `Mapa`, `Inventario`, etc.) de forma independiente por juego.
     - Botón **`BSO` / `BSO♪`** añadido junto a `ROM` en cada tarjeta del Launcher para configurar carpetas `.ogg` y volumen por juego directamente sin entrar en partida.
  5. **APK Fase 9B (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9B`, `Thor 9B`, `Light 9B` y artefacto `sol-luz-leyenda-fase9b-debug.apk` (`versionCode = 105`, `versionName = "1.0.1-fase9b"`, commit `5f5bd70`).
- **Fase 9C (en curso — Estética Grimorio total, navegación 100 % con mando, acciones exactas y mando táctil Mega Drive; motor C++ 100 % intacto):**
  1. **Diálogos estilo Grimorio «La Trinidad Dorada» (`GrimoireDialog.kt`, `MainActivity.kt`):**
     - Sustituidos todos los diálogos grises de Android (Controles globales, Controles por juego, Capturar botón físico, BSO Híbrida y Confirmar reinicio) por modales Grimorio oscuros con borde dorado, título en serif, fullscreen inmersivo preservado y navegación completa con cruceta/stick + `A`/`B`.
  2. **Navegación 100 % con mando físico en Launcher y Menú Grimorio (`MainActivity.kt`):**
     - En el Launcher se puede navegar con cruceta/stick entre `▶ Continuar partida`, los 3 juegos (`A`/`Start` Jugar, `X` ROM, `Y` BSO) y el pie (`Controles` y `Salir de la app`).
     - En el Menú Grimorio en partida se navegan todos los botones con cruceta/stick + `A`/`Start` (y `B`/`Select` para reanudar) con resaltado dorado instantáneo.
  3. **Asistente único `A → B → C → X → Y → Z` y acciones exactas por juego (`MainActivity.kt`):**
     - Unificado el asistente global en una sola opción de 6 pasos (`Paso 1/6..6/6`).
     - Corregidas al 100 % las acciones reales por juego: *Soleil* (`A` Habilidad Animal 1, `B` Espada / Acción / Hablar, `C` Saltar / Habilidad Animal 2), *The Story of Thor* (`X` Objetos, `Y` Armas, `Z` Mapa, `A` Espíritu, `B` Atacar/Hablar/Coger, `C` Saltar) y *Light Crusader* (`A` Espada, `B` Usar/Acción/Magia, `C` Saltar, `X` Mapa, `Y` Inventario, `Z` Magia).
  4. **Controles táctiles estilo mando real de Mega Drive (`TouchControlsView.kt`):**
     - Cruceta circular con aro cóncavo y 4 flechas triangulares grabadas, botones `A/B/C` negros brillantes en arco abajo, `X/Y/Z` gris plata más pequeños en arco arriba (6 botones), botón `START` azul-lavanda con etiqueta superior y `MODE` discreto.
  5. **APK Fase 9C (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9C`, `Thor 9C`, `Light 9C` y artefacto `sol-luz-leyenda-fase9c-debug.apk` (`versionCode = 106`, `versionName = "1.0.2-fase9c"`, commit `2045a45`).
- **Fase 9D (en curso — Pulido fino de controles por acción, diálogos Grimorio, submenú de pantalla y mando táctil Mega Drive; motor C++ 100 % intacto):**
  1. **Acciones oficiales verificadas 1:1 en los 3 juegos (`MainActivity.kt`):**
     - ***Soleil*:** `A` Espada / Hablar / Acción · `B` Saltar · `C` Habilidad Animal.
     - ***The Story of Thor*:** `A` Invocar / Magia Espíritu · `B` Atacar / Hablar / Coger · `C` Saltar / Esquivar · `X` Mapa · `Y` Menú Armas · `Z` Menú Objetos.
     - ***Light Crusader*:** `A` Magia · `B` Espada / Hablar · `C` Saltar · `X` Mapa · `Y` Inventario · `Z` Menú Magia.
  2. **Botón `Cerrar` navegable con mando y en color rubí diferenciado (`GrimoireDialog.kt`):**
     - Incluido dentro del ciclo de navegación por cruceta/stick en todos los diálogos de lista, con tono granate/rubí y borde dorado brillante al enfocarlo.
  3. **Submenú limpio de Relación de aspecto (`MainActivity.kt`):**
     - Sustituidos los 5 botones directos en el Grimorio por un único botón **`Pantalla: Auto (16:9)`** que abre el selector Grimorio `Auto / 4:3 / 16:9 / 8:7 / 1:1`.
  4. **Mando táctil fiel al Mega Drive real + botón `MENÚ` discreto (`TouchControlsView.kt`, `MainActivity.kt`):**
     - Retirado `MODE`; añadido botón discreto **`MENÚ`** en la esquina superior derecha para abrir el Menú Grimorio.
     - Letras de `A/B/C` y `X/Y/Z` inclinadas (`-22°`) siguiendo el arco real del mando de Mega Drive, y **4 flechitas triangulares grabadas en las diagonales** de la cruceta circular.
  5. **APK Fase 9D (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9D`, `Thor 9D`, `Light 9D` y artefacto `sol-luz-leyenda-fase9d-debug.apk` (`versionCode = 107`, `versionName = "1.0.3-fase9d"`, commit `abf696f`).
- **Fase 9E (en curso — Pulido UX final de Launcher y Menú Grimorio; motor C++ 100 % intacto):**
  1. **Navegación 2D orgánica en el Menú Grimorio (`MainActivity.kt`):**
     - Arriba/Abajo sube y baja entre filas conservando columna; Izquierda/Derecha cambia entre botones de la misma fila (`Controles del juego ↔ BSO♪`, `Reiniciar juego ↔ Debug`).
  2. **Fin definitivo de paneles atenuados (`MainActivity.kt`, `GrimoireDialog.kt`):**
     - Desactivado `defaultFocusHighlightEnabled` (Android 8+) y el foco nativo en tarjetas, paneles y botones gestionados por nuestro resaltado dorado explícito.
  3. **Cursor inteligente al mapear botón a botón (`GrimoireDialog.kt`, `MainActivity.kt`):**
     - `GrimoireDialog.showList` admite `initialSelection`: al mapear un botón, el menú avanza automáticamente a la siguiente fila asignable sin volver al inicio, mostrando además la tecla global efectiva en `Controles del juego`.
  4. **Menú Grimorio más limpio (`MainActivity.kt`):**
     - Retirados `Sonido: ON/OFF` y `Táctil: ON/OFF` (el táctil sigue apareciendo/ocultándose automáticamente al tocar pantalla o mando físico).
  5. **APK Fase 9E (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9E`, `Thor 9E`, `Light 9E` y artefacto `sol-luz-leyenda-fase9e-debug.apk` (`versionCode = 108`, `versionName = "1.0.4-fase9e"`, commit `0db5e03`). Verificados OK: controles de los 3 juegos, navegación 2D orgánica y cursor inteligente.
- **Fase 9F (en curso — Eliminación definitiva del velo gris de foco en toda la app; motor C++ 100 % intacto):**
  1. **Desactivación global de `defaultFocusHighlightEnabled` (`themes.xml`, `MainActivity.kt`, `GrimoireDialog.kt`):**
     - Añadido `<item name="android:defaultFocusHighlightEnabled">false</item>` al tema `Theme.SoleilRecomp` y aplicado `disableSystemHighlight` a todos los `ScrollView` del Launcher y de `GrimoireDialog`, eliminando definitivamente el velo gris sobre la pantalla del Launcher y sobre la lista de botones de mapeo.
  2. **APK Fase 9F (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9F`, `Thor 9F`, `Light 9F` y artefacto `sol-luz-leyenda-fase9f-debug.apk` (`versionCode = 109`, `versionName = "1.0.5-fase9f"`, commit `c6eb992`). Verificado OK: desaparición total del velo gris.
- **Fase 9G (en curso — Pulido final de contraste, guía Aceptar/Cancelar, sincronización de controles y área táctil MENÚ; motor C++ 100 % intacto):**
  1. **Botón `BSO` / `BSO♪` sin relleno amarillo (`MainActivity.kt`):**
     - Siempre en piedra oscura elegante (texto verde `#4ADE80` para `BSO♪` activa, marfil para `BSO`), evitando que parezca seleccionado.
  2. **Foco inconfundible en `▶ Reanudar partida` (`MainActivity.kt`):**
     - Al seleccionarlo muestra borde luminoso blanco-marfil de `3dp` (`#FFFBEB`) y escala `1.03x` (frente a `alpha 0.86` sin seleccionar), perfectamente distinguible también en *Soleil*.
  3. **Sincronización automática al mapear globales desde el Launcher (`MainActivity.kt`):**
     - Al mapear o restablecer botones globales desde el Launcher, se restablecen automáticamente los overrides por acción de los 3 juegos.
  4. **Guía en vivo `Aceptar / Cancelar` por juego (`MainActivity.kt`):**
     - Etiquetas `Aceptar` / `Cancelar` en las acciones de los 3 juegos + subtítulo dinámico en `Controles de <Juego>` mostrando en vivo las teclas físicas efectivas (`En menús · Aceptar: X · Cancelar: Y`).
  5. **Área táctil amplia para el botón `MENÚ` (`TouchControlsView.kt`):**
     - Botón ligeramente más cómodo y zona táctil expandida `menuHitRect` hasta la esquina superior derecha para responder al instante.
  6. **APK Fase 9G (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9G`, `Thor 9G`, `Light 9G` y artefacto `sol-luz-leyenda-fase9g-debug.apk` (`versionCode = 110`, `versionName = "1.0.6-fase9g"`, commit `0ef4cb6`).
- **Fase 9H (en curso — Pastilla flotante in-game `Aceptar / Atrás` en menús + borde limpio en `Reanudar partida`):**
  1. **Detección de solo lectura `isInGameMenuActive()` (`vdp.h/cpp`, `engine.h/cpp`, `jni_bridge.cpp`, `NativeEngine.kt`):**
     - Detecta automáticamente cuándo cualquiera de los 3 juegos muestra su selector de partida o un menú en partida (*Soleil* `menuWallMode_ != None`, *The Story of Thor* `($10AE == 0x08 && HP == 0) || $10AE == 0x0C`, *Light Crusader* selector `0x0C..0x18`, pausa `0x20` / `$EA06 == 0x14` o ventana menú completa), sin modificar ni un píxel del motor.
  2. **Pastilla flotante discreta abajo en menús in-game (`MainActivity.kt`):**
     - Muestra `[X] Aceptar · [Y] Atrás` en pequeño con las teclas físicas efectivas configuradas por el jugador (cambiando en vivo si se remapean) y desaparece automáticamente al volver al juego (si el mando táctil está activo, sube arriba para no chocar con `START`).
  3. **Borde limpio sin recortes en `▶ Reanudar partida` (`MainActivity.kt`):**
     - Retirado `scaleX/scaleY = 1.03f` para que el borde blanco-marfil de `3dp` quede 100 % redondeado y simétrico a izquierda y derecha.
  4. **APK Fase 9H (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9H`, `Thor 9H`, `Light 9H` y artefacto `sol-luz-leyenda-fase9h-debug.apk` (`versionCode = 111`, `versionName = "1.0.7-fase9h"`, commit `ac2e960`). Verificados OK: botón táctil `MENÚ`, resplandor `Reanudar partida` y tamaño/posición de la pastilla flotante.
- **Fase 9I (en curso — Ajuste fino de pastilla flotante por juego y asistente secuencial en Controles del juego):**
  1. **Detección exacta en *The Story of Thor* y *Light Crusader* (`core/src/vdp.cpp`):**
     - ***The Story of Thor*:** desaparece al 100 % durante gameplay normal y solo se muestra en selector de diario (`$10AE==0x08 && HP==0`) o menús/pausa (`$185E != 0`, `$1983 != 0` o capa Window `R18`).
     - ***Light Crusader*:** cubre el menú de pausa y todos sus submenús (`$EA06 == 0x14..0x1A`) y los diálogos `SI / NO` como `¿Guardar?` (`$EBAA` bit 6).
  2. **Pastilla flotante adaptada por juego (`MainActivity.kt`):**
     - ***Soleil*:** solo `[Botón] Aceptar`.
     - ***Light Crusader*:** Aceptar en `PadBits.C` (botón `A` físico del usuario) y Atrás en `PadBits.B`.
  3. **Asistente secuencial por juego y retirada de «Controles globales» dentro de partida (`MainActivity.kt`):**
     - Eliminada la opción `Controles globales` dentro de `Controles de <Juego>` (solo accesible desde el Launcher) y añadida al principio **`★ Configurar todos los controles de <Juego>`** (paso 1/N..N/N).
  4. **APK Fase 9I (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9I`, `Thor 9I`, `Light 9I` y artefacto `sol-luz-leyenda-fase9i-debug.apk` (`versionCode = 112`, `versionName = "1.0.8-fase9i"`, commit `e65cd79`).
- **Fase 9J (en curso — Pastilla flotante contextual multi-modo `getInGameMenuHintMode()` en los 3 juegos):**
  1. **Detección multi-modo (`vdp.h/cpp`, `engine.h/cpp`, `jni_bridge.cpp`, `NativeEngine.kt`, `MainActivity.kt`):**
     - ***Soleil* (`1`):** `[Aceptar]`.
     - ***The Story of Thor* (`2`):** `[Aceptar] · [Atrás]` en Selector de Diario (`!thorCtx_.active`), Diario (`Start`), Mapa, Armas y Objetos, desapareciendo al 100 % en gameplay.
     - ***Light Crusader*:** `MENU` principal y accesos directos Inventario/Magia sin padre (`3`) → `[Aceptar] · [START] Volver`; `MAPA` (`4`) → `[START] Volver`; submenús desde `MENU`, selector `INICIO`/`SELECCIONAR` y diálogos `¿Guardar? [SI]/[NO]` (`$EB88`/`$EB8A`, `2`) → `[Aceptar] · [Atrás]`.
  2. **APK Fase 9J (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9J`, `Thor 9J`, `Light 9J` y artefacto `sol-luz-leyenda-fase9j-debug.apk` (`versionCode = 113`, `versionName = "1.0.9-fase9j"`, commit `02a76a4`).
- **Fase 9K (en curso — Precisión 100 % de la pastilla flotante en *The Story of Thor* y *Light Crusader*):**
  1. ***The Story of Thor* (`core/src/vdp.cpp`):**
     - Detecta la bandera oficial de menú/pausa **`$FF185D`** (limpiada al salir en `0x3EC4`), mostrando `[Aceptar] · [Atrás]` en el Selector de Diario y en **todos** los menús en partida (`Start` vertical, `Weapon`, `Item`, `Map`, `Diary`), desapareciendo al 100 % en gameplay.
  2. ***Light Crusader* (`core/src/vdp.cpp`, `MainActivity.kt`):**
     - Retirado `mainMode == 0x000C` (pantalla de título `PRESS START`).
     - Lee la profundidad real de la pila de menús **`$FFEC12`** (`0` = raíz, `4+` = submenú) y la pantalla activa **`$FFEC14 + depth`**: `MENU` y accesos directos `INVENTARIO`/`MAGIA` → `[Aceptar] · [START] Volver`; submenús desde `MENU` → `[Aceptar] · [Atrás]`; `MAPA` por acceso directo → `[START] Volver`; `MAPA` desde `MENU` → solo `[Atrás]` (modo `5`).
  3. **APK Fase 9K (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9K`, `Thor 9K`, `Light 9K` y artefacto `sol-luz-leyenda-fase9k-debug.apk` (`versionCode = 114`, `versionName = "1.0.10-fase9k"`, commit `1aeaa12`). **VERIFICADO OK AL 100 % EN ANDROID.**
- **Fase 9L (en curso — Submenú BSO Híbrida 100 % navegable con mando físico):**
  1. **Diálogo BSO navegable en 2D (`GrimoireDialog.kt`, `MainActivity.kt`):**
     - Cruceta/stick navega entre `Original (MD) ↔ Remasterizada (.ogg)`, `Volumen BSO` (Izquierda/Derecha ajusta `±5 %` en vivo) y los botones inferiores (`Quitar carpeta`, `Elegir carpeta .ogg`, `Cerrar` en rubí); `A`/`Start` activa y `B`/`Atrás` cierra.
  2. **APK Fase 9L (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9L`, `Thor 9L`, `Light 9L` y artefacto `sol-luz-leyenda-fase9l-debug.apk` (`versionCode = 115`, `versionName = "1.0.11-fase9l"`, commit `72c1c14`).
- **Fase 9M (en curso — Save States: Guardado rápido con 5 ranuras por juego y miniaturas en el Menú Grimorio; motor de los 3 juegos 100 % intacto):**
  1. **Serialización binaria completa en C++ (`state_stream.h`, `cpu_68k.h/cpp`, `psg.h/cpp`, `audio.h/cpp`, `vdp.h/cpp`, `memory_bus.h/cpp`, `engine.h/cpp`):**
     - Guarda y restaura atómicamente todo el hardware Mega Drive (68000 Musashi, 64 KB Work RAM, 8 KB SRAM, SAT extendida de 127 sprites de Thor, 64 KB VRAM, CRAM, VSRAM, registros VDP, Z80 + 8 KB Z80 RAM, YM2612 vía `ymfm_saved_state` + timers, PSG SN76489 y estado BGM), con cabecera `SLLSTATE` verificada por `GameId`, checksum de ROM y hash FNV-1a antes de modificar la consola.
     - Respeta la relación de aspecto actual y la preferencia de BSO remasterizada/original del usuario, resincronizando automáticamente la pista `.ogg` correspondiente al cargar.
  2. **Gestor de 5 ranuras con miniaturas y diálogo Grimorio (`SaveStateManager.kt`, `GrimoireDialog.kt`, `ViewportView.kt`, `MainActivity.kt`, `jni_bridge.cpp`, `NativeEngine.kt`):**
     - 5 ranuras independientes por juego guardadas de forma atómica (`savestates/<juego>/slot_1..5.sllstate` + `.png`) con captura del fotograma exacto y fecha/hora.
     - Botón **`Guardado rápido (5 ranuras)`** en el Menú Grimorio: pulsar en ranura libre guarda al instante; pulsar en ranura ocupada ofrece `▶ Cargar partida` (preseleccionado), `Guardar / sobrescribir aquí` y `Borrar ranura`, 100 % navegable con mando y táctil.
  3. **APK Fase 9M (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9M`, `Thor 9M`, `Light 9M` y artefacto `sol-luz-leyenda-fase9m-debug.apk` (`versionCode = 116`, `versionName = "1.0.12-fase9m"`, commit `6dd9da2`). Verificados OK guardado y carga.
- **Fase 9M2 (en curso — Pulido de Save States: botón `Cerrar` sin recortes en `16:9`/`4:3` y continuidad exacta de BSO remasterizada al cargar):**
  1. **Altura adaptativa en diálogo Save States (`GrimoireDialog.kt`):**
     - Filas ligeramente más estilizadas (`80×46dp` de miniatura) y límite dinámico de altura del `ScrollView` calculado respecto al alto real de pantalla (`screenH - 165dp`), evitando cualquier recorte del botón `Cerrar` en `16:9`, `4:3`, `8:7` y `1:1`.
  2. **Continuidad exacta de BSO remasterizada (`.ogg`) al cargar ranura (`BsoPlayer.kt`, `SaveStateManager.kt`, `MainActivity.kt`):**
     - Guarda `bsoTrackId` y el milisegundo exacto (`bsoElapsedMs`) en `slot_X.meta` y lo restaura mediante `BsoPlayer.prepareRestoreTrackPosition(...)` al cargar, reanudando la música `.ogg` justo donde se guardó.
  3. **APK Fase 9M2 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9M2`, `Thor 9M2`, `Light 9M2` y artefacto `sol-luz-leyenda-fase9m2-debug.apk` (`versionCode = 117`, `versionName = "1.0.13-fase9m2"`, commit `6f0aad7`). **VERIFICADO OK AL 100 % EN ANDROID (Save States cerrados).**
- **Fase 9M3 (en curso — Música propia SUNO integrada en el Launcher + pastilla flotante de *Light Crusader* solo en diálogos interactivos):**
  1. **Música épica integrada en el Launcher (`LauncherMusicPlayer.kt`, `res/raw/launcher_theme.mp3`, `MainActivity.kt`, `.gitignore`, `android-apk.yml`):**
     - Integrado el tema original del usuario (`Main_Theme.mp3` → `res/raw/launcher_theme.mp3`, única excepción permitida en `.gitignore` y CI manteniendo intacta la protección anti-BSO/anti-ROM).
     - Reproducción en bucle con fundido suave (`fade-in` 650 ms al mostrar el Launcher, `fade-out` 400 ms al entrar a un juego), pausa automática al minimizar y botón **`♪ Música` / `♪ Silencio`** en el pie del Launcher (navegable con mando y táctil).
  2. **Pastilla flotante de *Light Crusader* solo en diálogos interactivos (`core/src/vdp.cpp`):**
     - Retirados `$EB88`/`$EB8A` (que saltaban en cualquier diálogo normal de NPC) y conservado únicamente `$EBAA bit 6` (diálogos `SI / NO`, `¿Guardar?`, tiendas/elecciones).
  3. **APK Fase 9M3 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9M3`, `Thor 9M3`, `Light 9M3` y artefacto `sol-luz-leyenda-fase9m3-debug.apk` (`versionCode = 118`, `versionName = "1.0.14-fase9m3"`, commit `e5c1526`). Música del Launcher verificada OK; `$EBAA bit 6` no cubría el bucle `SI/NO`.
- **Fase 9M4 (commit `44570f5`, VERIFICADA AL 100 % EN ANDROID — Detección exacta por estado de máquina de los diálogos `SI/NO` y selectores en *Light Crusader*):**
  1. **`core/src/vdp.cpp`:** inspecciona el estado (`+0x08`) del objeto cuadro de texto activo (`$EB88`/`$EB8A`, tabla `0x007F94`): solo los estados `0x0E..0x12` (`SI / NO`) y `0x14..0x18` (selectores interactivos) muestran la pastilla `[Aceptar] · [Atrás]`, ocultándola al 100 % en diálogos normales de NPC (`0x00..0x0C`, `0x1A..0x20`).
  2. **APK Fase 9M4 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9M4`, `Thor 9M4`, `Light 9M4` y artefacto `sol-luz-leyenda-fase9m4-debug.apk` (`versionCode = 119`, `versionName = "1.0.15-fase9m4"`, commit `44570f5`). **VERIFICADO OK AL 100 % EN ANDROID.**
- **Fase 9N (en curso — Filtros visuales CRT / Scanlines / LCD / Suave sin moiré + Vibración háptica contextual opcional; motor gráfico/audio de los 3 juegos 100 % intacto):**
  1. **Filtros visuales acelerados por GPU sin moiré (`ViewportView.kt`, `MainActivity.kt`):**
     - 5 modos seleccionables en vivo desde el Menú Grimorio (**`Filtro: Nítido / Scanlines / CRT / LCD / Suave`**) y guardados en `SharedPreferences`:
       - **Nítido (Original):** píxel perfecto sin filtros.
       - **Scanlines suaves:** líneas horizontales alineadas en coma flotante a cada línea nativa (`224p`/`280p`/`320p`) con compensación de brillo (`+7 %`) y cero moiré en `1:1`, `8:7`, `4:3` y `16:9`.
       - **CRT Clásico (TV / PVM):** suavizado fósforo + scanlines + rejilla vertical tipo aperture grille + viñeta sutil + compensación cálida preservando negros puros AMOLED.
       - **Matriz LCD retro:** rejilla fina horizontal y vertical alineada a cada píxel nativo estilo consola portátil.
       - **Suavizado bilineal:** escalado suave sin líneas de barrido.
     - Tiras cacheadas (`1×H` / `W×1`, ~12 KB totales, 0 asignaciones por fotograma) sin alterar las miniaturas de Save States.
  2. **Vibración háptica contextual opcional (`HapticFeedbackManager.kt`, `AndroidManifest.xml`, `TouchControlsView.kt`, `memory_bus.h/cpp`, `engine.h/cpp`, `jni_bridge.cpp`, `NativeEngine.kt`, `MainActivity.kt`):**
     - 4 niveles desde el Menú Grimorio (**`Vibración: Off / Suave / Media / Fuerte`**, desactivada por defecto y con pulso de prueba instantáneo al elegir nivel).
     - Telemetría estrictamente de solo lectura (`getHapticTelemetry()`) sobre las direcciones reales de vida/magia de los 3 juegos: vibra al recibir daño, doble pulso intenso en K.O., pulso suave al curarse o usar magia/espíritu (en *Thor*) y micro-clic táctil al pulsar los botones en pantalla (suprimida automáticamente en menús, cambios de sala, carga de Save States y avance rápido).
  3. **APK Fase 9N (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9N`, `Thor 9N`, `Light 9N` y artefacto `sol-luz-leyenda-fase9n-debug.apk` (`versionCode = 120`, `versionName = "1.0.16-fase9n"`, commit `dfe9293`). Primera prueba en Android: suavizado OK; filtros CRT/Scanlines/LCD demasiado sutiles (moiré en LCD en Classic) y vibración bloqueada en Android 14 / motores de mando integrado.
- **Fase 9N2 (en curso — Vibración háptica real para consolas Android + Filtros marcados sin moiré + nuevo CRT Curvo TV de tubo):**
  1. **Vibración háptica reparada (`HapticFeedbackManager.kt`):**
     - Envía la vibración a **todos los motores disponibles**: motores de mandos integrados/físicos (`InputDevice.vibratorManager` / `InputDevice.vibrator`) + motor principal del sistema.
     - Usa `VibrationAttributes.USAGE_MEDIA` (Android 13+) y `AudioAttributes.USAGE_GAME` (Android 8–12) para evitar que Android 14 silencie la vibración cuando el feedback táctil del sistema está desactivado, con duraciones reales para motores ERM/LRA (`28–145 ms`).
  2. **Filtros visuales bien marcados y 100 % libres de moiré (`ViewportView.kt`):**
     - Periodo **entero exacto** en píxeles de pantalla para **Scanlines clásicas**, **Matriz LCD retro** (celdas cuadradas más grandes y legibles de `4..8 px`, cero moiré en Retroid Pocket Classic `1240×1080`) y **CRT Plano (PVM / Trinitron)** con contraste claramente visible y compensación de brillo AMOLED.
     - **Nuevo filtro `CRT Curvo (TV de tubo)`:** curvatura real de tubo mediante `drawBitmapMesh` (curva tanto la imagen como las scanlines y la rejilla fósforo), esquinas redondeadas de televisor de tubo con bisel negro y viñeta profunda.
  3. **APK Fase 9N2 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9N2`, `Thor 9N2`, `Light 9N2` y artefacto `sol-luz-leyenda-fase9n2-debug.apk` (`versionCode = 121`, `versionName = "1.0.17-fase9n2"`, commit `5dbff8b`). Vibración operativa en ambas consolas; los filtros 2D por Canvas lavaban/alteraban los colores frente a shaders reales de RetroArch.
- **Fase 9N3 (en curso — Shaders GLSL reales en OpenGL ES 2.0 estilo RetroArch + Vibración háptica completa de combate, cajas, espada, magia y Modo Dios):**
  1. **Renderizador OpenGL ES 2.0 con shaders GLSL reales (`RetroShaders.kt`, `ViewportView.kt`, `MainActivity.kt`):**
     - `ViewportView` migrado a `GLSurfaceView` (GLES 2.0, `RENDERMODE_WHEN_DIRTY`, 0 asignaciones/frame, 60 fps VSync intacto) con 6 shaders reales inspirados en RetroArch (`zfast-crt`, `crt-geom`, `zfast-lcd`):
       - **Nítido (`GL_NEAREST`)** y **Suavizado bilineal (`GL_LINEAR`)**.
       - **Scanlines clásicas** y **CRT Plano (PVM / Trinitron):** interpolación subpíxel nítida (*Quilez sharp-bilinear*), corrección gamma real (`2.2 → 1/2.2`), scanlines dependientes de luminancia (los colores brillantes mantienen toda su viveza sin quemarse) y máscara RGB *aperture grille* de energía neutra (promedio `1.00`, cero tinte).
       - **CRT Curvo (TV de tubo):** distorsión de barril real en GPU + esquinas redondeadas por SDF suavizado + borde de cristal sutil.
       - **Matriz LCD retro (`zfast-lcd`):** rejilla alineada 1:1 a cada píxel nativo con antialiasing adaptativo a `uOutSize / uTexSize` (cero moiré y colores 100 % fieles).
  2. **Vibración háptica ampliada (`audio.h/cpp`, `memory_bus.h/cpp`, `HapticFeedbackManager.kt`):**
     - Registra `godModeDamageSeq_` antes de rellenar vida en Modo Dios (recibir daño vibra también con Modo Dios activo).
     - Conecta los comandos SFX reales de los 3 juegos (`handleSoleilSoundCommand`, `handleThorSoundCommand`, `handleLightCrusaderSoundCommand`) con filtro anti-bleep de texto y diálogos para vibrar al golpear enemigos, romper cajas/arbustos, cargar/lanzar espada en *Soleil* y lanzar magia/espíritus.
  3. **APK Fase 9N3 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9N3`, `Thor 9N3`, `Light 9N3` y artefacto `sol-luz-leyenda-fase9n3-debug.apk` (`versionCode = 122`, `versionName = "1.0.18-fase9n3"`, commit `b5c59a5`). Gran mejora visual con GLSL; afinamos CRT curvo/colorimetría, filtros por juego, vuelta directa al juego y vibración quirúrgica por juego en 9N4.
- **Fase 9N4 (en curso — Pulido final de shaders CRT, UX de menús y vibración quirúrgica por juego):**
  1. **Shaders CRT con calidez/glow de tele de tubo y curvatura más suave (`RetroShaders.kt`):**
     - Ambos CRT (`CRT Plano` y `CRT Curvo`) añaden halación/glow horizontal sutil de fósforo y colorimetría cálida tipo Trinitron 90s sin quemar ni lavar colores.
     - `CRT Curvo` suaviza la distorsión de barril (`0.24 → 0.145`) y esquinas (`0.11 → 0.075`) para un acabado cómodo que no marea.
  2. **Filtros visuales independientes por juego + vuelta automática al juego (`MainActivity.kt`):**
     - Cada juego (*Soleil*, *The Story of Thor*, *Light Crusader*) guarda y carga su propio filtro visual (`visual_filter_v1_<JUEGO>`).
     - Al elegir un filtro visual o aplicar cualquier cheat/opción en `Debug`, la app vuelve automáticamente al juego (`setFullscreen(true)`).
  3. **Vibración háptica quirúrgica en los 3 juegos (`audio.h/cpp`, `memory_bus.h/cpp`, `HapticFeedbackManager.kt`):**
     - **Golpes a enemigos en los 3 juegos:** detectados directamente vía `0xA130DE` (el hook de daño real a enemigos/objetivos de *Soleil*, *The Story of Thor* y *Light Crusader*), garantizando vibración al golpear enemigos en los 3 juegos y cero vibración al correr en *Thor*.
     - ***Soleil*:** excluidos `0x60` (tocar hierba), `0x47` (monedas) y `0x42` (salto); pulso leve al cortar hierba/arbustos (`0x43`) y **vibración continua** mientras se carga la espada (`0x5F`) hasta lanzarla (`0x5E`).
  4. **APK Fase 9N4 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9N4`, `Thor 9N4`, `Light 9N4` y artefacto `sol-luz-leyenda-fase9n4-debug.apk` (`versionCode = 123`, `versionName = "1.0.19-fase9n4"`, commit `3282154`). Filtros CRT/LCD verificados muy bien; faltaba marco CRT, limpiar nombres, optimizar 60 fps en Classic (`1240×1080`) y corregir telemetría de mazmorras en *Light Crusader*, invocación en *Thor* y suavidad de carga/golpes en *Soleil*.
- **Fase 9N5 (en curso — Nombres limpios + `CRT CURVO CON MARCO` + fluidez 60 fps Classic + vibración completa en los 3 juegos):**
  1. **7 filtros con nombres limpios y nuevo `CRT CURVO CON MARCO` (`RetroShaders.kt`, `ViewportView.kt`, `MainActivity.kt`):**
     - Lista limpia sin texto extra: **`NÍTIDO`**, **`SUAVIZADO`**, **`SCANLINES`**, **`LCD GRID`**, **`CRT`**, **`CRT CURVO`** y **`CRT CURVO CON MARCO`** (marco retro de televisor biselado en 3D con sombra interior y LED verde de encendido en GPU).
  2. **Fluidez 60 fps restaurada en Retroid Pocket Classic (`ViewportView.kt`, `RetroShaders.kt`):**
     - Gamma rápida (`x*x` / `sqrt` en lugar de `pow()` por píxel) + **triple búfer sin bloqueos** (`writeBitmap` / `readyBitmap` / `renderBitmap`) para que `SoleilEmuThread` nunca espere a `GLUtils.texSubImage2D` en pantallas de alta resolución (`1240×1080`).
  3. **Vibración corregida en los 3 juegos (`audio.cpp`, `memory_bus.h/cpp`, `HapticFeedbackManager.kt`):**
     - ***Light Crusader*:** admitido `mainMode == 0x0020` (mazmorras!) para golpes a enemigos (`0xA130DE`) y lectura de los 4 elementos mágicos (`$F130..$F133`) al lanzar magias.
     - ***The Story of Thor*:** golpes a enemigos más contundentes (`54–82 ms`) + vibración al invocar espíritu (`$FF1AA4`) o gastar SP (también en Modo Dios).
     - ***Soleil*:** carga de espada mucho más suave (`20–34 ms` a bajo ciclo), golpes a enemigos contundentes (`54–82 ms`) y corte de hierba/rotura de cajas (`34–50 ms`) sin vibrar al tocar hierba ni recoger monedas.
  4. **APK Fase 9N5 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9N5`, `Thor 9N5`, `Light 9N5` y artefacto `sol-luz-leyenda-fase9n5-debug.apk` (`versionCode = 124`, `versionName = "1.0.20-fase9n5"`, commit `4bc9e4e`). Descartado el marco CRT en favor de `CRT CURVO+`; detectado doble VSync causante de tirones en Classic y bloqueos residuales de telemetría en *Light Crusader*.
- **Fase 9N6 (en curso — `CRT CURVO+` + VSync único en `GLThread` para Classic + vibración definitiva en los 3 juegos):**
  1. **`CRT CURVO+` en lugar de marco CRT (`RetroShaders.kt`, `ViewportView.kt`):**
     - Lista definitiva de 7 filtros limpios: **`NÍTIDO`**, **`SUAVIZADO`**, **`SCANLINES`**, **`LCD GRID`**, **`CRT`**, **`CRT CURVO`** y **`CRT CURVO+`** (+10 % más curvatura que `CRT CURVO`).
  2. **Fin definitivo de los tirones en Retroid Pocket Classic (`ViewportView.kt`):**
     - Emulación integrada directamente dentro de `GLSurfaceView.Renderer.onDrawFrame()` en `RENDERMODE_CONTINUOUSLY`, unificando el VSync en el único `eglSwapBuffers()` de SurfaceFlinger (elimina el desfase de doble VSync `Choreographer` vs `GLThread` en Android 14).
  3. **Vibración afinada en los 3 juegos (`memory_bus.h/cpp`, `HapticFeedbackManager.kt`):**
     - ***Light Crusader*:** telemetría siempre activa en `0x001C`/`0x0020` con respaldo de punteros (`$AA0A` → `$E88C` → `$E88A` → `$F010`) y contador `lcGodMagicSeq_` en Modo Dios para garantizar vibración al **golpear enemigos y lanzar magias**.
     - ***The Story of Thor*:** eliminado el pulso pasivo del drenaje de 1 SP mientras un espíritu está invocado; vibra solo al invocarlo y al realizar acciones/hechizos (`>= 3 SP`).
     - ***Soleil*:** carga de espada aún más delicada (`16–22 ms` cada `240 ms` a amplitud muy baja).
  4. **APK Fase 9N6 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9N6`, `Thor 9N6`, `Light 9N6` y artefacto `sol-luz-leyenda-fase9n6-debug.apk` (`versionCode = 125`, `versionName = "1.0.21-fase9n6"`, commit `3f8e06d`). **Verificados OK:** fluidez 60 fps en Retroid Pocket Classic, vibración en *Light Crusader* y vibración en *The Story of Thor*.
- **Fase 9N7 (en curso — Ajuste final de `CRT CURVO+` y vibración de *Soleil*):**
  1. **`CRT CURVO+` con curvatura claramente diferenciada (`RetroShaders.kt`):**
     - Subida la curvatura de barril (`0.160 → 0.195`) y radio de esquina (`0.085 → 0.098`) para distinguirlo bien de `CRT CURVO` (`0.145`) sin llegar a marear.
  2. **Vibración afinada en *Soleil* (`core/src/audio.cpp`, `HapticFeedbackManager.kt`):**
     - Carga de espada en punto medio ideal (`24–38 ms` cada `180 ms`, perceptible en cualquier consola sin cansar).
     - Lista negra inteligente en SFX de *Soleil* (excluyendo `0x60` tocar hierba, `0x47` monedas, `0x42` salto, `0x4B` espada al aire y `0x72..0x78` texto/menús) para recuperar la vibración leve al romper cajas/objetos, cortar hierba y caminar por el mapa mundial.
  3. **APK Fase 9N7 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9N7`, `Thor 9N7`, `Light 9N7` y artefacto `sol-luz-leyenda-fase9n7-debug.apk` (`versionCode = 126`, `versionName = "1.0.22-fase9n7"`, commit `5de8116`). `CRT CURVO+` OK; en Classic (motor LRA con control real de amplitud) faltaba un poco más de amplitud en carga de espada y mapa, y retirar pasos del Guepardo (`0x8F`).
- **Fase 9N8 (en curso — Calibración final LRA Classic + exclusión del Guepardo en *Soleil*):**
  1. **Exclusión del SFX `0x8F` (correr con Guepardo en *Soleil*, `core/src/audio.cpp`):** ya no vibra al correr con el Guepardo.
  2. **Calibración LRA/ERM (`HapticFeedbackManager.kt`):** elevada amplitud/duración de carga de espada (`32–48 ms`, amp `78..195`) y de acciones suaves/mapa (`42–58 ms`, amp `95..220`) para sentirse con claridad también en el motor LRA de la Retroid Pocket Classic.
  3. **APK Fase 9N8 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9N8`, `Thor 9N8`, `Light 9N8` y artefacto `sol-luz-leyenda-fase9n8-debug.apk` (`versionCode = 127`, `versionName = "1.0.23-fase9n8"`, commit `5608636`). Carga de espada y mapa en Classic verificados OK; faltaba excluir `0x45` y `0x91` (SFX de carrera con el Guepardo).
- **Fase 9N9 (en curso — Silenciado definitivo de la carrera con Guepardo en *Soleil*):**
  1. **`core/src/audio.cpp`:** añadidos `0x45` (`0x00AC5E`) y `0x91` (`0x00B0B4`) a la lista negra de *Soleil*, eliminando por completo la vibración al correr con el Guepardo.
  2. **APK Fase 9N9 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9N9`, `Thor 9N9`, `Light 9N9` y artefacto `sol-luz-leyenda-fase9n9-debug.apk` (`versionCode = 128`, `versionName = "1.0.24-fase9n9"`, commit `871a491`).
- **Fase 9N10 (en curso — Exclusión del SFX real `0x92` del rastro de polvo del Guepardo en *Soleil*):**
  1. **`core/src/audio.cpp`:** localizado en `0x00CE90..0x00CEAC` que el rastro de polvo del Guepardo (`$FFB0E4 == 1`) dispara el SFX **`0x92`** cada 16 fotogramas; añadido `0x92` a la lista negra de *Soleil*.
  2. **APK Fase 9N10 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9N10`, `Thor 9N10`, `Light 9N10` y artefacto `sol-luz-leyenda-fase9n10-debug.apk` (`versionCode = 129`, `versionName = "1.0.25-fase9n10"`, commit `3a3cc3a`).
- **Fase 9N11 (commit `411d328`):** supresión de `soleilLightSfxSeq_` con `$FFB0E4`/`$FFB0E8` activos (`versionCode = 130`, `1.0.26-fase9n11`). No afectó al Guepardo porque el Guepardo actúa en `0x00C6B0` sumando `+2` a `$FFB0EA`, no mediante `$FFB0E4`.
- **Fase 9N12 (commit `ddd7e05`, verificada OK en Android):**
  - Excluido el SFX `0x55` del rastro de polvo del Guepardo (`0x009966..0x009A10`, `$FFB0EA`, único uso en toda la ROM). Carrera con el Guepardo ya 100 % silenciosa en Android (`versionCode = 131`, `1.0.27-fase9n12`).
- **Fase 9N13 (commit `ced8ffe`, CERRADA AL 100 % y verificada en Android):**
  1. **`core/src/audio.cpp`:** verificados en la ROM de *Soleil* los SFX exactos de salto (`0x54` en `0x008DE0` / `0x0096E8`) y aterrizaje (`0x56` en `0x009C3C`) y añadidos a la lista negra de vibración de *Soleil*.
  2. **APK Fase 9N13 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9N13`, `Thor 9N13`, `Light 9N13` y artefacto `sol-luz-leyenda-fase9n13-debug.apk` (`versionCode = 132`, `versionName = "1.0.28-fase9n13"`). Confirmada OK por el usuario: **Fase 9N completa y cerrada**.
- **Fase 9O (en curso — Sistema propio de logros offline con capturas automáticas + Perfil `@usuario` de Telegram + Tarjeta PNG compartible; motor gráfico/audio de los 3 juegos 100 % intacto):**
  1. **Telemetría de logros estrictamente de solo lectura (`memory_bus.h/cpp`, `engine.h/cpp`, `jni_bridge.cpp`, `NativeEngine.kt`):**
     - `getAchievementTelemetry()` expone 16 enteros de solo lectura desde WRAM de los 3 juegos (sala actual, vida/manzanas, oro/Malis, animales de *Soleil*, flags de jefes/tiempo, espíritus/gemas/armas de *Thor*, plantas/magias/equipo de *Light Crusader*) solo durante gameplay activo, sin afectar los 60 fps.
  2. **Catálogo híbrido de 40 logros (1000 pts) + capturas automáticas (`AchievementManager.kt`):**
     - 12 logros en *Soleil* (300 pts), 12 en *The Story of Thor* (300 pts), 12 en *Light Crusader* (300 pts) y 4 logros meta de *La Trinidad Dorada* (100 pts, incluido Platino).
     - Persistencia atómica en `filesDir/achievements/progress.json` + captura automática del fotograma exacto en `filesDir/achievements/shots/<id>.png` guardada en segundo plano sin tirones.
     - Protección anti-trucos (pausados si hay Modo Dios/Cheats activos) y periodo de gracia al cargar ROM o Save State.
  3. **Perfil `@usuario` de Telegram + Tarjeta PNG compartible HD (`AchievementCardGenerator.kt`, `ShareCardProvider.kt`, `AndroidManifest.xml`):**
     - Editor de perfil `@usuario` (normalizado automáticamente) y generador de tarjeta PNG `1200×675` con estética *La Trinidad Dorada*, medallones de los 3 juegos, barras de progreso, rango y hasta 4 capturas automáticas recientes.
     - Compartición directa con Telegram u otras apps mediante `ShareCardProvider` (sin dependencias externas) y guardado directo en `Pictures/SolLuzYLeyenda/`.
  4. **Interfaz Grimorio de Logros + Banner Toast + Prueba instantánea en Debug (`AchievementHubDialog.kt`, `MainActivity.kt`):**
     - Accesible desde **`🏆 X/40`** en el pie del Launcher y desde **`🏆 Logros`** en el Menú Grimorio en partida, 100 % navegable con mando y táctil, con pestañas por juego, visor ampliado de captura automática, editor de perfil y vista previa de tarjeta PNG.
     - Banner animado Grimorio al desbloquear cada logro sin robar foco ni bloquear entrada.
     - Añadidos al principio del menú **Debug** en los 3 juegos: **`★ [9O] Probar logro + captura automática`** y **`★ [9O] Reiniciar todos los logros`**.
  5. **APK Fase 9O (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9O`, `Thor 9O`, `Light 9O` y artefacto `sol-luz-leyenda-fase9o-debug.apk` (`versionCode = 133`, `versionName = "1.0.29-fase9o"`, commit `d6e5d19`).
- **Fase 9O2 (en curso — Reemplazo total por los 156 logros oficiales completos de RetroAchievements traducidos al castellano + evaluador nativo C++ a 60 Hz; motor gráfico/audio de los 3 juegos 100 % intacto):**
  1. **Catálogo íntegro oficial de RetroAchievements traducido al castellano (`AchievementManager.kt`, `AchievementHubDialog.kt`):**
     - ***Soleil* (*Crusader of Centy*):** los **79 logros oficiales** (452 pts, IDs `101..179`) con sus títulos, puntuaciones exactas y condiciones completas traducidas al castellano (habilidades, 15 animales, manzanas doradas, bolsas de dinero, circuitos, retos sin daño/sin animales/sin saltar, jefes y final).
     - ***The Story of Thor* (*Beyond Oasis*):** los **33 logros oficiales** (405 pts, IDs `201..233`) traducidos al castellano (4 espíritus, 5 objetos clave, 4 insignias de 15 gemas, 5 armas secretas infinitas, Banquete Real, 1.001 enemigos, Maestría en armas, 10 retos de jefe sin daño/sin espíritus/solo daga y Rey del Rango).
     - ***Light Crusader*:** los **44 logros oficiales** (290 pts, IDs `301..344`) traducidos al castellano (Pisos 1–6, los 15 jefes, 4 Orbes, 7 espadas, 4 armaduras, 4 guanteletes, Sextante, Cucharón, Torneo Goblin y Vida Máxima).
     - **Total:** **156 logros oficiales · 1.147 puntos**, con pestañas `Todos (156)`, `Soleil (79)`, `Thor (33)` y `Light (44)`.
  2. **Evaluador nativo C++ estrictamente de solo lectura a 60 Hz (`core/include/soleil/achievements.h`, `core/src/achievements.cpp`, `core/CMakeLists.txt`, `engine.h/cpp`, `jni_bridge.cpp`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Evalúa directamente en C++ los cambios de WRAM fotograma a fotograma (sin daño, sin espíritus, solo daga, sin saltar, sin lanzar espada, temporizadores, armas infinitas `0xFE`, bolsas/manzanas, pisos, equipo y jefes), drenando únicamente los IDs recién desbloqueados por JNI para disparar la captura automática y el banner Grimorio sin afectar los 60 fps.
  3. **APK Fase 9O2 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9O2`, `Thor 9O2`, `Light 9O2` y artefacto `sol-luz-leyenda-fase9o2-debug.apk` (`versionCode = 134`, `versionName = "1.0.30-fase9o2"`, commit `1a1b118`).
- **Fase 9O3 (en curso — Corrección integral de los 6 detalles detectados en pruebas Android):**
  1. **Pastilla flotante de *The Story of Thor* corregida (`core/src/vdp.cpp`):**
     - Oculta al 100 % durante la intro (cueva/barco) y durante narraciones/diálogos (`$FF1996 != 0` o `$FF185E`), apareciendo únicamente en el Selector de Diario y en los menús reales de pausa/armas/objetos/mapa (`$FF185D != 0`).
  2. **Cero falsos positivos y cero capturas en negro (`core/include/soleil/vdp.h`, `core/src/vdp.cpp`, `core/include/soleil/achievements.h`, `core/src/achievements.cpp`):**
     - Añadido `Vdp::isScreenVisible()` (display ON + paleta CRAM no negra) y captura de línea base inicial (`*Initialized_`) tras entrar en partida real.
     - Retirados todos los flags no verificados que saltaban en casa/castillo/arranque (`$FFC500` de intro en *Soleil*, `$FF0D7E`/`00-01` en *Thor* y lectura sin transición en *Light Crusader*), exigiendo transiciones reales `0 → 1` en direcciones WRAM 100 % verificadas.
  3. **Banner emergente de logro completo y sin recortes (`MainActivity.kt`):**
     - `LayoutParams(WRAP_CONTENT, WRAP_CONTENT)` explícitos en título y subtítulo (2 líneas), relleno amplio, `requestLayout()` antes de animar y duración de `4,5 s`.
  4. **Logros filtrados por juego dentro de partida (`AchievementHubDialog.kt`, `MainActivity.kt`):**
     - Desde el Menú Grimorio dentro de un juego solo se muestran el título, contador y logros de ese juego (sin pestañas de los otros dos); desde el Launcher siguen viéndose todos los juegos (`Todos / Soleil / Thor / Light`).
  5. **Avatar real de Telegram + selector local de Galería (`AndroidManifest.xml`, `AchievementManager.kt`, `AchievementHubDialog.kt`, `AchievementCardGenerator.kt`, `MainActivity.kt`):**
     - Al guardar `@usuario` descarga automáticamente el avatar público desde `https://t.me/<usuario>` (con respaldo de botón **`🖼 Elegir de Galería`** para fotos privadas o modo 100 % offline) y lo muestra en circular tanto en el Perfil como en la Tarjeta PNG compartible.
  6. **APK Fase 9O3 (`NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - Títulos `Soleil 9O3`, `Thor 9O3`, `Light 9O3` y artefacto `sol-luz-leyenda-fase9o3-debug.apk` (`versionCode = 135`, `versionName = "1.0.31-fase9o3"`).
- **Fases 9O4–9O6 (commits `b8a0134`, `1c9c3ed`, `de4c392` — FASE 9O CERRADA Y VERIFICADA AL 100 % en Android):**
  1. **Ficha de Perfil/Avatar Telegram 100 % navegable con mando físico** (`AchievementHubDialog.kt`).
  2. **Pastilla flotante de *The Story of Thor* definitiva en 68000 (`core/src/vdp.cpp`):** visible solo en Selector de Diario (VDP reg 12 Shadow/Highlight bit 3) y menús reales (`$FF19E8 == 0`), oculta en título `PRESS START`, intro y diálogos.
  3. **Banner de logro sin recortes + timbre cristalino estilo PlayStation (`AchievementSoundPlayer.kt`, `MainActivity.kt`) + capturas refinadas en el instante exacto** (+650 ms / reintento 1.300 ms, descartando fotogramas negros).
  4. **Auditoría 68000 de logros PAL (`core/src/achievements.cpp`):** tabla exacta de 15 animales y habilidades de Academia (`101`/`102`/`166`) en *Soleil*, retirada de `$FFF137` en *Light Crusader*, nombres completos (`The Story of Thor`, `Light Crusader`) en vitrina, tarjeta PNG y botón **`Compartir Logros`**, avatar/`@usuario` ampliados y sección **`ÚLTIMOS TROFEOS`**.
- **Fases 9P–9P2 (commits `6755c3d`, `613e9c5`, `a576056` — FASE 9P CERRADA Y VERIFICADA AL 100 % en Android):**
  1. **Backup portable `.sllbackup` entre consolas Android (`ProgressBackupManager.kt`, `BackupDialog.kt`, `ShareCardProvider.kt`, `AchievementManager.kt`, `MainActivity.kt`):**
     - Empaqueta SRAM de los 3 juegos + Save States (`.sllstate`/`.png`/`.meta`) + perfil/avatar Telegram + logros y capturas (nunca ROMs ni BSO) con validación ZIP anti zip-slip y escrituras atómicas `.tmp`.
     - Botón **`💾 Backup`** en el pie del Launcher (100 % navegable con mando y táctil): **Compartir directo** (Telegram / Quick Share), **Guardar en almacenamiento** (`ACTION_CREATE_DOCUMENT`) e **Importar** (`ACTION_OPEN_DOCUMENT`) con resumen previo y elección **Fusión inteligente (Recomendado)** vs **Sobrescribir todo**.
  2. **Blindaje de 4 capas anti-ráfaga de logros al cargar partidas SRAM o Save States (`core/include/soleil/achievements.h`, `core/src/achievements.cpp`, `MainActivity.kt`):**
     - Reinicio automático de línea base al pasar por título/carga/Game Over + ventana de asentamiento de 20 fotogramas visibles al entrar en partida.
     - Todos los logros estrictamente por transición `0 → 1` (incluidas las 5 armas infinitas de *The Story of Thor*), guardias físicas anti-salto de SRAM por juego (pisos de *Light Crusader* solo `N-1 → N`, nunca >1 pieza de equipo/animal/espíritu por fotograma) y red global anti-ráfaga (`>= 3` logros en 1 fotograma → descarte y recalibración silenciosa).
     - Nombre completo del juego en la notificación emergente de logro y `versionCode = 140` (`1.0.36-fase9p2`, `sol-luz-leyenda-fase9p2-debug.apk`).
- **Fase 9Q (en curso — Cierre Edición Definitiva «La Trinidad Dorada»: Sección oficial de Trucos + píldora de aviso de logros desactivados + retirada final de `DEBUG_TOOLS_ENABLED`; motor de los 3 juegos 100 % intacto):**
  1. **Sección oficial `✨ Trucos` en el Menú Grimorio (`MainActivity.kt`, `core/src/engine.cpp`):**
     - Botón **`✨ Trucos`** (cambia a **`⚠ Trucos (ON)`** al activar alguno) junto a `Reiniciar juego` en la Fila 3 del Menú Grimorio, 100 % navegable con mando físico y táctil mediante `GrimoireDialog.showList`.
     - Trucos específicos por juego: *Soleil* (Modo Dios, One Shot, Desbloquear todo, Velocidad `1x/2x/3x`), *The Story of Thor* (Modo Dios HP/SP, One Shot, Desbloquear todo, Velocidad `1x/2x/3x`) y *Light Crusader* (Modo Dios, One Shot, Doble Salto, Sin viento ni corrientes, Sin suelo de hielo, Abrir todas las puertas, Desbloquear todo, Velocidad `1x/2x/3x`) + opción rápida **`Desactivar todos los trucos activos`**.
     - Blindaje de sesión en C++ y Kotlin: `Engine::debugUnlockAll()` marca `achievements_.setCheatsActive(true)`, `Engine::resetGame()` limpia todos los trucos y `fastForwardMultiplier = 1` al reiniciar, y `resumeSuspendedSession()` conserva el estado de trucos de la sesión suspendida.
  2. **Píldora emergente `⚠ TRUCOS ACTIVOS · LOGROS DESACTIVADOS` (`MainActivity.kt`):**
     - Mismo estilo multilínea no recortado que el banner de logros, con estética ámbar de aviso al activar cualquier truco para informar claramente de que los logros quedan pausados hasta reiniciar el juego.
  3. **Retirada final de `DEBUG_TOOLS_ENABLED` y pulido definitivo (`MainActivity.kt`, `NativeEngine.kt`, `build.gradle.kts`, `android-apk.yml`):**
     - `DEBUG_TOOLS_ENABLED = false`: oculta el botón `Debug`, atajos `L2`/`R2` de salto de sala y líneas técnicas; cabecera del Grimorio limpia con el título oficial (`Soleil`, `The Story of Thor`, `Light Crusader`) y confirmación de salida migrada a `GrimoireDialog.showConfirm`.
     - Artefacto `sol-luz-leyenda-fase9q-debug.apk` (`versionCode = 141`, `versionName = "1.0.37-fase9q"`, commit `2666142`).
- **Fase 9Q2 (en curso — Marcado persistente anti-trampas en SRAM y Save States + opción oficial de reiniciar logros):**
  1. **Marcado persistente en Save States (`SaveStateManager.kt`, `GrimoireDialog.kt`, `MainActivity.kt`):**
     - Cada `slot_X.meta` guarda la marca `cheatsTainted` (`1`/`0`). Las ranuras guardadas con trucos muestran el distintivo **`⚠ TRUCOS`** en ámbar y, al cargarlas, reactivan inmediatamente el bloqueo de logros en Kotlin y C++ (`Engine::markAchievementsCheatsTainted()`) con la píldora **`⚠ PARTIDA CON TRUCOS · LOGROS DESACTIVADOS`**.
  2. **Marcado persistente en guardados nativos SRAM (`AchievementManager.kt`, `MainActivity.kt`, `core/include/soleil/engine.h`, `core/src/engine.cpp`, `jni_bridge.cpp`, `NativeEngine.kt`):**
     - Si el juego escribe en SRAM mientras la sesión tiene trucos activos, ese juego queda marcado permanentemente en `progress.json` (`taintedSramGames`, incluido también en backups `.sllbackup`), bloqueando logros al reiniciar la consola o volver a cargar el juego.
     - En **`✨ Trucos`**, cuando la SRAM está marcada aparece **`🗑 Borrar partida guardada (SRAM) para jugar limpio`** (con confirmación Grimorio) para empezar una partida limpia desde cero y reactivar logros.
  3. **Botón oficial `🗑 Reiniciar todos los logros` (`AchievementHubDialog.kt`, `MainActivity.kt`):**
     - Accesible en **`🏆 Logros` → `Perfil @`** (100 % navegable con mando y táctil, con confirmación Grimorio). Borra logros y capturas automáticas sin tocar partidas guardadas ni limpiar marcas de SRAM tramposa.
     - Artefacto `sol-luz-leyenda-fase9q2-debug.apk` (`versionCode = 142`, `versionName = "1.0.38-fase9q2"`, commit `2e7a172`).
- **Fase 9Q3 (en curso — Marcado anti-trampas independiente por ranura nativa `1..4` en los 3 juegos):**
  1. **Detección exacta por ranura nativa en C++ (`core/include/soleil/memory_bus.h`, `core/src/memory_bus.cpp`, `core/include/soleil/achievements.h`, `core/src/achievements.cpp`, `core/include/soleil/engine.h`, `core/src/engine.cpp`, `jni_bridge.cpp`, `NativeEngine.kt`):**
     - Direcciones WRAM y rangos SRAM verificados en las 3 ROMs: ***Soleil*** (`$FFB652`, 4 ranuras × `0x800 B`), ***The Story of Thor*** (`$FF10A8`, 4 ranuras × `0x25C B` + copias de respaldo) y ***Light Crusader*** (`$FFF000`, 4 ranuras × `0x3F0 B`).
     - `MemoryBus::write8` registra en `sramDirtySlotMask_` exactamente qué ranura(s) nativa(s) (`0..3`) recibieron escrituras; `AchievementEvaluator` bloquea logros a 60 Hz desde el fotograma 0 solo cuando `getActiveNativeSaveSlot()` pertenece a `taintedSramSlotMask_`.
  2. **Persistencia por ranura (`SOLEIL:0..3`, etc.) y borrado selectivo (`AchievementManager.kt`, `MainActivity.kt`):**
     - Guardado en `progress.json` (`taintedSramSlots`, compatible con `.sllbackup`). Hacer trampas y guardar en la Ranura 2 marca únicamente la Ranura 2; las Ranuras 1, 3 y 4 permanecen 100 % limpias para sacar logros.
     - Detección automática de borrado nativo (`getOccupiedNativeSlotMask()`): si borras una partida desde el propio menú nativo del juego, su marca de trucos se limpia automáticamente sin ningún botón externo.
     - Artefacto `sol-luz-leyenda-fase9q3-debug.apk` (`versionCode = 143`, `versionName = "1.0.39-fase9q3"`, commit `3366a4b`).
- **Fase 9Q4 (en curso — Corrección SRAM *Light Crusader* + Perfil exclusivo en Launcher + Reiniciar logros contextual + repaso en castellano de los 156 logros):**
  1. **Corrección de ranura nativa en *Light Crusader* (`core/src/memory_bus.cpp`):**
     - Corregida la dirección de `mainMode` de `0xE800` a **`0xEA04`** en `getActiveNativeSaveSlot()`, dejando operativa la detección y bloqueo por ranura nativa (`1..4`) también en *Light Crusader*.
  2. **Botón `👤 Perfil` independiente en el Launcher (`MainActivity.kt`, `AchievementHubDialog.kt`):**
     - Retirado `Perfil @` de dentro de `🏆 Logros` (tanto en Launcher como en los Grimorios en partida) y colocado como botón propio **`👤 Perfil`** en el pie del Launcher (1 fila en `16:9`, 2 filas simétricas de 3 botones en `1:1`/`8:7`, 100 % navegable con mando y táctil).
  3. **Reinicio contextual de logros (`AchievementManager.kt`, `AchievementHubDialog.kt`, `MainActivity.kt`):**
     - Botón **`🗑 Reiniciar`** en la barra superior de `🏆 Logros` (`Compartir Logros | 🗑 Reiniciar | Cerrar`): dentro de un juego reinicia únicamente los logros y capturas de ese juego; desde el Launcher permite elegir un juego concreto o los 3 a la vez, siempre con confirmación Grimorio.
  4. **Repaso integral de traducciones y coherencias de los 156 logros (`AchievementManager.kt`):**
     - Corregidos nombres y terminología oficial en castellano (*Malines* y *Tintín el Perro* en *Soleil*, eliminación de paréntesis/calcos en inglés y títulos claros para espadas/armaduras/guanteletes en *Light Crusader*).
     - Artefacto `sol-luz-leyenda-fase9q4-debug.apk` (`versionCode = 144`, `versionName = "1.0.40-fase9q4"`).

- **Fase 9Q5–9Q6 (verificadas en Android):**
  - Cierre inmediato del teclado virtual al pulsar `Hecho`/`✓` en Perfil (con campo siempre visible incluso en pantallas `1:1` como RG Rotate), pie del Launcher en 2 filas simétricas de ancho completo con navegación 2D orgánica, tarjeta de Perfil/Avatar Telegram en grande y retirada del truco de Velocidad Rápida en los 3 juegos.
- **Fase 10 — Auditoría de optimización y pulido final (Pasadas 1 y 2, `v1.0.43`–`v1.0.0`, verificada en Android):**
  1. **Compilación Release optimizada (`build.gradle.kts`, `proguard-rules.pro`, `CMakeLists.txt`, `android-apk.yml`):**
     - `assembleRelease` con ThinLTO + `strip` en C++, R8 + `isShrinkResources = true` en Android/Kotlin y firma fija `debug-test.keystore` para actualizaciones limpias sin pérdida de datos.
  2. **Optimización de motor nativo, audio, háptica y UI (`audio.cpp`, `jni_bridge.cpp`, `BsoPlayer.kt`, `HapticFeedbackManager.kt`, `TouchControlsView.kt`, `ViewportView.kt`, `RetroShaders.kt`, `AchievementHubDialog.kt`, `MainActivity.kt`):**
     - Ring buffer PCM O(1) y copia contigua de framebuffer en C++, desbloqueo inmediato de `AudioTrack` en `BsoPlayer`, háptica asíncrona/cacheada con nivel **Media** por defecto, shaders `mediump` en CRT plano/curvo/curvo+, actualización diferencial de foco en `AchievementHubDialog`, SRAM asíncrona y validación segura de backups ZIP.
  3. **Filtro Suavizado xBR-lite (`RetroShaders.kt`, `ViewportView.kt`):**
     - Shader inteligente de pixel-art que suaviza diagonales y curvas a 45° sin emborronar ni alterar el dithering clásico de Mega Drive.
  4. **Experiencia de primer arranque y validación estricta (`MainActivity.kt`, `BsoPlayer.kt`, `GrimoireDialog.kt`, `core/src/rom.cpp`, `core/src/memory_bus.cpp`, `core/src/vdp.cpp`):**
     - Botón `B`/`Atrás` bloqueado en el Launcher (solo se sale con **Salir**), asistente inicial obligatorio de controles globales (sin Botón Mode, indicando `SELECT RECOMENDADO` en Abrir/Cerrar Menú), importación de ROM estricta por juego sin autoarranque, validación estricta de carpeta BSO con estado `"BSO lista"`, *Light Crusader* en **Español** por defecto sin pantalla `"SRAM inicializada"` en primer arranque y sin pastillas flotantes en la intro/créditos.
  5. **Compresión de recursos del Launcher (`android/app/src/main/res/`):**
     - Conversión de fondo, medallones e iconos a **WebP** y re-codificación optimizada de `launcher_theme.mp3` (ahorro de **4,62 MB** en recursos sin pérdida visual perceptible).
     - Artefacto final **`sol-luz-leyenda-v1.0-release.apk`** (`versionCode = 151`, `versionName = "1.0.0"`).

- **Actualización v1.0.1–v1.0.2 (verificada en Anbernic RG 477M — commit `df08618`):**
  1. **Soporte nativo de BSO comprimidas en `.zip` (`BsoPlayer.kt`, `GrimoireDialog.kt`, `MainActivity.kt`):**
     - Lectura directa en memoria (`ByteArrayMediaDataSource` + `ZipInputStream`) de las pistas `.ogg` dentro de archivos `.zip` (mantiene bucles exactos `LOOPSTART`/`LOOPLENGTH` y continuidad Original ↔ Remasterizada), coexistiendo con el modo clásico por carpeta. Botones **`Elegir .zip`** y **`Elegir carpeta`** en el diálogo BSO.
  2. **Pantalla de bienvenida con autoimportación en primer arranque (`MainActivity.kt`, `GrimoireDialog.kt`):**
     - Si es el primer arranque sin ROMs guardadas, permite elegir una única carpeta con las 3 ROMs (`.md`/`.bin`/`.gen`/`.smd` o `.zip`) y las 3 BSO (`.zip` o subcarpetas); detecta y asigna cada juego automáticamente (con resumen ✓ y opción `Hacerlo manual`), pasando después al mapeo global de controles y al Launcher listo para jugar.
  3. **Motor de música del Launcher para Android 14+ / MediaTek (`LauncherMusicPlayer.kt`):**
     - Migrado de `MediaPlayer` a `MediaExtractor + MediaCodec + AudioTrack` PCM leyendo `R.raw.launcher_theme` a memoria (mismo motor probado de las BSO remasterizadas), solucionando definitivamente el silencio en la Anbernic RG 477M con bucle infinito y fade-in/fade-out suaves.
  4. **Release pública `v1.0.2`:** Artefacto **`sol-luz-leyenda-v1.0.2-release.apk`** (`versionCode = 153`, `versionName = "1.0.2"`).

- **Actualización v1.0.3:**
  1. **Soporte nativo de relación de aspecto `16:10` (`aspect_ratio.h`, `aspect_ratio.cpp`, `jni_bridge.cpp`, `NativeEngine.kt`, `MainActivity.kt`):**
     - Resolución interna nativa `384×224` (H40) / `308×224` (H32) manteniendo el PAR exacto sin estiramiento ni recortes, compatible con todas las extensiones panorámicas de *Soleil*, *The Story of Thor* y *Light Crusader*.
     - Autodetección automática (`<= 1.69f -> 16:10`) y opción manual `16:10 — Steam Deck / Panorámico` en el menú de relación de aspecto.
  2. **Release pública `v1.0.3`:** Artefacto **`sol-luz-leyenda-v1.0.3-release.apk`** (`versionCode = 154`, `versionName = "1.0.3"`).

- **Actualización v1.0.4:**
  1. **Corrección del texto demo en *The Story of Thor* (`core/src/vdp.cpp`):**
     - Restringido el anclaje lateral del HUD en `16:9` y `16:10` únicamente a los sprites situados en los bordes (`sprX <= 40` izquierda, `sprX >= 272` derecha), evitando partir textos centrados que reutilizan los tiles `0x0781..0x07A7` (`"PRESS"` / `"START BUTTON"` en el modo demostración).
  2. **Release pública `v1.0.4`:** Artefacto **`sol-luz-leyenda-v1.0.4-release.apk`** (`versionCode = 155`, `versionName = "1.0.4"`).

## 3. Resumen del estado actual y hoja de ruta
- **Launcher y juegos:** Pantalla **«Sol, Luz y Leyenda»** con *Soleil*, *The Story of Thor* y *Light Crusader* funcionando a 60 Hz, ROM y guardado SRAM independientes por juego (`soleil_save.srm`, `thor_save.srm`, `lightcrusader_save.srm`).
- **Soleil (CERRADO DEFINITIVAMENTE AL 100 % — Fase 8O, commit `de1dd5a`):**
  - `4:3`, `16:9`, `8:7` y `1:1` reales sin deformación ni cortes, dosel lateral de árboles en `16:9` ajustado al límite de `4:3`, viento continuo en `1:1`/`8:7`, Palacio del Cielo (`0x27`) con nubes continuas arriba y abajo, sombras globales siempre detrás de los personajes en toda la pantalla (`0x1F7C40`), arenas de jefes y salas especiales pulidas (incl. Leviatán `0x58`/`0x02`/`0x8C`, Patoso `0x41`/`0x74`, Maestro Marioneta `0x42`/`0x75`, Iglesia `0x07`/`0x85` sin parpadeo), correcciones de texto (`0x015148` Pueblo de Iris, `"¡por"` en `0x6E`, `"hubo"` en `0x85`), BSO remasterizada 26/26 perfecta, sin ralentizaciones (Turbo 68K), sin popping de sprites y Modo Depuración completo (`0x00..0x8C`).
  - **Regla estricta:** NO tocar ni regresar nada de *Soleil* en fases siguientes.
- **The Story of Thor (CERRADO DEFINITIVAMENTE AL 100 % — Fase 8V, commit `5947511`):**
  - `4:3`, `16:9`, `8:7` y `1:1` reales sin deformación ni popping, HUD sincronizado, transiciones sin parpadeo, créditos finales limpios (Turbo 68K auto-desactivado fuera de mapa), límite de sprites ampliado de 80 a 127 (Rock Monster II en `0A-00` con puertas y antorchas intactas), haces de luz sutiles en salidas inferiores solo en `4:3`/`16:9` (retirados en `1:1`/`8:7` y suprimidos en `02-05`), pulido total de `1:1`/`8:7` (`01-07`, `0E-04`, `02-07`, `02-00`, cielos continuos `07-00..07-03`, `00-15`, `00-16`, `00-18`, `00-19`, valle escalado `00-12`, jefe serpiente `07-04` verde oscuro sin mandíbula inferior, rocas `0C-00` cayendo desde arriba con `Z=296` y fundido a blanco limpio tras derrotar a Agito `0C-15`) y BSO remasterizada 30/30 + 4 fanfarrias perfecta.
  - **Regla estricta:** NO tocar ni regresar nada de *The Story of Thor* en fases siguientes.
- **Light Crusader (CERRADO DEFINITIVAMENTE AL 100 % — Fase 8Z5, commit `cd97c00`):**
  - `4:3`, `16:9`, `8:7` y `1:1` reales verificados de principio a fin sin ningún fallo, transiciones limpias, HUD y menús/diálogos en castellano (incl. botones gráficos 4bpp `[ SI ]` / `[ NO ]`), doble pulsación en inventario eliminada, marcas **`S`**/`H` en el mapa, todos los jefes gigantes en Plane A corregidos (**Escorpión `P4-2C`**, **Masa `P5-2A`**, **Tanque `P5-38`** y **Dragón `P5-31`** con ventana directa sin envoltorio), 6 botones con accesos directos (`X` Mapa, `Y` Inventario, `Z` Magia), BSO remasterizada (28 `.ogg` + 4 MD, cero petardeo DAC) y Cheats verificados (**Doble Salto**, **Sin viento ni corrientes**, **Sin suelo de hielo** y **Abrir todas las puertas** en Debug).
  - **Regla estricta:** NO tocar ni regresar nada de *Light Crusader* en fases siguientes.
- **Controles y rendimiento:** Hilo dedicado acoplado a VSync de 60 Hz, audio FM + PSG a 44.100 Hz estéreo, soporte físico y táctil de 3 y 6 botones (verificado en Retroid Pocket Classic `8:7`, Anbernic RG Rotate `1:1` y Retroid Pocket DUO `16:9`), remapeador `A/B/C` + `X/Y/Z/Mode`.
- **Próximos pasos acordados (recta final de Fase 9 — Edición Definitiva «La Trinidad Dorada»):**
  - ✅ **Completados y verificados:** Diseño visual *La Trinidad Dorada* (Launcher adaptativo + Menú Grimorio + Controles globales y por juego + Mando Táctil Mega Drive + Pastilla flotante contextual + BSO navegable con mando, Fases 9A–9L), **Save States** con 5 ranuras/miniaturas/continuidad BSO (Fases 9M–9M2), **Música propia SUNO en el Launcher** + pastilla exacta en diálogos interactivos de *Light Crusader* (Fases 9M3–9M4), **Filtros visuales OpenGL ES 2.0 (7 modos por juego) + Vibración háptica contextual calibrada en los 3 juegos + fluidez 60 fps en Classic** (Fases 9N–9N13), **Sistema propio de logros offline** (156 logros oficiales RetroAchievements en castellano + capturas automáticas + timbre PlayStation + Perfil/Avatar Telegram + Tarjeta PNG compartible, Fases 9O–9O6) y **Backup `.sllbackup` entre consolas Android + blindaje anti-ráfaga de logros** (Fases 9P–9P2).
  - ✅ **Proyecto completado — Versión estable v1.0.4 (`sol-luz-leyenda-v1.0.4-release.apk`):** Todas las fases y mejoras post-lanzamiento verificadas en hardware real (Anbernic RG 477M, Retroid Pocket Classic `8:7`, Anbernic RG Rotate `1:1`, Retroid Pocket DUO `16:9` y soporte `16:10` para Steam Deck / tablets). Repositorio público en `https://github.com/toretto-encoder/sol-luz-leyenda` con GitHub Releases automáticas.

## 4. Notas técnicas
- En este PC Windows no hay Java/C++/CMake locales; toda la compilación de APK ocurre en **GitHub Actions** (`ubuntu-latest`).
- Git está instalado en `C:\Program Files\Git\cmd\git.exe` y el repositorio apunta a `origin` (`https://github.com/toretto-encoder/sol-luz-leyenda.git`, rama `main`).
- Mantener siempre `rom_local/` y `third_party/` fuera de Git.
