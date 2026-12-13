package com.toretto.soleilrecomp

import android.opengl.GLES20

/**
 * Shaders GLSL OpenGL ES 2.0 optimizados para 60 fps estables en pantallas de alta densidad
 * (usa gamma rapida x*x / sqrt en lugar de pow() para maxima fluidez en Snapdragon/Mali):
 * - NÍTIDO, SUAVIZADO, SCANLINES, LCD GRID, CRT, CRT CURVO y CRT CURVO+.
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

    // 1) NÍTIDO (GL_NEAREST)
    const val FRAG_PASSTHROUGH = """
        precision highp float;
        uniform sampler2D uTexture;
        varying vec2 vTexCoord;
        void main() {
            gl_FragColor = texture2D(uTexture, vTexCoord);
        }
    """

    // 2) SUAVIZADO (Edge-aware xBR-lite: suaviza diagonales y curvas sin emborronar ni romper dithering)
    const val FRAG_SMOOTH = """
        precision highp float;
        uniform sampler2D uTexture;
        uniform vec2 uTexSize;
        uniform vec2 uOutSize;
        varying vec2 vTexCoord;

        mediump float colorDist(mediump vec3 a, mediump vec3 b) {
            mediump vec3 d = abs(a - b);
            mediump float y = dot(d, vec3(0.299, 0.587, 0.114));
            mediump float u = abs((a.b - a.g) - (b.b - b.g));
            mediump float v = abs((a.r - a.g) - (b.r - b.g));
            return y * 48.0 + u * 7.0 + v * 6.0;
        }

        void main() {
            vec2 texPos = vTexCoord * uTexSize;
            vec2 cell = floor(texPos);
            vec2 fp = fract(texPos) - 0.5;
            vec2 tc = (cell + 0.5) / uTexSize;
            vec2 invSize = 1.0 / uTexSize;

            float hx = (fp.x >= 0.0) ? invSize.x : -invSize.x;
            float hy = (fp.y >= 0.0) ? invSize.y : -invSize.y;

            mediump vec3 E      = texture2D(uTexture, tc).rgb;
            mediump vec3 N1     = texture2D(uTexture, tc + vec2(hx, 0.0)).rgb;
            mediump vec3 N2     = texture2D(uTexture, tc + vec2(0.0, hy)).rgb;
            mediump vec3 Din    = texture2D(uTexture, tc + vec2(hx, hy)).rgb;
            mediump vec3 N1opp  = texture2D(uTexture, tc + vec2(-hx, 0.0)).rgb;
            mediump vec3 N2opp  = texture2D(uTexture, tc + vec2(0.0, -hy)).rgb;

            // Suavizado sutil en bordes rectos (sin emborronar el interior del pixel)
            vec2 p = texPos - 0.5;
            vec2 fl = floor(p);
            vec2 fr = p - fl;
            vec2 scale = max(uOutSize / uTexSize, vec2(1.0));
            vec2 sharpness = max(scale * 0.42, vec2(1.45));
            vec2 aaUv = (fl + clamp((fr - 0.5) * sharpness + 0.5, 0.0, 1.0) + 0.5) * invSize;
            mediump vec3 softCol = texture2D(uTexture, aaUv).rgb;
            mediump vec3 baseCol = mix(E, softCol, 0.55);

            // Suavizado diagonal xBR-lite en esquinas (preserva dithering y lineas finas)
            mediump float dN1N2 = colorDist(N1, N2);
            mediump float dEN1  = colorDist(E, N1);
            mediump float dEN2  = colorDist(E, N2);
            mediump float dED   = colorDist(E, Din);
            mediump float dEOpp = min(colorDist(E, N1opp), colorDist(E, N2opp));

            bool cornerMatch  = (dN1N2 < 4.5) && (dEN1 > dN1N2 + 2.0) && (dEN2 > dN1N2 + 2.0);
            bool keepDiagonal = (dED <= dN1N2 + 1.5) && (dEOpp > 4.5);

            mediump vec3 outCol = baseCol;
            if (cornerMatch && !keepDiagonal) {
                float edge = abs(fp.x) + abs(fp.y);
                float aaW = clamp(1.15 / max(scale.x, 1.0), 0.06, 0.24);
                mediump float bevel = smoothstep(0.5 - aaW, 0.5 + aaW, edge);
                mediump vec3 cornerCol = 0.5 * (N1 + N2);
                outCol = mix(baseCol, cornerCol, bevel);
            }

            gl_FragColor = vec4(outCol, 1.0);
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
            mediump vec3 col = texture2D(uTexture, uv).rgb;
            mediump vec3 lin = col * col;
            mediump float luma = dot(lin, vec3(0.299, 0.587, 0.114));

            float yFrac = fract(vTexCoord.y * uTexSize.y);
            mediump float beam = 0.5 - 0.5 * cos(yFrac * 6.2831853);
            mediump float darkFloor = mix(0.46, 0.78, sqrt(luma));
            mediump float scan = mix(darkFloor, 1.08, beam);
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
            mediump vec3 cCenter = texture2D(uTexture, uv).rgb;
            mediump vec3 cSide = 0.5 * (
                texture2D(uTexture, clamp(uv - dx, 0.001, 0.999)).rgb +
                texture2D(uTexture, clamp(uv + dx, 0.001, 0.999)).rgb
            );
            mediump vec3 lin = cCenter * cCenter * 0.84 + cSide * cSide * 0.16;
            mediump float luma = dot(lin, vec3(0.299, 0.587, 0.114));

            // Calidez y riqueza de fosforo CRT Trinitron
            lin = mix(vec3(luma), lin, 1.07);
            lin *= vec3(1.03, 1.00, 0.96);

            float yFrac = fract(vTexCoord.y * uTexSize.y);
            mediump float beam = 0.5 - 0.5 * cos(yFrac * 6.2831853);
            mediump float darkFloor = mix(0.38, 0.74, sqrt(luma));
            mediump float scan = mix(darkFloor, 1.13, beam);
            lin *= scan;

            float sub = mod(floor(gl_FragCoord.x), 3.0);
            mediump vec3 grille = (sub < 0.5) ? vec3(1.06, 0.97, 0.97)
                                : (sub < 1.5) ? vec3(0.97, 1.06, 0.97)
                                              : vec3(0.97, 0.97, 1.06);
            lin *= grille;

            mediump vec2 vigUv = vTexCoord * 2.0 - 1.0;
            mediump float vig = 1.0 - dot(vigUv, vigUv) * 0.08;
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
            mediump vec3 cCenter = texture2D(uTexture, sampleUv).rgb;
            mediump vec3 cSide = 0.5 * (
                texture2D(uTexture, clamp(sampleUv - dx, 0.001, 0.999)).rgb +
                texture2D(uTexture, clamp(sampleUv + dx, 0.001, 0.999)).rgb
            );
            mediump vec3 lin = cCenter * cCenter * 0.84 + cSide * cSide * 0.16;
            mediump float luma = dot(lin, vec3(0.299, 0.587, 0.114));

            lin = mix(vec3(luma), lin, 1.07);
            lin *= vec3(1.03, 1.00, 0.96);

            float yFrac = fract(uv.y * uTexSize.y);
            mediump float beam = 0.5 - 0.5 * cos(yFrac * 6.2831853);
            mediump float darkFloor = mix(0.38, 0.74, sqrt(luma));
            mediump float scan = mix(darkFloor, 1.13, beam);
            lin *= scan;

            float sub = mod(floor(gl_FragCoord.x), 3.0);
            mediump vec3 grille = (sub < 0.5) ? vec3(1.06, 0.97, 0.97)
                                : (sub < 1.5) ? vec3(0.97, 1.06, 0.97)
                                              : vec3(0.97, 0.97, 1.06);
            lin *= grille;

            mediump float vig = 1.0 - dot(warped, warped) * 0.10;
            lin *= clamp(vig, 0.76, 1.0);

            mediump vec3 outCol = sqrt(clamp(lin, 0.0, 1.0));
            mediump float rim = smoothstep(-0.020, -0.005, dist) * (1.0 - smoothstep(-0.005, 0.003, dist));
            outCol = outCol * tubeMask + vec3(0.09, 0.10, 0.12) * rim;
            gl_FragColor = vec4(outCol, 1.0);
        }
    """

    // 7) CRT CURVO+ (curvatura claramente mas pronunciada que CRT CURVO sin pasarse)
    const val FRAG_CRT_CURVED_PLUS = """
        precision highp float;
        uniform sampler2D uTexture;
        uniform vec2 uTexSize;
        uniform vec2 uOutSize;
        varying vec2 vTexCoord;
        $SHARP_UV_HELPER
        void main() {
            vec2 centered = vTexCoord * 2.0 - 1.0;
            vec2 offset = centered.yx * 0.195;
            vec2 warped = centered + centered * offset * offset;
            warped *= 1.024;

            vec2 q = abs(warped) - vec2(1.0 - 0.098);
            float dist = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - 0.098;
            float tubeMask = 1.0 - smoothstep(-0.007, 0.004, dist);
            if (tubeMask <= 0.001) {
                gl_FragColor = vec4(0.0, 0.0, 0.0, 1.0);
                return;
            }

            vec2 uv = warped * 0.5 + 0.5;
            vec2 sampleUv = sharpUv(clamp(uv, 0.001, 0.999), uTexSize);
            vec2 dx = vec2(1.0 / uTexSize.x, 0.0);
            mediump vec3 cCenter = texture2D(uTexture, sampleUv).rgb;
            mediump vec3 cSide = 0.5 * (
                texture2D(uTexture, clamp(sampleUv - dx, 0.001, 0.999)).rgb +
                texture2D(uTexture, clamp(sampleUv + dx, 0.001, 0.999)).rgb
            );
            mediump vec3 lin = cCenter * cCenter * 0.84 + cSide * cSide * 0.16;
            mediump float luma = dot(lin, vec3(0.299, 0.587, 0.114));

            lin = mix(vec3(luma), lin, 1.07);
            lin *= vec3(1.03, 1.00, 0.96);

            float yFrac = fract(uv.y * uTexSize.y);
            mediump float beam = 0.5 - 0.5 * cos(yFrac * 6.2831853);
            mediump float darkFloor = mix(0.38, 0.74, sqrt(luma));
            mediump float scan = mix(darkFloor, 1.13, beam);
            lin *= scan;

            float sub = mod(floor(gl_FragCoord.x), 3.0);
            mediump vec3 grille = (sub < 0.5) ? vec3(1.06, 0.97, 0.97)
                                : (sub < 1.5) ? vec3(0.97, 1.06, 0.97)
                                              : vec3(0.97, 0.97, 1.06);
            lin *= grille;

            mediump float vig = 1.0 - dot(warped, warped) * 0.11;
            lin *= clamp(vig, 0.74, 1.0);

            mediump vec3 outCol = sqrt(clamp(lin, 0.0, 1.0));
            mediump float rim = smoothstep(-0.020, -0.005, dist) * (1.0 - smoothstep(-0.005, 0.003, dist));
            outCol = outCol * tubeMask + vec3(0.09, 0.10, 0.12) * rim;
            gl_FragColor = vec4(outCol, 1.0);
        }
    """

    fun fragmentSourceFor(mode: VisualFilterMode): String = when (mode) {
        VisualFilterMode.NONE -> FRAG_PASSTHROUGH
        VisualFilterMode.SMOOTH -> FRAG_SMOOTH
        VisualFilterMode.SCANLINES -> FRAG_SCANLINES
        VisualFilterMode.LCD -> FRAG_LCD
        VisualFilterMode.CRT -> FRAG_CRT_FLAT
        VisualFilterMode.CRT_CURVED -> FRAG_CRT_CURVED
        VisualFilterMode.CRT_CURVED_PLUS -> FRAG_CRT_CURVED_PLUS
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
