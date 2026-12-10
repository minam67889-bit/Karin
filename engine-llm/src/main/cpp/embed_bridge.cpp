// JNI bridge for embeddings (D-077), separate from jni_bridge.cpp because an embedding model is a
// different file from the chat model and both must be able to live at once.
//
// Written against the pinned llama.cpp (5e01c72…): `llama_model_load_from_file`,
// `llama_init_from_model`, `llama_model_get_vocab`, `llama_tokenize`, `llama_encode` +
// `llama_batch_get_one` (both deprecated at this pin in favour of llama_batch_ext / llama_process —
// used knowingly, same trade-off as D-056), `llama_get_embeddings_seq`, `llama_model_n_embd`.
//
// The vector is L2-normalised here so the Kotlin side can compare with a dot product, and the
// application of the model is boring on purpose: one text in, one vector out, under a mutex.

#include <jni.h>
#include <android/log.h>

#include <cmath>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#if KARIN_LLAMA_REAL
#include "llama.h"
#endif

#define LOG_TAG "karin_embed"
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_embed_mutex;

#if KARIN_LLAMA_REAL
struct EmbedSession {
    llama_model* model = nullptr;
    llama_context* ctx = nullptr;
    const llama_vocab* vocab = nullptr;
    int32_t dim = 0;
};

void destroy(EmbedSession* s) {
    if (s == nullptr) return;
    if (s->ctx) llama_free(s->ctx);
    if (s->model) llama_model_free(s->model);
    delete s;
}
#endif

std::string jstr(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* utf = env->GetStringUTFChars(s, nullptr);
    std::string out(utf ? utf : "");
    if (utf) env->ReleaseStringUTFChars(s, utf);
    return out;
}

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_app_karin_engine_llm_NativeEmbed_nativeIsReal(JNIEnv*, jobject) {
#if KARIN_LLAMA_REAL
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jlong JNICALL
Java_app_karin_engine_llm_NativeEmbed_nativeLoad(JNIEnv* env, jobject, jstring path, jint threads) {
#if KARIN_LLAMA_REAL
    const std::string file = jstr(env, path);
    if (file.empty()) return 0;
    std::lock_guard<std::mutex> lock(g_embed_mutex);

    auto mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;              // no GPU backend exists for this phone (ADR-0002)
    mparams.load_mode = LLAMA_LOAD_MODE_MMAP;
    llama_model* model = llama_model_load_from_file(file.c_str(), mparams);
    if (model == nullptr) {
        LOGE("could not load %s", file.c_str());
        return 0;
    }

    auto cparams = llama_context_default_params();
    cparams.embeddings = true;
    cparams.pooling_type = LLAMA_POOLING_TYPE_MEAN;   // sentence vector, not per-token vectors
    cparams.n_threads = threads > 0 ? threads : 4;
    cparams.n_threads_batch = threads > 0 ? threads : 4;
    cparams.n_ctx = 512;                              // a memory chunk or a message, never a document
    cparams.n_ubatch = 512;
    cparams.n_batch = 512;

    llama_context* ctx = llama_init_from_model(model, cparams);
    if (ctx == nullptr) {
        LOGE("could not create an embedding context");
        llama_model_free(model);
        return 0;
    }

    auto* session = new EmbedSession();
    session->model = model;
    session->ctx = ctx;
    session->vocab = llama_model_get_vocab(model);
    session->dim = llama_model_n_embd(model);
    return reinterpret_cast<jlong>(session);
#else
    (void)env; (void)path; (void)threads;
    return 0;
#endif
}

JNIEXPORT jint JNICALL
Java_app_karin_engine_llm_NativeEmbed_nativeDim(JNIEnv*, jobject, jlong handle) {
#if KARIN_LLAMA_REAL
    auto* session = reinterpret_cast<EmbedSession*>(handle);
    return session ? session->dim : 0;
#else
    (void)handle;
    return 0;
#endif
}

JNIEXPORT jfloatArray JNICALL
Java_app_karin_engine_llm_NativeEmbed_nativeEmbed(JNIEnv* env, jobject, jlong handle, jstring text) {
#if KARIN_LLAMA_REAL
    auto* session = reinterpret_cast<EmbedSession*>(handle);
    if (session == nullptr) return nullptr;
    const std::string value = jstr(env, text);
    if (value.empty()) return nullptr;

    std::lock_guard<std::mutex> lock(g_embed_mutex);

    const int32_t max_tokens = 512;
    std::vector<llama_token> tokens(static_cast<size_t>(max_tokens));
    const int32_t n = llama_tokenize(session->vocab, value.data(), static_cast<int32_t>(value.size()),
                                     tokens.data(), max_tokens, /*add_special=*/true, /*parse_special=*/true);
    if (n <= 0) {
        LOGE("tokenize failed (%d)", n);
        return nullptr;
    }
    tokens.resize(static_cast<size_t>(n));

    llama_batch batch = llama_batch_get_one(tokens.data(), n);
    if (llama_encode(session->ctx, batch) != 0) {
        LOGE("llama_encode failed");
        return nullptr;
    }

    const float* vector = llama_get_embeddings_seq(session->ctx, 0);
    if (vector == nullptr) return nullptr;

    jfloatArray out = env->NewFloatArray(session->dim);
    if (out == nullptr) return nullptr;
    std::vector<float> normalised(static_cast<size_t>(session->dim));
    double sum = 0.0;
    for (int32_t i = 0; i < session->dim; ++i) {
        normalised[static_cast<size_t>(i)] = vector[i];
        sum += static_cast<double>(vector[i]) * static_cast<double>(vector[i]);
    }
    const double norm = std::sqrt(sum);
    if (norm > 0.0) {
        for (int32_t i = 0; i < session->dim; ++i) normalised[static_cast<size_t>(i)] /= static_cast<float>(norm);
    }
    env->SetFloatArrayRegion(out, 0, session->dim, normalised.data());
    return out;
#else
    (void)env; (void)handle; (void)text;
    return nullptr;
#endif
}

JNIEXPORT void JNICALL
Java_app_karin_engine_llm_NativeEmbed_nativeFree(JNIEnv*, jobject, jlong handle) {
#if KARIN_LLAMA_REAL
    std::lock_guard<std::mutex> lock(g_embed_mutex);
    destroy(reinterpret_cast<EmbedSession*>(handle));
#else
    (void)handle;
#endif
}

}  // extern "C"
