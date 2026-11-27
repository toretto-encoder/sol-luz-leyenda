#include "soleil/aspect_ratio.h"
#include "soleil/engine.h"

#include <android/bitmap.h>
#include <cstdint>
#include <cstring>
#include <jni.h>
#include <string>

namespace {

soleil::Engine* fromHandle(jlong handle) {
    return reinterpret_cast<soleil::Engine*>(handle);
}

soleil::AspectRatioMode toAspectMode(jint mode) {
    switch (mode) {
        case 0:
            return soleil::AspectRatioMode::Ratio4_3;
        case 1:
            return soleil::AspectRatioMode::Ratio16_9;
        case 2:
            return soleil::AspectRatioMode::Ratio8_7;
        case 3:
            return soleil::AspectRatioMode::Ratio1_1;
        default:
            return soleil::AspectRatioMode::Ratio4_3;
    }
}

} // namespace

extern "C" {

JNIEXPORT jlong JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeCreate(JNIEnv*, jobject) {
    auto* engine = new soleil::Engine();
    return reinterpret_cast<jlong>(engine);
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeDestroy(JNIEnv*, jobject, jlong handle) {
    delete fromHandle(handle);
}

JNIEXPORT jstring JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeLoadRom(
    JNIEnv* env,
    jobject,
    jlong handle,
    jbyteArray romBytes
) {
    auto* engine = fromHandle(handle);
    if (engine == nullptr) {
        return env->NewStringUTF("Motor no inicializado.");
    }
    if (romBytes == nullptr) {
        return env->NewStringUTF("No se recibieron datos de la ROM.");
    }

    const jsize length = env->GetArrayLength(romBytes);
    if (length <= 0) {
        return env->NewStringUTF("El archivo seleccionado esta vacio.");
    }

    jbyte* raw = env->GetByteArrayElements(romBytes, nullptr);
    if (raw == nullptr) {
        return env->NewStringUTF("Error de memoria al leer la ROM.");
    }

    std::string errorMsg;
    const bool ok = engine->loadRom(
        reinterpret_cast<const uint8_t*>(raw),
        static_cast<size_t>(length),
        errorMsg
    );
    env->ReleaseByteArrayElements(romBytes, raw, JNI_ABORT);

    return env->NewStringUTF(ok ? "" : errorMsg.c_str());
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeResetGame(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->resetGame();
    }
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeIsRomLoaded(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr && engine->isRomLoaded()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jfloat JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetTargetFps(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return engine != nullptr ? engine->getTargetFps() : 60.0f;
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeSetPad1State(
    JNIEnv*,
    jobject,
    jlong handle,
    jint buttonsMask
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setPad1State(static_cast<uint8_t>(buttonsMask & 0xFF));
    }
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeSetAspectRatio(
    JNIEnv*,
    jobject,
    jlong handle,
    jint mode
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setAspectRatio(toAspectMode(mode));
    }
}

JNIEXPORT jint JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetFrameWidth(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return engine != nullptr ? engine->getFrameWidth() : 0;
}

JNIEXPORT jint JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetFrameHeight(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return engine != nullptr ? engine->getFrameHeight() : 0;
}

JNIEXPORT jfloat JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetDisplayAspectRatio(
    JNIEnv*,
    jobject,
    jlong handle
) {
    auto* engine = fromHandle(handle);
    return engine != nullptr ? engine->getCurrentFrameConfig().displayAspectRatio : (4.0f / 3.0f);
}

JNIEXPORT jstring JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetStatusSummary(
    JNIEnv* env,
    jobject,
    jlong handle
) {
    auto* engine = fromHandle(handle);
    const std::string text = engine != nullptr ? engine->getStatusSummary() : "Motor inactivo";
    return env->NewStringUTF(text.c_str());
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeStepFrame(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->stepAndRender();
    }
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeCopyFramebuffer(
    JNIEnv* env,
    jobject,
    jlong handle,
    jobject bitmap
) {
    auto* engine = fromHandle(handle);
    if (engine == nullptr || bitmap == nullptr) {
        return JNI_FALSE;
    }

    AndroidBitmapInfo info{};
    if (AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }

    const int frameW = engine->getFrameWidth();
    const int frameH = engine->getFrameHeight();
    if (info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
        static_cast<int>(info.width) != frameW ||
        static_cast<int>(info.height) != frameH) {
        return JNI_FALSE;
    }

    void* pixels = nullptr;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS ||
        pixels == nullptr) {
        return JNI_FALSE;
    }

    const uint8_t* srcBytes = engine->getFramebufferRgba();
    auto* dstBytes = static_cast<uint8_t*>(pixels);
    const size_t rowBytes = static_cast<size_t>(frameW) * 4U;

    for (int y = 0; y < frameH; ++y) {
        std::memcpy(
            dstBytes + static_cast<size_t>(y) * info.stride,
            srcBytes + static_cast<size_t>(y) * rowBytes,
            rowBytes
        );
    }

    AndroidBitmap_unlockPixels(env, bitmap);
    return JNI_TRUE;
}

JNIEXPORT jintArray JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeFitViewport(
    JNIEnv* env,
    jobject,
    jint surfaceWidth,
    jint surfaceHeight,
    jfloat displayAspectRatio
) {
    const soleil::ViewportRect rect =
        soleil::fitViewport(surfaceWidth, surfaceHeight, displayAspectRatio);
    jintArray result = env->NewIntArray(4);
    if (result == nullptr) {
        return nullptr;
    }
    const jint values[4] = {rect.x, rect.y, rect.width, rect.height};
    env->SetIntArrayRegion(result, 0, 4, values);
    return result;
}

} // extern "C"
