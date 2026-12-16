#include "soleil/aspect_ratio.h"
#include "soleil/engine.h"

#include <algorithm>
#include <android/bitmap.h>
#include <cstdint>
#include <cstring>
#include <jni.h>
#include <string>
#include <vector>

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
        case 4:
            return soleil::AspectRatioMode::Ratio16_10;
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

JNIEXPORT jint JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetGameId(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return engine != nullptr ? static_cast<jint>(engine->getGameId()) : 0;
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeHasSixButton(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr && engine->hasSixButtonSupport()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeSetOverclock68k(
    JNIEnv*,
    jobject,
    jlong handle,
    jboolean enabled
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setOverclock68k(enabled == JNI_TRUE);
    }
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeIsOverclock68k(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr && engine->isOverclock68k()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeSetDebugGodMode(
    JNIEnv*,
    jobject,
    jlong handle,
    jboolean enabled
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setDebugGodMode(enabled == JNI_TRUE);
    }
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeIsDebugGodMode(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr && engine->isDebugGodMode()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeSetDebugDoubleJump(
    JNIEnv*,
    jobject,
    jlong handle,
    jboolean enabled
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setDebugDoubleJump(enabled == JNI_TRUE);
    }
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeIsDebugDoubleJump(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr && engine->isDebugDoubleJump()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeSetDebugNoWind(
    JNIEnv*,
    jobject,
    jlong handle,
    jboolean enabled
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setDebugNoWind(enabled == JNI_TRUE);
    }
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeIsDebugNoWind(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr && engine->isDebugNoWind()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeSetDebugNoIce(
    JNIEnv*,
    jobject,
    jlong handle,
    jboolean enabled
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setDebugNoIce(enabled == JNI_TRUE);
    }
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeIsDebugNoIce(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr && engine->isDebugNoIce()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeSetDebugOpenDoors(
    JNIEnv*,
    jobject,
    jlong handle,
    jboolean enabled
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setDebugOpenDoors(enabled == JNI_TRUE);
    }
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeIsDebugOpenDoors(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr && engine->isDebugOpenDoors()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeSetDebugOneShot(
    JNIEnv*,
    jobject,
    jlong handle,
    jboolean enabled
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setDebugOneShot(enabled == JNI_TRUE);
    }
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeIsDebugOneShot(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr && engine->isDebugOneShot()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeDebugUnlockAll(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->debugUnlockAll();
    }
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeDebugWarpRoom(
    JNIEnv*,
    jobject,
    jlong handle,
    jint roomId
) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr && engine->debugWarpRoom(roomId)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetDebugCurrentRoom(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return engine != nullptr ? static_cast<jint>(engine->getDebugCurrentRoom()) : -1;
}

JNIEXPORT jint JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetInGameMenuHintMode(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return engine != nullptr ? static_cast<jint>(engine->getInGameMenuHintMode()) : 0;
}

JNIEXPORT jlong JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetHapticTelemetry(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return engine != nullptr ? static_cast<jlong>(engine->getHapticTelemetry()) : 0L;
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetAchievementTelemetry(
    JNIEnv* env,
    jobject,
    jlong handle,
    jintArray outArray
) {
    auto* engine = fromHandle(handle);
    if (engine == nullptr || outArray == nullptr || env->GetArrayLength(outArray) < 16) {
        return JNI_FALSE;
    }
    int32_t buf[16]{};
    const bool ok = engine->getAchievementTelemetry(buf);
    jint tmp[16];
    for (int i = 0; i < 16; ++i) {
        tmp[i] = static_cast<jint>(buf[i]);
    }
    env->SetIntArrayRegion(outArray, 0, 16, tmp);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeResetAchievementsSession(
    JNIEnv*,
    jobject,
    jlong handle,
    jint graceFrames
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->resetAchievementsSession(static_cast<int>(graceFrames));
    }
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeMarkAchievementsCheatsTainted(
    JNIEnv*,
    jobject,
    jlong handle
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->markAchievementsCheatsTainted();
    }
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeSetTaintedSramSlotMask(
    JNIEnv*,
    jobject,
    jlong handle,
    jint mask
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setTaintedSramSlotMask(static_cast<int>(mask));
    }
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeSetUnlockedAchievementIds(
    JNIEnv* env,
    jobject,
    jlong handle,
    jintArray idsArray
) {
    auto* engine = fromHandle(handle);
    if (engine == nullptr || idsArray == nullptr) {
        return;
    }
    const jsize len = env->GetArrayLength(idsArray);
    std::vector<int> ids;
    if (len > 0) {
        ids.resize(static_cast<size_t>(len));
        jint* raw = env->GetIntArrayElements(idsArray, nullptr);
        if (raw != nullptr) {
            for (jsize i = 0; i < len; ++i) {
                ids[static_cast<size_t>(i)] = static_cast<int>(raw[i]);
            }
            env->ReleaseIntArrayElements(idsArray, raw, JNI_ABORT);
        }
    }
    engine->setUnlockedAchievementIds(ids);
}

JNIEXPORT jintArray JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeDrainUnlockedAchievements(
    JNIEnv* env,
    jobject,
    jlong handle
) {
    auto* engine = fromHandle(handle);
    if (engine == nullptr) {
        return env->NewIntArray(0);
    }
    const std::vector<int> newly = engine->drainUnlockedAchievements();
    if (newly.empty()) {
        return nullptr;
    }
    jintArray out = env->NewIntArray(static_cast<jsize>(newly.size()));
    if (out != nullptr) {
        std::vector<jint> tmp(newly.begin(), newly.end());
        env->SetIntArrayRegion(out, 0, static_cast<jsize>(tmp.size()), tmp.data());
    }
    return out;
}

JNIEXPORT jintArray JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetDebugZoneIds(JNIEnv* env, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    if (engine == nullptr) {
        return env->NewIntArray(0);
    }
    const std::vector<int> ids = engine->getDebugZoneIds();
    jintArray out = env->NewIntArray(static_cast<jsize>(ids.size()));
    if (out != nullptr && !ids.empty()) {
        std::vector<jint> tmp(ids.begin(), ids.end());
        env->SetIntArrayRegion(out, 0, static_cast<jsize>(tmp.size()), tmp.data());
    }
    return out;
}

JNIEXPORT jobjectArray JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetDebugZoneLabels(JNIEnv* env, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    jclass strClass = env->FindClass("java/lang/String");
    if (engine == nullptr || strClass == nullptr) {
        return env->NewObjectArray(0, strClass, nullptr);
    }
    const std::vector<std::string> labels = engine->getDebugZoneLabels();
    jobjectArray out = env->NewObjectArray(static_cast<jsize>(labels.size()), strClass, nullptr);
    if (out != nullptr) {
        for (size_t i = 0; i < labels.size(); ++i) {
            jstring s = env->NewStringUTF(labels[i].c_str());
            env->SetObjectArrayElement(out, static_cast<jsize>(i), s);
            env->DeleteLocalRef(s);
        }
    }
    return out;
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
        engine->setPad1State(static_cast<uint16_t>(buttonsMask & 0x0FFF));
    }
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeImportSram(
    JNIEnv* env,
    jobject,
    jlong handle,
    jbyteArray sramBytes
) {
    auto* engine = fromHandle(handle);
    if (engine == nullptr || sramBytes == nullptr) {
        return;
    }
    const jsize len = env->GetArrayLength(sramBytes);
    if (len <= 0) {
        return;
    }
    jbyte* raw = env->GetByteArrayElements(sramBytes, nullptr);
    if (raw != nullptr) {
        engine->importSram(reinterpret_cast<const uint8_t*>(raw), static_cast<size_t>(len));
        env->ReleaseByteArrayElements(sramBytes, raw, JNI_ABORT);
    }
}

JNIEXPORT jbyteArray JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeExportSram(JNIEnv* env, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    if (engine == nullptr) {
        return nullptr;
    }
    const auto& sram = engine->exportSram();
    jbyteArray out = env->NewByteArray(static_cast<jsize>(sram.size()));
    if (out != nullptr) {
        env->SetByteArrayRegion(
            out,
            0,
            static_cast<jsize>(sram.size()),
            reinterpret_cast<const jbyte*>(sram.data())
        );
    }
    return out;
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeIsSramDirty(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr && engine->isSramDirty()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeClearSramDirty(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->clearSramDirty();
    }
}

JNIEXPORT jint JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetSramDirtySlotMask(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr) ? static_cast<jint>(engine->getSramDirtySlotMask()) : 0;
}

JNIEXPORT jint JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetActiveNativeSaveSlot(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr) ? static_cast<jint>(engine->getActiveNativeSaveSlot()) : -1;
}

JNIEXPORT jint JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetOccupiedNativeSlotMask(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr) ? static_cast<jint>(engine->getOccupiedNativeSlotMask()) : 0;
}

JNIEXPORT jbyteArray JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeSaveState(JNIEnv* env, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    if (engine == nullptr) {
        return nullptr;
    }
    const std::vector<uint8_t> state = engine->saveState();
    if (state.empty()) {
        return nullptr;
    }
    jbyteArray out = env->NewByteArray(static_cast<jsize>(state.size()));
    if (out != nullptr) {
        env->SetByteArrayRegion(
            out,
            0,
            static_cast<jsize>(state.size()),
            reinterpret_cast<const jbyte*>(state.data())
        );
    }
    return out;
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeLoadState(
    JNIEnv* env,
    jobject,
    jlong handle,
    jbyteArray stateBytes
) {
    auto* engine = fromHandle(handle);
    if (engine == nullptr || stateBytes == nullptr) {
        return JNI_FALSE;
    }
    const jsize len = env->GetArrayLength(stateBytes);
    if (len <= 0) {
        return JNI_FALSE;
    }
    jbyte* raw = env->GetByteArrayElements(stateBytes, nullptr);
    if (raw == nullptr) {
        return JNI_FALSE;
    }
    const bool ok = engine->loadState(
        reinterpret_cast<const uint8_t*>(raw),
        static_cast<size_t>(len)
    );
    env->ReleaseByteArrayElements(stateBytes, raw, JNI_ABORT);
    return ok ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jint JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeDrainAudioPcm(
    JNIEnv* env,
    jobject,
    jlong handle,
    jshortArray outBuffer
) {
    auto* engine = fromHandle(handle);
    if (engine == nullptr || outBuffer == nullptr) {
        return 0;
    }
    const jsize capacity = env->GetArrayLength(outBuffer);
    if (capacity <= 0) {
        return 0;
    }
    constexpr size_t kMaxChunk = 4096U;
    int16_t temp[kMaxChunk];
    const size_t want = std::min(static_cast<size_t>(capacity), kMaxChunk);
    const size_t copied = engine->drainAudioPcm(temp, want);
    if (copied > 0U) {
        env->SetShortArrayRegion(
            outBuffer,
            0,
            static_cast<jsize>(copied),
            reinterpret_cast<const jshort*>(temp)
        );
    }
    return static_cast<jint>(copied);
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeSetBgmMuted(
    JNIEnv*,
    jobject,
    jlong handle,
    jboolean muted
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->setBgmMuted(muted == JNI_TRUE);
    }
}

JNIEXPORT jint JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetCurrentBgmId(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return engine != nullptr ? static_cast<jint>(engine->getCurrentBgmId()) : 0;
}

JNIEXPORT jint JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetBgmChangeSeq(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return engine != nullptr ? static_cast<jint>(engine->getBgmChangeSeq()) : 0;
}

JNIEXPORT jboolean JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeIsBgmPaused(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return (engine != nullptr && engine->isBgmPaused()) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jfloat JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeGetBgmFadeGain(JNIEnv*, jobject, jlong handle) {
    auto* engine = fromHandle(handle);
    return engine != nullptr ? engine->getBgmFadeGain() : 1.0f;
}

JNIEXPORT void JNICALL
Java_com_toretto_soleilrecomp_NativeEngine_nativeDebugTriggerBgm(
    JNIEnv*,
    jobject,
    jlong handle,
    jint trackId
) {
    auto* engine = fromHandle(handle);
    if (engine != nullptr) {
        engine->debugTriggerBgm(static_cast<int>(trackId));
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

    if (info.stride == rowBytes) {
        std::memcpy(dstBytes, srcBytes, rowBytes * static_cast<size_t>(frameH));
    } else {
        for (int y = 0; y < frameH; ++y) {
            std::memcpy(
                dstBytes + static_cast<size_t>(y) * info.stride,
                srcBytes + static_cast<size_t>(y) * rowBytes,
                rowBytes
            );
        }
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
