# Instrucciones del Proyecto — Sol, Luz y Leyenda (Trilogía RPG Mega Drive para Android)

## Proyecto
- **Nombre:** *Sol, Luz y Leyenda* (subtítulo visual previsto para la edición final: *La Trinidad Dorada*).
- **Descripción:** Launcher y recompilación/mejora nativa para Android de la trilogía Action-RPG en castellano de Sega Mega Drive: *Soleil*, *The Story of Thor* y *Light Crusader*.
- **Repositorio:** https://github.com/toretto-encoder/soleil-recomp

## Perfil del usuario
- No sabe programar. El asistente se encarga de toda la parte técnica, arquitectura, código y compilación.
- El usuario aporta las ROMs en local, toma decisiones sobre mejoras y prueba las APK en Android (Anbernic RG Rotate `1:1`, Retroid Pocket Classic `8:7` 6 botones y Retroid Pocket DUO `16:9`).
- Explicar siempre en castellano y con lenguaje sencillo cualquier paso que deba hacer el usuario.

## Objetivos principales
1. Integrar *Soleil*, *The Story of Thor* y *Light Crusader* en un único launcher Android compilado automáticamente mediante GitHub Actions.
2. Soportar múltiples relaciones de aspecto sin deformar la imagen (`4:3`, `16:9`, `8:7`, `1:1`) con mejoras a medida por juego, sin romper *Soleil*.
3. Usar herramientas temporales de depuración («Modo Dios») para revisar todos los mapas rápidamente y retirarlas en la versión final.
4. En la recta final (Fase 8): diseño visual definitivo del launcher (*La Trinidad Dorada*), sistema propio de logros offline, filtros visuales, soporte de BSO remasterizada local, trucos opcionales y save states.

## Reglas estrictas
- **NUNCA** subir la ROM ni archivos con copyright a GitHub. Mantener siempre la carpeta `rom_local/` y las extensiones `.md`, `.bin`, `.gen` y `.smd` en `.gitignore`.
- Avanzar por fases pequeñas y verificables. No romper lo que ya funciona.
- **REGLA PERMANENTE DE PRUEBAS (OBLIGATORIA SIEMPRE):** Por cada cambio, arreglo o escena concreta que se implemente en cualquier juego (mientras `DEBUG_TOOLS_ENABLED` esté activo), añadir **siempre** un acceso directo en **Debug → Saltar a zona destacada** (al principio de la lista) que active automáticamente **todos los flags, triggers, línea temporal y entrada/coordenadas necesarios** para poder comprobar ese cambio o combate al instante sin jugar hasta allí.
- Cuando la conversación se vuelva larga o pesada en consumo de tokens, actualizar un resumen limpio del estado del proyecto en `ESTADO_PROYECTO.md` y avisar al usuario para compactar o abrir un chat nuevo sin perder contexto.
