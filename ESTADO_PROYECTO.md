# Estado del Proyecto — Soleil Recomp (Android)

> Última actualización: tras implementar la **Fase 4C** (pendiente de verificación en Android).

## 1. ROM local analizada (NO está en GitHub)
- Archivo local: `rom_local/Soleil (Spain).md` (siempre bloqueada en `.gitignore`).
- Edición oficial de España (`GM MK-01182-00`, octubre 1994), 2 MB exactos (`2048 KB`), formato binario directo (no SMD).
- Región: **Europa PAL (50 Hz)** (`Region: E`).
- Checksum oficial verificado: `0x9878` (OK).
- Guardado: **SRAM de 8 KB** en bytes impares (`0x200001–0x203FFF`).
- Controles: mando estándar de **3 botones** (Cruceta + A, B, C + Start).
- Vectores 68000 clave: `SP = 0x00FFFE00`, `Entry PC = 0x00000206`, `H-Int = 0x00000AFA`, `V-Int = 0x00000BF0`.

## 2. Fases completadas y verificadas en Android

### Fase 0 — Base y CI automático (OK)
- Estructura modular: `core/` (C++20 multiplataforma), `android/` (Kotlin + JNI + NDK 27 + CMake 3.22.1), `tools/recomp/` y `.github/workflows/android-apk.yml`.
- Verificación automática anti-ROM integrada en GitHub Actions.
- Compilación automática de APK Debug descargable desde **Actions → Artifacts**.

### Fase 1 — Cargador de ROM, Bus Mega Drive y Proporciones (OK)
- `core/src/rom.cpp`: carga `.md`/`.bin`/`.gen`/`.smd`, verifica cabecera SEGA y checksum.
- `android/.../MainActivity.kt`: selector persistente de ROM (`ACTION_OPEN_DOCUMENT`) que guarda copia privada en el dispositivo y la recuerda al reabrir la app.
- `core/src/aspect_ratio.cpp`: proporciones exactas conservando el PAR clásico CRT (`14/15`) en los 4 modos sin deformar ni cortar textos:
  - `4:3` → `320×224`
  - `16:9` → `426×224`
  - `8:7` → `320×262`
  - `1:1` → `320×298`

### Fase 2 — Procesador Motorola 68000, VDP por scanline y Mandos (OK)
- CPU Motorola 68000: **Musashi** (MIT), descargado y generado automáticamente en CI (`third_party/musashi/`, ignorado por Git).
- `core/src/vdp.cpp`: renderizado línea a línea (*scanline*) con Plane B, Plane A, Window, Sprites (máscara `X=0`), HScroll por línea, VScroll por 2 celdas, DMA, H-Int/V-Int y *Shadow/Highlight*.
- `core/src/memory_bus.cpp`: mapa de 24 bits de Mega Drive (ROM, WRAM 64 KB, SRAM 8 KB, TMSS, registro PAL `0xE0`, Z80 bus/reset y mando 3 botones).
- Controles probados y funcionando tanto **táctiles** (`TouchControlsView.kt`, ocultables) como **físicos/Bluetooth** en consola Android (`MainActivity.kt`).
- Ritmo sincronizado a **50 Hz PAL** en `ViewportView.kt`.

### Fase 3 — Audio completo Mega Drive + Guardado SRAM + Cabecera compacta (OK)
- **Z80** (*superzazu/z80*, MIT) + **Yamaha YM2612 FM/DAC** (*aaronsgiles/ymfm*, BSD-3-Clause) + **PSG SN76489** (`core/src/psg.cpp`), sincronizados línea a línea y mezclados a 44.100 Hz estéreo en `core/src/audio.cpp`.
- Salida de audio de baja latencia en Android (`AudioOutput.kt` con `AudioTrack`) + botón rápido **Audio/Mute**.
- Guardado automático persistente de **SRAM (8 KB)** en `soleil_save.srm` dentro del almacenamiento privado de la app.
- Cabecera compacta en 2 líneas para móvil vertical y consola horizontal.
- Último commit en `main`: `da7a4e7`.

## 3. Fase actual: Fase 4 — Expansión real de imagen sin franjas negras
### Fase 4A — Verificada en Android (OK)
1. **Modo H32 (`256×224`) corregido en `4:3`:** logo inicial de *Soleil* sin franjas negras laterales.
2. **Modo Pantalla Completa (`Full`):** botón `Full` en la barra inferior, atajo `Select`, botón `Menú` flotante y salida con `Atrás`. Verificado funcionando correctamente.
3. **Renderizado extendido base del VDP (`16:9`, `8:7` y `1:1`):** confirmó el comportamiento esperado de *scroll streaming* del juego (bordes laterales desactualizados en `16:9` y repetición vertical del plano de 256px en `8:7` y `1:1`).

### Fase 4B — Verificada en Android (OK)
- Renderizado directo desde el mapa completo en WRAM de *Soleil* (`$00FF2C04` + `$00FF0000`) con validación en vivo contra 6 puntos de VRAM. Eliminó los cortes laterales en `16:9` y las repeticiones verticales en `8:7` y `1:1`.
- Firma Debug fija (`android/app/debug-test.keystore`) con alias `androiddebugkey` para actualizar futuras APK sin desinstalar.

### Fase 4C — Pulido visual total, HUD arriba, sin popping y 60 Hz suaves (pendiente de prueba en Android)
1. **Sin popping de sprites en `16:9`, `8:7` y `1:1`:** parche en memoria (nunca toca la ROM en disco, manteniendo el checksum `$018E` válido) de los 3 recortadores de piezas (`$00BA8C`, `$00D4CA`, `$019528`) y los 10 comprobadores de visibilidad por entidad.
2. **Interiores y bordes continuos:** `Vdp::sampleSoleilMapTile` repite limpiamente el metatile de borde al salir del límite del mapa (el fondo verde de las casas rellena ahora toda la pantalla en `16:9`, `8:7` y `1:1`).
3. **Eliminada la raya horizontal superior al bajar en `8:7` y `1:1`:** `Vdp::renderScanline` corrige las líneas superiores `0..15` donde *Soleil* sobrescribe la fila de VRAM un fotograma antes del V-Int.
4. **HUD anclado arriba del todo en `8:7` y `1:1`:** desplazamiento dinámico en memoria de las 5 coordenadas Y del HUD (`$006F6E`, `$006F84`, `$007028`, `$007058`, `$00707A`) según `offsetY` (`-19px` en `8:7`, `-37px` en `1:1`).
5. **Modo 60 Hz suave (con botón `60Hz`/`50Hz`) + audio sin deriva:** ciclos Z80 fraccionarios exactos a `44100 Hz`, buffer `AudioTrack` estable de ~100 ms y sincronización VSync 1:1 en `ViewportView.kt`.

## 4. Notas técnicas para el asistente en un chat nuevo
- En este PC Windows no hay Java/C++/CMake locales; toda la compilación de APK ocurre en **GitHub Actions** (`ubuntu-latest`).
- Firma Debug fija en `android/app/debug-test.keystore` para que Android permita actualizar las futuras APK encima sin desinstalar ni perder ROM/SRAM.
- Git está instalado en `C:\Program Files\Git\cmd\git.exe` y el repositorio ya apunta a `origin` (`https://github.com/toretto-encoder/soleil-recomp.git`, rama `main`).
- Mantener siempre `rom_local/` y `third_party/` fuera de Git.
