# Soleil Recomp (Android)

Proyecto de recompilación y motor modular de *Soleil* (Sega Mega Drive) enfocado a Android, con soporte para múltiples relaciones de aspecto sin deformación (`4:3`, `16:9`, `8:7` y `1:1`) y compilación automática de APK mediante GitHub Actions.

> **Aviso legal:** Este repositorio **no contiene** ninguna ROM ni archivos con copyright. La ROM del juego se mantiene estrictamente en local dentro de `rom_local/` (bloqueada en `.gitignore`).

## Estructura del proyecto
- `INSTRUCCIONES.md`: Reglas fijas y objetivos del proyecto.
- `core/`: Motor nativo C++20 modular (relaciones de aspecto, vídeo VDP, CPU 68000 y audio).
- `android/`: Aplicación Android (Kotlin + JNI + NDK/CMake).
- `tools/recomp/`: Herramientas locales de análisis y recompilación (sin ROMs).
- `.github/workflows/android-apk.yml`: Compilación automática de la APK de prueba.
