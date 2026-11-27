# Instrucciones del Proyecto — Soleil Recomp (Android)

## Proyecto
- **Descripción:** Recompilación de *Soleil* (Sega Mega Drive) para Android.
- **Repositorio:** https://github.com/toretto-encoder/soleil-recomp

## Perfil del usuario
- No sabe programar. El asistente se encarga de toda la parte técnica, arquitectura, código y compilación.
- El usuario aporta la ROM en local, toma decisiones sobre mejoras y prueba las APK en Android.
- Explicar siempre en castellano y con lenguaje sencillo cualquier paso que deba hacer el usuario.

## Objetivos principales
1. Lograr una versión jugable de *Soleil* para Android compilada automáticamente como APK mediante GitHub Actions.
2. Soportar múltiples relaciones de aspecto sin deformar la imagen: `4:3`, `16:9`, `8:7` y `1:1`.
3. Mantener el código limpio y modular para ir añadiendo mejoras de calidad de vida y extras que se le ocurran al usuario.

## Reglas estrictas
- **NUNCA** subir la ROM ni archivos con copyright a GitHub. Mantener siempre la carpeta `rom_local/` y las extensiones `.md`, `.bin`, `.gen` y `.smd` en `.gitignore`.
- Avanzar por fases pequeñas y verificables. No romper lo que ya funciona.
- Cuando la conversación se vuelva larga o pesada en consumo de tokens, actualizar un resumen limpio del estado del proyecto en `ESTADO_PROYECTO.md` y avisar al usuario para compactar o abrir un chat nuevo sin perder contexto.
