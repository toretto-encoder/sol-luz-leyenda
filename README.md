<div align="center">

<p>
  <img src="android/app/src/main/res/drawable-nodpi/medallion_soleil.webp" alt="Soleil" width="96" />
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="android/app/src/main/res/drawable-nodpi/medallion_thor.webp" alt="The Story of Thor" width="96" />
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="android/app/src/main/res/drawable-nodpi/medallion_crusader.webp" alt="Light Crusader" width="96" />
</p>

# Sol, Luz y Leyenda
### — La Trinidad Dorada —

**Recopilación definitiva y motor nativo mejorado para Android de la gran trilogía Action-RPG de Sega Mega Drive en completo castellano:**
**Soleil** · **The Story of Thor** · **Light Crusader**

<p>
  <img src="https://img.shields.io/badge/Versión-1.0.4-D4AF37?style=for-the-badge" alt="Versión 1.0.4" />
  <img src="https://img.shields.io/badge/Plataforma-Android-3DDC84?style=for-the-badge&logo=android&logoColor=white" alt="Android" />
  <img src="https://img.shields.io/badge/Motor-C%2B%2B20%20%7C%20Kotlin%20%7C%20OpenGL%20ES%202.0-1F4B99?style=for-the-badge" alt="Tech Stack" />
  <a href="LICENSE"><img src="https://img.shields.io/badge/Licencia-MIT-blue?style=for-the-badge" alt="Licencia MIT" /></a>
</p>

<p>
  <a href="https://github.com/toretto-encoder/sol-luz-leyenda/actions/workflows/android-apk.yml">
    <img src="https://github.com/toretto-encoder/sol-luz-leyenda/actions/workflows/android-apk.yml/badge.svg" alt="Compilar APK Android" />
  </a>
</p>

</div>

---

> [!IMPORTANT]
> **Aviso legal:** Este repositorio **no incluye** ROMs comerciales ni archivos de audio con copyright. El usuario debe aportar sus propias copias legales de las ROMs (`.md`, `.bin`, `.gen` o `.smd`) y, opcionalmente, las carpetas de banda sonora remasterizada (`.ogg`).

---

## ✨ Características principales

- **🖥️ Multipantalla real sin deformar (`4:3`, `16:9`, `8:7` y `1:1`):** visión ampliada nativa desde memoria de vídeo/WRAM con autodetección de pantalla, cero popping de sprites y arenas, transiciones y bordes pulidos a mano en los tres títulos.
- **⚡ 60 Hz fluidos y sin ralentizaciones:** motor nativo C++20 sincronizado a 60 fps con **Turbo 68K**, compilación optimizada (`ThinLTO + R8`) e interfaz **Grimorio** 100 % navegable con mando físico o pantalla táctil.
- **🎵 Banda sonora Original o Remasterizada híbrida (`.ogg`):** conserva el 100 % de los efectos y voces originales de Mega Drive mientras sustituye solo la música con bucles exactos, cambio instantáneo al vuelo sin reiniciar el tema y título de pista en pantalla.
- **🏆 156 logros offline en castellano:** retos completos para los 3 juegos evaluados a 60 Hz en C++, con captura automática del momento del desbloqueo, sonido de notificación, perfil con avatar de Telegram o galería, reinicio selectivo y tarjeta visual PNG exportable para compartir.
- **💾 Save States y Backup portable (`.sllbackup`):** guardado SRAM independiente por juego, 5 ranuras de Save State con miniatura y copia unificada (partidas, logros y perfil) con fusión inteligente para migrar tu progreso entre consolas Android.
- **🎨 7 filtros visuales GLSL y vibración háptica:** *Nítido*, *Suavizado* (xBR-lite edge-aware sin emborronar ni romper dithering), *Scanlines*, *LCD Grid*, *CRT*, *CRT Curvo* y *CRT Curvo+*, junto a respuesta háptica contextual calibrada.
- **✨ Trucos opcionales con control anti-trampas:** Modo Dios, One Shot, Desbloquear todo y ayudas exclusivas en *Light Crusader*; usar cualquier truco desactiva los logros únicamente en esa partida o ranura nativa.

---

## 🎮 Mejoras específicas por título

| Título | Estudio · Año | Mejoras destacadas |
| :--- | :---: | :--- |
| **Soleil** | Nextech · 1994 | Multipantalla completa sin popping, sombras y arenas de jefes pulidas, eliminación de glitches/parpadeos originales y corrección de errores de texto en castellano de 1994. |
| **The Story of Thor** | Ancient · 1994 | Soporte completo de 6 botones (físico y táctil), límite de sprites ampliado de **80 a 127** (adiós a sprites desaparecidos en jefes), guías sutiles en salidas inferiores (`4:3`/`16:9`) y créditos limpios. |
| **Light Crusader** | Treasure · 1995 | **Español por defecto** desde el primer arranque, menús/HUD/botones gráficos (`SI`/`NO`) traducidos, scroll isométrico suavizado, fin de dobles pulsaciones en inventario, marcas **`S`**/`H` en el mapa, jefes gigantes corregidos y accesos directos en 6 botones (`X` Mapa, `Y` Inventario, `Z` Magia). |

---

## ⚙️ Instalación y primeros pasos

1. **Instala la APK** descargándola desde [Releases](https://github.com/toretto-encoder/sol-luz-leyenda/releases) (`sol-luz-leyenda-v1.0-release.apk`) en tu dispositivo o consola Android (probado en pantallas `16:9`, `8:7` y `1:1`).
2. **Mapeo inicial de controles:** en el primer arranque, el asistente te guiará para configurar tu mando global (3 o 6 botones; se recomienda asignar `SELECT` a Abrir/Cerrar Menú).
3. **Importa tus ROMs:** pulsa **ROM** en cada tarjeta del launcher para seleccionar la ROM correspondiente (`.md`, `.bin`, `.gen` o `.smd`). La app valida automáticamente que cada archivo pertenezca al juego correcto.
4. **BSO Remasterizada (opcional):** pulsa **BSO** en cada juego y selecciona su carpeta de pistas `.ogg`. Cuando aparezca **BSO lista**, podrás alternar entre música original y remasterizada en cualquier momento desde el menú Grimorio.

---

## 🛠️ Compilación desde código fuente

El proyecto compila automáticamente la APK Release firmada y optimizada mediante **GitHub Actions** (`.github/workflows/android-apk.yml`), descargando en tiempo de compilación los núcleos open-source necesarios dentro de `third_party/`:

- **Requisitos locales (si compilas con Android Studio / Gradle):**
  - JDK 17 · Gradle 8.9
  - Android SDK `35` · Build-Tools `35.0.0` · NDK `27.0.12077973` · CMake `3.22.1`
  - Clonar en `third_party/` los tres núcleos open-source (`musashi`, `z80` y `ymfm`) siguiendo los pasos de [`.github/workflows/android-apk.yml`](.github/workflows/android-apk.yml).
  - Ejecutar `gradle assembleRelease` dentro de `android/`.

---

## 📁 Estructura del repositorio

```text
sol-luz-leyenda/
├── core/                  # Motor nativo C++20 (VDP multipantalla, CPU 68K, audio FM/PSG, logros a 60 Hz)
├── android/               # App Android (Kotlin, JNI, OpenGL ES 2.0, Launcher, Grimorio, BSO, Backups)
├── .github/workflows/     # Pipeline CI de compilación automática y verificación anti-ROM/anti-BSO
├── ESTADO_PROYECTO.md     # Diario técnico completo del desarrollo (Fases 0 a 10)
├── INSTRUCCIONES.md       # Directrices y reglas del proyecto
└── LICENSE                # Licencia MIT
```

---

## 🙏 Créditos y librerías Open-Source

- **Motorola 68000:** [Musashi](https://github.com/kstenerud/Musashi) por Karl Stenerud (Licencia MIT).
- **Zilog Z80:** [superzazu/z80](https://github.com/superzazu/z80) por Nicolas Allemand (Licencia MIT).
- **Yamaha YM2612 (FM):** [ymfm](https://github.com/aaronsgiles/ymfm) por Aaron Giles (Licencia BSD-3-Clause).
- **Catálogo de logros:** Adaptación offline al castellano de los 156 retos clásicos de [RetroAchievements](https://retroachievements.org/).

---

<div align="center">
  <sub>Hecho con cariño para preservar tres joyas eternas de Sega Mega Drive.</sub>
</div>
