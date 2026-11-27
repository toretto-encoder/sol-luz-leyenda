# Estado del Proyecto — Soleil Recomp (Android)

> Última actualización: **Fase 4D** lista y subida a GitHub para compilación de APK y pruebas en Android.

## 1. ROM local analizada (NO está en GitHub)
- Archivo local: `rom_local/Soleil (Spain).md` (siempre bloqueada en `.gitignore`).
- Edición oficial de España (`GM MK-01182-00`, octubre 1994), 2 MB exactos (`2048 KB`), formato binario directo (no SMD).
- Región: **Europa PAL (50 Hz)** (`Region: E`), pero el motor corre **siempre a 60 Hz** dejando `$A10001 = 0xE0` para superar el chequeo PAL de arranque (`0x0003AC`).
- Checksum oficial verificado: `0x9878` (OK). **Ojo:** el juego ejecuta una autocomprobación de checksum al arrancar (`0x000328–0x000352`) contra `$018E`; `RomImage::patchWord16` actualiza `$018E` en memoria automáticamente.
- Guardado: **SRAM de 8 KB** en bytes impares (`0x200001–0x203FFF`).
- Controles: mando estándar de **3 botones** (Cruceta + A, B, C + Start).

## 2. Fases completadas
- **Fase 0:** Base C++20 + Android Kotlin/JNI/NDK 27 + CI automático en GitHub Actions con verificación anti-ROM.
- **Fase 1:** Cargador de ROM persistente (`ACTION_OPEN_DOCUMENT`) + proporciones exactas sin deformación (`4:3`, `16:9`, `8:7`, `1:1`).
- **Fase 2:** CPU 68000 (**Musashi**), VDP por scanline, bus Mega Drive y mandos táctiles + físicos/Bluetooth.
- **Fase 3:** Audio completo (**Z80** + **YM2612 ymfm** + **PSG SN76489** a 44.100 Hz estéreo), guardado automático **SRAM** (`soleil_save.srm`) y cabecera compacta.
- **Fase 4A:** Modo H32 (`256×224`) sin franjas negras en `4:3` (logo inicial OK) y **Modo Pantalla Completa (`Full`)** con botón `Menú`, tecla `Atrás` y `Select` en mando físico (OK).
- **Fase 4B:** Firma Debug fija (`android/app/debug-test.keystore`, alias `androiddebugkey`) + ingeniería inversa del mapa en WRAM (`$FF0000`, `$FF2C04`, `$FFA4F2`/`$FFA4F6`, `$FFA502`, `$FFA508`/`$FFA50A`, `$FFA518`, `$FFA4DC`) y renderizado extendido en `16:9`, `8:7` y `1:1`.
- **Fase 4C (commit `329eda8`):** Modo 60 Hz validado por el usuario, primeros parches de HUD y culling de sprites.
- **Fase 4D (pendiente de prueba en Android):**
  1. **60 Hz fijo y definitivo:** eliminado el botón `60Hz`/`50Hz` de `MainActivity.kt` y limpieza de JNI/Engine para correr siempre a 60 Hz manteniendo `$A10001 = 0xE0`.
  2. **Menús e interiores limpios (`vdp.cpp`):**
     - Cuando `!mapCtx_.active` (pausa, inventario, guardar, título, logos) en modos extendidos, se restringe el renderizado al marco `4:3` con pillarbox/letterbox negro puro sin basura de columnas VRAM `40..63`.
     - Fuera de `[0, mapWidthPx) × [0, mapHeightPx)` en mapas activos (p. ej. casa inicial de Anita/mamá), ya no se repite el metatile `16×16` del borde; se rellena con el color sólido exterior detectado en `(0,0)` o el color de fondo del VDP (`cram_[regs_[7] & 0x3F]`), eliminando las rayas amarillas verticales y horizontales.
  3. **HUD alineado en `8:7` y `1:1` (`rom.cpp`):**
     - Corregidas las direcciones del inmediato Y del **icono de la manzana azul** (`0x006F6C`, antes `0x006F6E` por error de 2 bytes) y de la barra secundaria (`0x00707C`, antes `0x00707A`), más las entradas adicionales (`0x0070C8`, `0x007130`). Las 7 entradas HUD verificadas contra la ROM local.
  4. **Eliminación completa del popping de sprites (`rom.cpp`):**
     - Escaneo automático al cargar Soleil que amplía los **58 puntos de recorte/visibilidad** de la ROM (232 palabras en memoria, restaurables al volver a `4:3`):
       - 3 emisores de sprites (Patrón A: `0x00BA8C`, `0x00D4CA`, `0x019528`).
       - Los 52 comprobadores de visibilidad por entidad (Patrón B: incluidos todos los de margen `0x0020`/`0x0010` y ramas cortas `bcc.s`, antes solo se parcheaban 10).
       - 2 comprobadores `d4` de objetos/estatuas/NPCs del pueblo (Patrón C: `0x02EE6E`, `0x02EF68`).
       - 1 subrutina compartida de visibilidad de NPCs/objetos (Patrón D: `0x02EF24`).
  5. **Eliminación del parpadeo al caminar (`vdp.cpp`):**
     - `tryActivateSoleilMap()` ampliado a 12 muestras (`4×3`, resistente a diálogos arriba o abajo), con seguimiento continuo desde el fotograma anterior por delta de scroll VDP y búsqueda de `±16px`, evitando que la carrera de 60 Hz entre `$A4F2`/`$A4F6` y `$A502` en la línea 0 desactive `mapCtx_.active` durante un fotograma.
     - Protección de costuras de streaming VRAM tanto verticales (`mdY = 0..15`, `±256px`) como horizontales (`mdX = 0..15` y `activeW-16..activeW-1`, `±512px`).

## 3. Notas técnicas
- En este PC Windows no hay Java/C++/CMake locales; toda la compilación de APK ocurre en **GitHub Actions** (`ubuntu-latest`).
- Git está instalado en `C:\Program Files\Git\cmd\git.exe` y el repositorio apunta a `origin` (`https://github.com/toretto-encoder/soleil-recomp.git`, rama `main`).
- Mantener siempre `rom_local/` y `third_party/` fuera de Git.
