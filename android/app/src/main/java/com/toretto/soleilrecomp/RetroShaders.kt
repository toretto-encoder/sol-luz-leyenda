package com.toretto.soleilrecomp

import android.opengl.GLES20

/**
 * Shaders GLSL OpenGL ES 2.0 optimizados para 60 fps estables en pantallas de alta densidad
 * (usa gamma rapida x*x / sqrt en lugar de pow() para maxima fluidez en Snapdragon/Mali):
 * - NÍTIDO, SUAVIZADO, SCANLINES, LCD GRID, CRT, CRT CURVO y CRT CURVO CON MARCO.
 */
object RetroShaders {

    const val VERTEX_SHADER = """
        attribute vec2 aPos;
        attribute vec2 aTexCoord;
        varying vec2 vTexCoord;
        void main() {
            vTexCoord = aTexCoord;
            gl_Position = vec4(aPos, 0.0, 1.0);
        }
    """

    private const val SHARP_UV_HELPER = """
        vec2 sharpUv(vec2 uv, vec2 texSize) {
            vec2 p = uv * texSize + 0.5;
            vec2 i = floor(p);
            vec2 f = p - i;
            f = f * f * (3.0 - 2.0 * f);
            return (i + f - 0.5) / texSize;
        }
    """

    // 1) NÍTIDO (GL_NEAREST) y 2) SUAVIZADO (GL_LINEAR)
    const val FRAG_PASSTHROUGH = """
        precision highp float;
        uniform sampler2D uTexture;
        varying vec2 vTexCoord;
        void main() {
            gl_FragColor = texture2D(uTexture, vTexCoord);
        }
    """

    // 3) SCANLINES
    const val FRAG_SCANLINES = """
        precision highp float;
        uniform sampler2D uTexture;
        uniform vec2 uTexSize;
        uniform vec2 uOutSize;
        varying vec2 vTexCoord;
        $SHARP_UV_HELPER
        void main() {
            vec2 uv = sharpUv(vTexCoord, uTexSize);
            vec3 col = texture2D(uTexture, uv).rgb;
            vec3 lin = col * col;
            float luma = dot(lin, vec3(0.299, 0.587, 0.114));

            float yFrac = fract(vTexCoord.y * uTexSize.y);
            float beam = 0.5 - 0.5 * cos(yFrac * 6.2831853);
            float darkFloor = mix(0.46, 0.78, sqrt(luma));
            float scan = mix(darkFloor, 1.08, beam);
            lin *= scan;

            gl_FragColor = vec4(sqrt(clamp(lin, 0.0, 1.0)), 1.0);
        }
    """

    // 4) LCD GRID
    const val FRAG_LCD = """
        precision highp float;
        uniform sampler2D uTexture;
        uniform vec2 uTexSize;
        uniform vec2 uOutSize;
        varying vec2 vTexCoord;
        $SHARP_UV_HELPER
        void main() {
            vec2 uv = sharpUv(vTexCoord, uTexSize);
            vec3 col = texture2D(uTexture, uv).rgb;

            vec2 cell = fract(vTexCoord * uTexSize);
            vec2 pxScale = max(uOutSize / uTexSize, vec2(1.0));
            vec2 aa = clamp(1.15 / pxScale, 0.07, 0.26);
            vec2 border = smoothstep(vec2(0.0), aa, cell) * smoothstep(vec2(0.0), aa, 1.0 - cell);
            float gridMask = mix(0.74, 1.04, border.x * border.y);

            gl_FragColor = vec4(clamp(col * gridMask, 0.0, 1.0), 1.0);
        }
    """

    // 5) CRT (plano, fosforo calido + glow horizontal rapido + rejilla RGB)
    const val FRAG_CRT_FLAT = """
        precision highp float;
        uniform sampler2D uTexture;
        uniform vec2 uTexSize;
        uniform vec2 uOutSize;
        varying vec2 vTexCoord;
        $SHARP_UV_HELPER
        void main() {
            vec2 uv = sharpUv(vTexCoord, uTexSize);
            vec2 dx = vec2(1.0 / uTexSize.x, 0.0);
            vec3 cCenter = texture2D(uTexture, uv).rgb;
            vec3 cSide = 0.5 * (
                texture2D(uTexture, clamp(uv - dx, 0.001, 0.999)).rgb +
                texture2D(uTexture, clamp(uv + dx, 0.001, 0.999)).rgb
            );
            vec3 lin = cCenter * cCenter * 0.84 + cSide * cSide * 0.16;
            float luma = dot(lin, vec3(0.299, 0.587, 0.114));

            // Calidez y riqueza de fosforo CRT Trinitron
            lin = mix(vec3(luma), lin, 1.07);
            lin *= vec3(1.03, 1.00, 0.96);

            float yFrac = fract(vTexCoord.y * uTexSize.y);
            float beam = 0.5 - 0.5 * cos(yFrac * 6.2831853);
            float darkFloor = mix(0.38, 0.74, sqrt(luma));
            float scan = mix(darkFloor, 1.13, beam);
            lin *= scan;

            float sub = mod(floor(gl_FragCoord.x), 3.0);
            vec3 grille = (sub < 0.5) ? vec3(1.06, 0.97, 0.97)
                        : (sub < 1.5) ? vec3(0.97, 1.06, 0.97)
                                      : vec3(0.97, 0.97, 1.06);
            lin *= grille;

            vec2 vigUv = vTexCoord * 2.0 - 1.0;
            float vig = 1.0 - dot(vigUv, vigUv) * 0.08;
            lin *= clamp(vig, 0.80, 1.0);

            gl_FragColor = vec4(sqrt(clamp(lin, 0.0, 1.0)), 1.0);
        }
    """

    // 6) CRT CURVO (sin marco, curvatura suave comoda)
    const val FRAG_CRT_CURVED = """
        precision highp float;
        uniform sampler2D uTexture;
        uniform vec2 uTexSize;
        uniform vec2 uOutSize;
        varying vec2 vTexCoord;
        $SHARP_UV_HELPER
        void main() {
            vec2 centered = vTexCoord * 2.0 - 1.0;
            vec2 offset = centered.yx * 0.145;
            vec2 warped = centered + centered * offset * offset;
            warped *= 1.014;

            vec2 q = abs(warped) - vec2(1.0 - 0.075);
            float dist = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - 0.075;
            float tubeMask = 1.0 - smoothstep(-0.007, 0.004, dist);
            if (tubeMask <= 0.001) {
                gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                return;
            }

            vec2 uv = warped * 0.5 + 0.5;
            vec2 sampleUv = sharpUv(clamp(uv, 0.001, 0.999), uTexSize);
            vec2 dx = vec2(1.0 / uTexSize.x, 0.0);
            vec3 cCenter = texture2D(uTexture, sampleUv).rgb;
            vec3 cSide = 0.5 * (
                texture2D(uTexture, clamp(sampleUv - dx, 0.001, 0.999)).rgb +
                texture2D(uTexture, clamp(sampleUv + dx, 0.001, 0.999)).rgb
            );
            vec3 lin = cCenter * cCenter * 0.84 + cSide * cSide * 0.16;
            float luma = dot(lin, vec3(0.299, 0.587, 0.114));

            lin = mix(vec3(luma), lin, 1.07);
            lin *= vec3(1.03, 1.00, 0.96);

            float yFrac = fract(uv.y * uTexSize.y);
            float beam = 0.5 - 0.5 * cos(yFrac * 6.2831853);
            float darkFloor = mix(0.38, 0.74, sqrt(luma));
            float scan = mix(darkFloor, 1.13, beam);
            lin *= scan;

            float sub = mod(floor(gl_FragCoord.x), 3.0);
            vec3 grille = (sub < 0.5) ? vec3(1.06, 0.97, 0.97)
                        : (sub < 1.5) ? vec3(0.97, 1.06, 0.97)
                                      : vec3(0.97, 0.97, 1.06);
            lin *= grille;

            float vig = 1.0 - dot(warped, warped) * 0.10;
            lin *= clamp(vig, 0.76, 1.0);

            vec3 outCol = sqrt(clamp(lin, 0.0, 1.0));
            float rim = smoothstep(-0.020, -0.005, dist) * (1.0 - smoothstep(-0.005, 0.003, dist));
            outCol = outCol * tubeMask + vec3(0.09, 0.10, 0.12) * rim;
            gl_FragColor = vec4(outCol, 1.0);
        }
    """

    // 7) CRT CURVO CON MARCO (televisor retro completo: carcasa biselada + sombra interior + LED de encendido)
    const val FRAG_CRT_CURVED_BEZEL = """
        precision highp float;
        uniform sampler2D uTexture;
        uniform vec2 uTexSize;
        uniform vec2 uOutSize;
        varying vec2 vTexCoord;
        $SHARP_UV_HELPER
        void main() {
            vec2 centered = vTexCoord * 2.0 - 1.0;
            // Encuadre ligeramente menor para mostrar el marco real de televisor alrededor del tubo
            vec2 framePos = centered * 1.075;
            vec2 offset = framePos.yx * 0.145;
            vec2 warped = framePos + framePos * offset * offset;

            vec2 q = abs(warped) - vec2(1.0 - 0.085);
            float dist = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - 0.085;

            if (dist > 0.0) {
                // Carcasa de televisor CRT retro (plastico grafito con bisel 3D y luz superior)
                float topLight = mix(0.115, 0.068, vTexCoord.y);
                vec3 housing = vec3(topLight * 0.95, topLight * 0.98, topLight * 1.06);

                // Bisel interior hundido alrededor del cristal del tubo
                float recess = smoothstep(0.0, 0.032, dist);
                float bevelHi = smoothstep(0.018, 0.034, dist) * (1.0 - smoothstep(0.034, 0.055, dist));
                float dirLight = (centered.y > 0.0) ? 1.35 : 0.65;
                housing = housing * mix(0.28, 1.0, recess) + vec3(0.045) * bevelHi * dirLight;

                // Borde exterior oscuro de la carcasa
                float outerEdge = max(abs(centered.x), abs(centered.y));
                housing *= 1.0 - smoothstep(0.975, 1.0, outerEdge) * 0.65;

                // Pequeño LED verde de encendido en la esquina inferior derecha del marco
                vec2 ledPos = vec2(0.86, 0.968);
                vec2 ledDelta = (vTexCoord - ledPos) * vec2(uOutSize.x / max(uOutSize.y, 1.0), 1.0);
                float ledDist = length(ledDelta);
                float ledCore = 1.0 - smoothstep(0.004, 0.009, ledDist);
                float ledGlow = 1.0 - smoothstep(0.006, 0.028, ledDist);
                housing += vec3(0.18, 0.95, 0.35) * ledCore + vec3(0.04, 0.24, 0.08) * ledGlow;

                gl_FragColor = vec4(clamp(housing, 0.0, 1.0), 1.0);
                return;
            }

            vec2 uv = warped * 0.5 + 0.5;
            vec2 sampleUv = sharpUv(clamp(uv, 0.001, 0.999), uTexSize);
            vec2 dx = vec2(1.0 / uTexSize.x, 0.0);
            vec3 cCenter = texture2D(uTexture, sampleUv).rgb;
            vec3 cSide = 0.5 * (
                texture2D(uTexture, clamp(sampleUv - dx, 0.001, 0.999)).rgb +
                texture2D(uTexture, clamp(sampleUv + dx, 0.001, 0.999)).rgb
            );
            vec3 lin = cCenter * cCenter * 0.84 + cSide * cSide * 0.16;
            float luma = dot(lin, vec3(0.299, 0.587, 0.114));

            lin = mix(vec3(luma), lin, 1.07);
            lin *= vec3(1.03, 1.00, 0.96);

            float yFrac = fract(uv.y * uTexSize.y);
            float beam = 0.5 - 0.5 * cos(yFrac * 6.2831853);
            float darkFloor = mix(0.38, 0.74, sqrt(luma));
            float scan = mix(darkFloor, 1.13, beam);
            lin *= scan;

            float sub = mod(floor(gl_FragCoord.x), 3.0);
            vec3 grille = (sub < 0.5) ? vec3(1.06, 0.97, 0.97)
                        : (sub < 1.5) ? vec3(0.97, 1.06, 0.97)
                                      : vec3(0.97, 0.97, 1.06);
            lin *= grille;

            // Sombra interior del marco sobre el borde del cristal del tubo
            float innerShadow = smoothstep(0.0, -0.028, dist);
            float vig = 1.0 - dot(warped, warped) * 0.09;
            lin *= clamp(vig, 0.78, 1.0) * mix(0.30, 1.0, innerShadow);

            gl_FragColor = vec4(sqrt(clamp(lin, 0.0, 1.0)), 1.0);
        }
    """

    fun fragmentSourceFor(mode: VisualFilterMode): String = when (mode) {
        VisualFilterMode.NONE, VisualFilterMode.SMOOTH -> FRAG_PASSTHROUGH
        VisualFilterMode.SCANLINES -> FRAG_SCANLINES
        VisualFilterMode.LCD -> FRAG_LCD
        VisualFilterMode.CRT -> FRAG_CRT_FLAT
        VisualFilterMode.CRT_CURVED -> FRAG_CRT_CURVED
        VisualFilterMode.CRT_CURVED_BEZEL -> FRAG_CRT_CURVED_BEZEL
    }

    fun buildProgram(vertexSrc: String, fragmentSrc: String): Int {
        val vs = compileShader(GLES20.GL_VERTEX_SHADER, vertexSrc)
        if (vs == 0) return 0
        val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, fragmentSrc)
        if (fs == 0) {
            GLES20.glDeleteShader(vs)
            return 0
        }
        val program = GLES20.glCreateProgram()
        if (program == 0) {
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
            return 0
        }
        GLES20.glAttachShader(program, vs)
        GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        val linkStatus = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linkStatus, 0)
        GLES20.glDeleteShader(vs)
        GLES20.glDeleteShader(fs)
        if (linkStatus[0] == 0) {
            GLES20.glDeleteProgram(program)
            return 0
        }
        return program
    }

    private fun compileShader(type: Int, src: String): Int {
        val shader = GLES20.glCreateShader(type)
        if (shader == 0) return 0
        GLES20.glShaderSource(shader, src)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            GLES20.glDeleteShader(shader)
            return 0
        }
        return shader
    }
}
