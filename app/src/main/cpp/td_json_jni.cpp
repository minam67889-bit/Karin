// JNI bridge to the TDLib JSON client (td/telegram/td_json_client.h).
//
// The messages cross the boundary as UTF-8 byte arrays rather than strings: TDLib emits UTF-8 and
// JNI's NewStringUTF expects *modified* UTF-8, so an emoji or a Persian character outside the BMP
// would be corrupted or crash. Kotlin decodes the array explicitly.
#include <jni.h>
#include <string>
#include <vector>

#if KARIN_TDLIB_REAL
#include "td/telegram/td_json_client.h"
#endif

namespace {

std::string to_std(JNIEnv* env, jbyteArray bytes) {
    if (!bytes) return {};
    const jsize size = env->GetArrayLength(bytes);
    std::string out(static_cast<size_t>(size), '\0');
    env->GetByteArrayRegion(bytes, 0, size, reinterpret_cast<jbyte*>(out.data()));
    return out;
}

jbyteArray to_jbytes(JNIEnv* env, const char* text, size_t len) {
    jbyteArray out = env->NewByteArray(static_cast<jsize>(len));
    env->SetByteArrayRegion(out, 0, static_cast<jsize>(len), reinterpret_cast<const jbyte*>(text));
    return out;
}

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_app_karin_app_telegram_TdJson_nativeIsReal(JNIEnv*, jobject) {
#if KARIN_TDLIB_REAL
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jlong JNICALL
Java_app_karin_app_telegram_TdJson_nativeCreate(JNIEnv*, jobject) {
#if KARIN_TDLIB_REAL
    return reinterpret_cast<jlong>(td_json_client_create());
#else
    return 0;
#endif
}

JNIEXPORT void JNICALL
Java_app_karin_app_telegram_TdJson_nativeSend(JNIEnv* env, jobject, jlong handle, jbyteArray request) {
#if KARIN_TDLIB_REAL
    if (handle == 0) return;
    const std::string json = to_std(env, request);
    td_json_client_send(reinterpret_cast<void*>(handle), json.c_str());
#else
    (void)env; (void)handle; (void)request;
#endif
}

/// Blocks for at most `timeoutSeconds`; returns null when TDLib has nothing to say.
JNIEXPORT jbyteArray JNICALL
Java_app_karin_app_telegram_TdJson_nativeReceive(JNIEnv* env, jobject, jlong handle, jdouble timeoutSeconds) {
#if KARIN_TDLIB_REAL
    if (handle == 0) return nullptr;
    const char* json = td_json_client_receive(reinterpret_cast<void*>(handle), timeoutSeconds);
    if (!json) return nullptr;
    return to_jbytes(env, json, std::char_traits<char>::length(json));
#else
    (void)env; (void)handle; (void)timeoutSeconds;
    return nullptr;
#endif
}

JNIEXPORT void JNICALL
Java_app_karin_app_telegram_TdJson_nativeDestroy(JNIEnv*, jobject, jlong handle) {
#if KARIN_TDLIB_REAL
    if (handle != 0) td_json_client_destroy(reinterpret_cast<void*>(handle));
#else
    (void)handle;
#endif
}

}  // extern "C"
