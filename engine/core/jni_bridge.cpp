// Unified JNI bridge connecting com.brextreme.port.NativeEngine <-> engine/*
#ifdef __ANDROID__
#include <jni.h>
#include <SDL3/SDL.h>
#endif

#include <algorithm>
#include <atomic>
#include <cstdio>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#include "core/cheats.h"
#include "core/config.h"
#include "core/log.h"
#include "core/logger.h"
#include "core/storage.h"
#include "input/pad_hub.h"
#include "mods/model_importer.h"

namespace br::jni {

#ifdef __ANDROID__
namespace {
JavaVM* g_vm = nullptr;
jclass g_bridge_cls = nullptr;
jmethodID g_mid_menu_nav = nullptr;
jmethodID g_mid_rumble = nullptr;
jmethodID g_mid_decode_image = nullptr;
std::mutex g_jni_mutex;

JNIEnv* GetEnv(bool& detach) {
    detach = false;
    if (!g_vm) return nullptr;
    JNIEnv* env = nullptr;
    if (g_vm->GetEnv(reinterpret_cast<void**>(&env), JNI_VERSION_1_6) == JNI_EDETACHED) {
        if (g_vm->AttachCurrentThread(&env, nullptr) == JNI_OK) detach = true;
        else return nullptr;
    }
    return env;
}
}  // namespace

void NotifyMenuNav(int action) {
    std::lock_guard<std::mutex> lk(g_jni_mutex);
    if (!g_bridge_cls || !g_mid_menu_nav) return;
    bool detach = false;
    if (JNIEnv* env = GetEnv(detach)) {
        env->CallStaticVoidMethod(g_bridge_cls, g_mid_menu_nav, jint(action));
        if (env->ExceptionCheck()) env->ExceptionClear();
        if (detach) g_vm->DetachCurrentThread();
    }
}

void NotifyRumble(int left, int right) {
    std::lock_guard<std::mutex> lk(g_jni_mutex);
    if (!g_bridge_cls || !g_mid_rumble) return;
    bool detach = false;
    if (JNIEnv* env = GetEnv(detach)) {
        env->CallStaticVoidMethod(g_bridge_cls, g_mid_rumble, jint(left), jint(right));
        if (env->ExceptionCheck()) env->ExceptionClear();
        if (detach) g_vm->DetachCurrentThread();
    }
}

bool DecodeImageRgba(const uint8_t* encoded, size_t len, int target_dim, std::vector<uint8_t>& out_rgba) {
    if (!encoded || len == 0 || target_dim <= 0) return false;
    jclass cls = nullptr;
    jmethodID mid = nullptr;
    {
        std::lock_guard<std::mutex> lk(g_jni_mutex);
        cls = g_bridge_cls;
        mid = g_mid_decode_image;
    }
    if (!cls || !mid) return false;
    bool detach = false;
    JNIEnv* env = GetEnv(detach);
    if (!env) return false;

    jbyteArray j_in = env->NewByteArray(jsize(len));
    if (!j_in) {
        if (detach) g_vm->DetachCurrentThread();
        return false;
    }
    env->SetByteArrayRegion(j_in, 0, jsize(len), reinterpret_cast<const jbyte*>(encoded));
    jbyteArray j_out = reinterpret_cast<jbyteArray>(
        env->CallStaticObjectMethod(cls, mid, j_in, jint(target_dim)));
    env->DeleteLocalRef(j_in);
    if (env->ExceptionCheck()) {
        env->ExceptionClear();
        if (j_out) env->DeleteLocalRef(j_out);
        if (detach) g_vm->DetachCurrentThread();
        return false;
    }
    bool ok = false;
    if (j_out) {
        jsize olen = env->GetArrayLength(j_out);
        if (olen == target_dim * target_dim * 4) {
            out_rgba.resize(size_t(olen));
            env->GetByteArrayRegion(j_out, 0, olen, reinterpret_cast<jbyte*>(out_rgba.data()));
            ok = true;
        }
        env->DeleteLocalRef(j_out);
    }
    if (detach) g_vm->DetachCurrentThread();
    return ok;
}

static std::string FromJString(JNIEnv* env, jstring js) {
    if (!js) return {};
    const char* c = env->GetStringUTFChars(js, nullptr);
    std::string s = c ? c : "";
    if (c) env->ReleaseStringUTFChars(js, c);
    return s;
}

extern "C" {

JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM* vm, void*) {
    g_vm = vm;
    return JNI_VERSION_1_6;
}

JNIEXPORT void JNICALL Java_com_brextreme_port_NativeEngine_nativeInitBridge(
    JNIEnv* env, jclass cls, jstring jProjectDir, jstring jInternalDir, jstring jCustomIso) {
    {
        std::lock_guard<std::mutex> lk(g_jni_mutex);
        if (!g_bridge_cls) {
            g_bridge_cls = reinterpret_cast<jclass>(env->NewGlobalRef(cls));
            g_mid_menu_nav = env->GetStaticMethodID(g_bridge_cls, "onNativeMenuNav", "(I)V");
            g_mid_rumble = env->GetStaticMethodID(g_bridge_cls, "onNativeRumble", "(II)V");
            g_mid_decode_image = env->GetStaticMethodID(g_bridge_cls, "decodeImageToRgba", "([BI)[B");
        }
    }
    std::string proj = FromJString(env, jProjectDir);
    std::string intern = FromJString(env, jInternalDir);
    std::string iso = FromJString(env, jCustomIso);

    br::storage::Configure(proj, intern, iso);
    br::logger::Initialize(br::storage::Paths().project_dir);
    br::config::SetConfigDir(br::storage::Paths().config_dir);
    br::config::Load();
    br::logger::SetVerbose(br::config::Current().verbose_log);
    br::cheats::Configure(br::config::Current().unlimited_health, br::config::Current().unlimited_mana);
    LOGI("jni: bridge initialized | project=%s | iso=%s", proj.c_str(), iso.c_str());
}

JNIEXPORT void JNICALL Java_com_brextreme_port_NativeEngine_nativeSetIsoPath(
    JNIEnv* env, jclass, jstring jIsoPath) {
    std::string iso = FromJString(env, jIsoPath);
    br::storage::SetCustomIso(iso);
    LOGI("jni: ISO path updated at runtime: %s", iso.c_str());
}

JNIEXPORT void JNICALL Java_com_brextreme_port_NativeEngine_nativeSetTouchPad(
    JNIEnv*, jclass, jint buttons, jint analogMask, jint lx, jint ly, jint rx, jint ry) {
    br::pad::SetTouchState(uint32_t(buttons), uint32_t(analogMask),
                           int16_t(lx), int16_t(ly), int16_t(rx), int16_t(ry));
}

JNIEXPORT void JNICALL Java_com_brextreme_port_NativeEngine_nativeSetOverlayOpen(
    JNIEnv*, jclass, jboolean open) {
    br::pad::SetOverlayActive(open == JNI_TRUE);
    if (open == JNI_TRUE) br::pad::ClearTouchState();
}

JNIEXPORT void JNICALL Java_com_brextreme_port_NativeEngine_nativeApplyConfig(
    JNIEnv*, jclass,
    jint renderScale, jint aspectMode, jint fpsLimit, jboolean vsync, jboolean frameSkip,
    jint anisotropy, jint postFilter, jboolean fxaa,
    jint masterVolume, jboolean muted, jint audioLatency,
    jboolean hapticTouch, jboolean gamepadRumble, jint consoleLang,
    jboolean showFpsHud, jboolean verboseLog,
    jboolean unlimitedHealth, jboolean unlimitedMana) {
    auto& c = br::config::Current();
    c.render_scale = uint32_t(renderScale);
    c.aspect_mode = uint32_t(aspectMode);
    c.fps_limit = uint32_t(fpsLimit);
    c.vsync = (vsync == JNI_TRUE);
    c.frame_skip = (frameSkip == JNI_TRUE);
    c.anisotropy = uint32_t(anisotropy);
    c.post_filter = uint32_t(postFilter);
    c.fxaa = (fxaa == JNI_TRUE);
    c.master_volume = uint32_t(masterVolume);
    c.muted = (muted == JNI_TRUE);
    c.audio_latency = uint32_t(audioLatency);
    c.haptic_touch = (hapticTouch == JNI_TRUE);
    c.gamepad_rumble = (gamepadRumble == JNI_TRUE);
    c.console_language = uint32_t(consoleLang);
    c.show_fps_hud = (showFpsHud == JNI_TRUE);
    c.verbose_log = (verboseLog == JNI_TRUE);
    c.unlimited_health = (unlimitedHealth == JNI_TRUE);
    c.unlimited_mana = (unlimitedMana == JNI_TRUE);

    br::logger::SetVerbose(c.verbose_log);
    br::cheats::Configure(c.unlimited_health, c.unlimited_mana);
    br::config::Save();
    LOGI("jni: settings updated (scale=%u%%, aspect=%u, fps=%u, vol=%u%%, inf_hp=%d, inf_mana=%d)",
         c.render_scale, c.aspect_mode, c.fps_limit, c.master_volume,
         int(c.unlimited_health), int(c.unlimited_mana));
}

JNIEXPORT jfloatArray JNICALL Java_com_brextreme_port_NativeEngine_nativeGetTelemetry(JNIEnv* env, jclass) {
    jfloatArray arr = env->NewFloatArray(4);
    if (!arr) return nullptr;
    const auto& tel = br::config::Telemetry();
    jfloat vals[4] = {
        tel.fps.load(std::memory_order_relaxed),
        tel.frame_ms.load(std::memory_order_relaxed),
        static_cast<jfloat>(tel.frames_presented.load(std::memory_order_relaxed)),
        tel.sim_fps.load(std::memory_order_relaxed),
    };
    env->SetFloatArrayRegion(arr, 0, 4, vals);
    return arr;
}

JNIEXPORT jstring JNICALL Java_com_brextreme_port_NativeEngine_nativeGetLogPath(JNIEnv* env, jclass) {
    return env->NewStringUTF(br::logger::ActiveLogPath().c_str());
}

JNIEXPORT jstring JNICALL Java_com_brextreme_port_NativeEngine_nativeReadLogTail(JNIEnv* env, jclass, jint maxLines) {
    std::string tail = br::logger::ReadTail(std::max(1, int(maxLines)));
    return env->NewStringUTF(tail.c_str());
}

JNIEXPORT void JNICALL Java_com_brextreme_port_NativeEngine_nativeClearLogs(JNIEnv*, jclass) {
    br::logger::ClearLogs();
    LOGI("jni: logs cleared by user");
}

JNIEXPORT jstring JNICALL Java_com_brextreme_port_NativeEngine_nativeImportHumanModel(
    JNIEnv* env, jclass, jstring jModelPath, jstring jCharCode, jint costumeSlot, jint rotYDeg, jint scalePct,
    jint rigMode) {
    br::mods::ImportOptions opts;
    opts.char_code = FromJString(env, jCharCode);
    opts.costume_slot = int(costumeSlot);
    opts.rot_y_deg = int(rotYDeg);
    opts.scale_pct = int(scalePct);
    opts.manual_rig = (int(rigMode) == 1);
    auto r = br::mods::ImportHumanModel(FromJString(env, jModelPath), opts);
    std::string out = (r.ok ? "OK|" : "ERR|") + r.message;
    return env->NewStringUTF(out.c_str());
}

JNIEXPORT jboolean JNICALL Java_com_brextreme_port_NativeEngine_nativeResetHumanModel(
    JNIEnv* env, jclass, jstring jCharCode, jint costumeSlot) {
    return br::mods::ResetHumanModel(FromJString(env, jCharCode), int(costumeSlot)) ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_com_brextreme_port_NativeEngine_nativeResetAllHumanModels(JNIEnv*, jclass) {
    return br::mods::ResetAllHumanModels() ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jboolean JNICALL Java_com_brextreme_port_NativeEngine_nativeHasHumanMod(
    JNIEnv* env, jclass, jstring jCharCode, jint costumeSlot) {
    return br::mods::HasHumanMod(FromJString(env, jCharCode), int(costumeSlot)) ? JNI_TRUE : JNI_FALSE;
}

}  // extern "C"
#else
void NotifyMenuNav(int) {}
void NotifyRumble(int, int) {}
bool DecodeImageRgba(const uint8_t*, size_t, int, std::vector<uint8_t>&) { return false; }
#endif

}  // namespace br::jni
