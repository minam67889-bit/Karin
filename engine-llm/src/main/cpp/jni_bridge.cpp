// JNI bridge: llama.cpp -> Kotlin.
//
// STATUS: written against the documented llama.h surface; NOT COMPILED OR RUN in the current
// environment (no NDK, see TEST_RESULTS.md TR-00). It must be reconciled with the pinned commit
// before it is trusted — that reconciliation is the first task of spike S-01.

#include <jni.h>
#include <android/log.h>
#include <atomic>
#include <memory>
#include <mutex>
#include <string>
#include <unordered_map>

#if KARIN_LLAMA_REAL
#include "llama.h"
#endif

#define LOG_TAG "karin_llm"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_mutex;
std::atomic<bool> g_cancel{false};
int g_last_error = 0;

#if KARIN_LLAMA_REAL
llama_model*   g_model = nullptr;
llama_context* g_ctx   = nullptr;
const llama_vocab* g_vocab = nullptr;

void set_error(int code) { g_last_error = code; }
#endif

std::string jstr(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* utf = env->GetStringUTFChars(s, nullptr);
    std::string out(utf ? utf : "");
    env->ReleaseStringUTFChars(s, utf);
    return out;
}

}  // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_app_karin_engine_llm_NativeBridge_nativeLoadModel(JNIEnv* env, jobject, jstring path, jint ctx, jint threads) {
#if KARIN_LLAMA_REAL
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }

    llama_backend_init();
    auto mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;                       // CPU only (ADR-0002)
    g_model = llama_model_load_from_file(jstr(env, path).c_str(), mparams);
    if (!g_model) { set_error(1); return 1; }

    g_vocab = llama_model_get_vocab(g_model);
    auto cparams = llama_context_default_params();
    cparams.n_ctx = static_cast<uint32_t>(ctx);
    cparams.n_threads = threads;
    cparams.n_batch = 512;
    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) { set_error(2); return 2; }
    set_error(0);
    return 0;
#else
    (void)env; (void)path; (void)ctx; (void)threads;
    return -1;  // stub build: no llama.cpp
#endif
}

JNIEXPORT jlong JNICALL
Java_app_karin_engine_llm_NativeBridge_nativeStartGeneration(JNIEnv*, jobject, jstring, jint, jstring, jobject) {
    // TODO(S-01): token loop with grammar sampler, abort callback tied to g_cancel, and
    // per-token callback into the Kotlin TokenSink. Left unimplemented on purpose: an
    // untested native token loop is worse than an honest "not built".
    g_cancel = false;
    return 0;
}

JNIEXPORT void JNICALL
Java_app_karin_engine_llm_NativeBridge_nativeCancelGeneration(JNIEnv*, jobject, jlong) {
    g_cancel = true;
}

JNIEXPORT void JNICALL
Java_app_karin_engine_llm_NativeBridge_nativeUnload(JNIEnv*, jobject) {
#if KARIN_LLAMA_REAL
    std::lock_guard<std::mutex> lock(g_mutex);
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_vocab = nullptr;
    llama_backend_free();
#endif
}

JNIEXPORT jint JNICALL
Java_app_karin_engine_llm_NativeBridge_nativeCountTokens(JNIEnv*, jobject, jstring) {
    return 0;  // TODO(S-01): llama_tokenize on g_vocab
}

JNIEXPORT jint JNICALL
Java_app_karin_engine_llm_NativeBridge_nativeLastError(JNIEnv*, jobject) {
    return g_last_error;
}

}  // extern "C"
