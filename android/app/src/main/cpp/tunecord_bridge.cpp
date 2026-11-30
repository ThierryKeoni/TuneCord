// Bridge between the Kotlin app and Discord's Social SDK (C++ only on Android).
//
// Uses "Rich Presence without authentication": the Discord Android app must be
// installed and signed in, we only set our Application ID and the activity.
// All functions are called from one Kotlin thread (PresenceManager's worker).
#include <jni.h>
#include <android/log.h>
#include <memory>
#include <string>
#include <vector>

#define LOG_TAG "TuneCordBridge"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)

static JavaVM *gVm = nullptr;
static jclass gBridgeClass = nullptr;
static jmethodID gOnResult = nullptr;

static void reportResult(bool ok, const std::string &msg) {
    if (!gVm || !gBridgeClass || !gOnResult) return;
    JNIEnv *env = nullptr;
    if (gVm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK || !env) return;
    jstring jmsg = env->NewStringUTF(msg.c_str());
    env->CallStaticVoidMethod(gBridgeClass, gOnResult, static_cast<jboolean>(ok), jmsg);
    env->DeleteLocalRef(jmsg);
}

static std::string toStd(JNIEnv *env, jstring s) {
    if (!s) return {};
    const char *c = env->GetStringUTFChars(s, nullptr);
    std::string out = c ? c : "";
    if (c) env->ReleaseStringUTFChars(s, c);
    return out;
}

extern "C" JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *) {
    gVm = vm;
    JNIEnv *env = nullptr;
    if (vm->GetEnv(reinterpret_cast<void **>(&env), JNI_VERSION_1_6) != JNI_OK) return JNI_ERR;
    jclass local = env->FindClass("app/tunecord/android/DiscordBridge");
    if (!local) return JNI_ERR;
    gBridgeClass = static_cast<jclass>(env->NewGlobalRef(local));
    env->DeleteLocalRef(local);
    gOnResult = env->GetStaticMethodID(gBridgeClass, "onNativeResult", "(ZLjava/lang/String;)V");
    return JNI_VERSION_1_6;
}

#ifdef TUNECORD_HAS_SDK

#define DISCORDPP_IMPLEMENTATION
#include "discordpp.h"

static std::shared_ptr<discordpp::Client> gClient;

// The SDK's setters take std::optional<std::string> (checked against discordpp.h of SDK 1.11).
static std::optional<std::string> opt(const std::string &s) {
    if (s.empty()) return std::nullopt;
    return s;
}

extern "C" JNIEXPORT jboolean JNICALL
Java_app_tunecord_android_DiscordBridge_nativeHasSdk(JNIEnv *, jobject) { return JNI_TRUE; }

extern "C" JNIEXPORT void JNICALL
Java_app_tunecord_android_DiscordBridge_nativeSetApplicationId(JNIEnv *, jobject, jlong appId) {
    if (!gClient) gClient = std::make_shared<discordpp::Client>();
    gClient->SetApplicationId(static_cast<uint64_t>(appId));
    LOGI("Application ID set");
}

// fields: details, state, detailsUrl, stateUrl, largeImage, largeText, largeUrl,
//         smallImage, smallText, b1Label, b1Url, b2Label, b2Url, name
extern "C" JNIEXPORT void JNICALL
Java_app_tunecord_android_DiscordBridge_nativeUpdate(JNIEnv *env, jobject, jint type, jint statusDisplay,
                                                     jobjectArray jfields, jlong start, jlong end) {
    if (!gClient) { reportResult(false, "Not initialised"); return; }
    std::vector<std::string> f;
    jsize n = env->GetArrayLength(jfields);
    for (jsize i = 0; i < n; i++) {
        auto js = static_cast<jstring>(env->GetObjectArrayElement(jfields, i));
        f.push_back(toStd(env, js));
        if (js) env->DeleteLocalRef(js);
    }
    f.resize(14);

    discordpp::Activity activity;
    activity.SetType(static_cast<discordpp::ActivityTypes>(type));
    if (statusDisplay >= 0) activity.SetStatusDisplayType(static_cast<discordpp::StatusDisplayTypes>(statusDisplay));
    // Note: name and application ID can't be set here — Discord shows your application's name.
    activity.SetDetails(opt(f[0]));
    activity.SetState(opt(f[1]));
    activity.SetDetailsUrl(opt(f[2]));
    activity.SetStateUrl(opt(f[3]));

    discordpp::ActivityAssets assets;
    assets.SetLargeImage(opt(f[4]));
    assets.SetLargeText(opt(f[5]));
    assets.SetLargeUrl(opt(f[6]));
    assets.SetSmallImage(opt(f[7]));
    assets.SetSmallText(opt(f[8]));
    activity.SetAssets(assets);

    if (start > 0) {
        discordpp::ActivityTimestamps ts;
        ts.SetStart(static_cast<uint64_t>(start));  // milliseconds since epoch
        if (end > 0) ts.SetEnd(static_cast<uint64_t>(end));
        activity.SetTimestamps(ts);
    }

    for (int b = 0; b < 2; b++) {
        const std::string &label = f[9 + b * 2];
        const std::string &url = f[10 + b * 2];
        if (label.empty() || url.empty()) continue;
        discordpp::ActivityButton button;
        button.SetLabel(label);
        button.SetUrl(url);
        activity.AddButton(button);
    }

    gClient->UpdateRichPresence(activity, [](discordpp::ClientResult result) {
        if (result.Successful()) reportResult(true, "ok");
        else reportResult(false, result.Error());
    });
}

extern "C" JNIEXPORT void JNICALL
Java_app_tunecord_android_DiscordBridge_nativeClear(JNIEnv *, jobject) {
    if (gClient) gClient->ClearRichPresence();
}

extern "C" JNIEXPORT void JNICALL
Java_app_tunecord_android_DiscordBridge_nativeRunCallbacks(JNIEnv *, jobject) {
    discordpp::RunCallbacks();
}

#else  // ---------- stub build (no SDK in app/libs) ----------

extern "C" JNIEXPORT jboolean JNICALL
Java_app_tunecord_android_DiscordBridge_nativeHasSdk(JNIEnv *, jobject) { return JNI_FALSE; }

extern "C" JNIEXPORT void JNICALL
Java_app_tunecord_android_DiscordBridge_nativeSetApplicationId(JNIEnv *, jobject, jlong) {}

extern "C" JNIEXPORT void JNICALL
Java_app_tunecord_android_DiscordBridge_nativeUpdate(JNIEnv *, jobject, jint, jint, jobjectArray, jlong, jlong) {
    reportResult(false, "This build has no Discord SDK");
}

extern "C" JNIEXPORT void JNICALL
Java_app_tunecord_android_DiscordBridge_nativeClear(JNIEnv *, jobject) {}

extern "C" JNIEXPORT void JNICALL
Java_app_tunecord_android_DiscordBridge_nativeRunCallbacks(JNIEnv *, jobject) {}

#endif
