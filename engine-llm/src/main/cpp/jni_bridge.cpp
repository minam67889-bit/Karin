// JNI bridge: llama.cpp -> Kotlin.
//
// Written against the *pinned* commit (llama.cpp 5e01c72…, headers fetched and read on
// 2026-12-09): `llama_model_load_from_file`, `llama_init_from_model`, `llama_model_get_vocab`,
// `llama_tokenize`, `llama_token_to_piece(…, lstrip, special)`, `llama_vocab_is_eog`,
// `llama_sampler_chain_*`, `llama_sampler_sample`, `llama_batch_init` / `llama_decode`
// (both deprecated at this pin in favour of llama_batch_ext + llama_process — using them knowingly,
// see DECISIONS D-056).
//
// Design constraints that come from the app, not from llama.cpp:
//   * one model, one context, one generation at a time (ADR-0002) — enforced by a mutex;
//   * tokens are streamed to Kotlin as they are decoded, never buffered until the end;
//   * cancellation is cooperative: the Kotlin side bumps a generation id, the loop notices;
//   * partial UTF-8 sequences are held back until complete, otherwise Persian text is corrupted
//     at 1–3 byte boundaries (this is the single most common bug in Android llama.cpp ports).

#include <jni.h>
#include <android/log.h>

#include <atomic>
#include <cstring>
#include <mutex>
#include <string>
#include <vector>

#if KARIN_LLAMA_REAL
#include "llama.h"
#endif

#define LOG_TAG "karin_llm"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

namespace {

std::mutex g_mutex;
std::atomic<bool> g_cancel{false};
std::atomic<long> g_active_gen{0};
int g_last_error = 0;

#if KARIN_LLAMA_REAL
llama_model* g_model = nullptr;
llama_context* g_ctx = nullptr;
const llama_vocab* g_vocab = nullptr;
int g_n_ctx = 0;
std::once_flag g_backend_once;

void set_error(int code) { g_last_error = code; }

void free_session_locked() {
    if (g_ctx) { llama_free(g_ctx); g_ctx = nullptr; }
    if (g_model) { llama_model_free(g_model); g_model = nullptr; }
    g_vocab = nullptr;
    g_n_ctx = 0;
}
#endif

std::string jstr(JNIEnv* env, jstring s) {
    if (!s) return {};
    const char* utf = env->GetStringUTFChars(s, nullptr);
    std::string out(utf ? utf : "");
    if (utf) env->ReleaseStringUTFChars(s, utf);
    return out;
}

/** How many bytes at the front of [s] form complete UTF-8 code points? */
size_t complete_utf8_prefix(const std::string& s) {
    size_t i = 0;
    while (i < s.size()) {
        const unsigned char c = static_cast<unsigned char>(s[i]);
        size_t len = 1;
        if ((c & 0x80) == 0x00) len = 1;
        else if ((c & 0xE0) == 0xC0) len = 2;
        else if ((c & 0xF0) == 0xE0) len = 3;
        else if ((c & 0xF8) == 0xF0) len = 4;
        else return i;                       // invalid lead byte: stop here rather than emit garbage
        if (i + len > s.size()) break;       // incomplete tail: hold it back
        i += len;
    }
    return i;
}

}  // namespace

extern "C" {

JNIEXPORT jint JNICALL
Java_app_karin_engine_llm_NativeBridge_nativeLoadModel(JNIEnv* env, jobject, jstring path, jint ctxSize, jint threads) {
#if KARIN_LLAMA_REAL
    std::lock_guard<std::mutex> lock(g_mutex);
    free_session_locked();
    std::call_once(g_backend_once, [] { llama_backend_init(); LOGI("llama backend initialised"); });

    const std::string model_path = jstr(env, path);
    auto mparams = llama_model_default_params();
    mparams.n_gpu_layers = 0;      // CPU only: no GPU backend exists for Kirin (ADR-0002)
    // The model file is never copied into RAM. At this pin `use_mmap` became `load_mode`.
    mparams.load_mode = LLAMA_LOAD_MODE_MMAP;

    g_model = llama_model_load_from_file(model_path.c_str(), mparams);
    if (!g_model) { set_error(1); LOGE("model load failed: %s", model_path.c_str()); return 1; }

    auto cparams = llama_context_default_params();
    const int train_ctx = llama_model_n_ctx_train(g_model);
    int want = ctxSize > 0 ? ctxSize : train_ctx;
    if (want <= 0) want = 4096;
    if (train_ctx > 0 && want > train_ctx) want = train_ctx;
    cparams.n_ctx = static_cast<uint32_t>(want);
    cparams.n_batch = 512;
    cparams.n_threads = threads > 0 ? threads : 4;
    cparams.n_threads_batch = cparams.n_threads;

    g_ctx = llama_init_from_model(g_model, cparams);
    if (!g_ctx) { set_error(2); free_session_locked(); return 2; }

    g_vocab = llama_model_get_vocab(g_model);
    g_n_ctx = want;
    set_error(0);
    LOGI("model loaded (%d ctx, %d threads): %s", want, cparams.n_threads, model_path.c_str());
    return 0;
#else
    (void)env; (void)path; (void)ctxSize; (void)threads;
    set_error(-1);
    return -1;
#endif
}

JNIEXPORT jlong JNICALL
Java_app_karin_engine_llm_NativeBridge_nativeStartGeneration(
        JNIEnv* env, jobject, jstring prompt, jint maxTokens, jstring grammar, jobject sink) {
#if KARIN_LLAMA_REAL
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_ctx || !g_vocab) { set_error(10); return -1; }
    if (!sink) { set_error(11); return -1; }

    jclass sink_cls = env->GetObjectClass(sink);
    jmethodID on_token = env->GetMethodID(sink_cls, "onToken", "(Ljava/lang/String;)V");
    jmethodID on_finished = env->GetMethodID(sink_cls, "onFinished", "(III)V");
    if (!on_token || !on_finished) { set_error(12); return -1; }

    const long generation = ++g_active_gen;
    g_cancel.store(false);

    // Stateless turns: the full prompt arrives every time, so the KV cache is reset first.
    llama_memory_clear(llama_get_memory(g_ctx), true);

    const std::string text = jstr(env, prompt);
    std::vector<llama_token> tokens(text.size() + 8);
    int n = llama_tokenize(g_vocab, text.c_str(), static_cast<int32_t>(text.size()),
                           tokens.data(), static_cast<int32_t>(tokens.size()),
                           /*add_special=*/true, /*parse_special=*/true);
    if (n < 0) {
        tokens.resize(static_cast<size_t>(-n));
        n = llama_tokenize(g_vocab, text.c_str(), static_cast<int32_t>(text.size()),
                           tokens.data(), static_cast<int32_t>(tokens.size()), true, true);
    }
    if (n <= 0) { set_error(13); env->CallVoidMethod(sink, on_finished, 3, 0, 0); return generation; }
    tokens.resize(static_cast<size_t>(n));

    const int prompt_tokens = n;
    int budget = maxTokens;
    if (g_n_ctx > 0 && prompt_tokens + budget > g_n_ctx) budget = g_n_ctx - prompt_tokens - 1;
    if (budget <= 0) { set_error(14); env->CallVoidMethod(sink, on_finished, 1, prompt_tokens, 0); return generation; }

    llama_batch batch = llama_batch_init(prompt_tokens, 0, 1);
    for (int i = 0; i < prompt_tokens; i++) {
        batch.token[i] = tokens[static_cast<size_t>(i)];
        batch.pos[i] = i;
        batch.n_seq_id[i] = 1;
        batch.seq_id[i][0] = 0;
        batch.logits[i] = (i == prompt_tokens - 1);
    }
    batch.n_tokens = prompt_tokens;

    if (llama_decode(g_ctx, batch) < 0) {
        llama_batch_free(batch);
        set_error(15);
        env->CallVoidMethod(sink, on_finished, 3, prompt_tokens, 0);
        return generation;
    }
    batch.n_tokens = 1;
    batch.logits[0] = true;

    auto sparams = llama_sampler_chain_default_params();
    llama_sampler* chain = llama_sampler_chain_init(sparams);
    const std::string grammar_str = jstr(env, grammar);
    if (!grammar_str.empty()) {
        llama_sampler* g = llama_sampler_init_grammar(g_vocab, grammar_str.c_str(), "root");
        if (g) llama_sampler_chain_add(chain, g);
        else LOGE("grammar rejected; continuing unconstrained");
    }
    llama_sampler_chain_add(chain, llama_sampler_init_top_k(40));
    llama_sampler_chain_add(chain, llama_sampler_init_top_p(0.95f, 1));
    llama_sampler_chain_add(chain, llama_sampler_init_temp(0.7f));
    llama_sampler_chain_add(chain, llama_sampler_init_dist(LLAMA_DEFAULT_SEED));

    int produced = 0;
    int reason = 0;                           // 0 stop, 1 length, 2 cancelled, 3 error
    std::string pending;

    while (produced < budget) {
        if (g_cancel.load() || generation != g_active_gen.load()) { reason = 2; break; }

        const llama_token id = llama_sampler_sample(chain, g_ctx, -1);
        llama_sampler_accept(chain, id);

        if (llama_vocab_is_eog(g_vocab, id)) { reason = 0; break; }

        char buf[256];
        const int piece_len = llama_token_to_piece(g_vocab, id, buf, sizeof(buf), 0, false);
        if (piece_len > 0) pending.append(buf, static_cast<size_t>(piece_len));

        const size_t complete = complete_utf8_prefix(pending);
        if (complete > 0) {
            jstring chunk = env->NewStringUTF(pending.substr(0, complete).c_str());
            env->CallVoidMethod(sink, on_token, chunk);
            env->DeleteLocalRef(chunk);
            pending.erase(0, complete);
            if (env->ExceptionCheck()) { env->ExceptionClear(); reason = 3; break; }
        }

        produced++;

        batch.token[0] = id;
        batch.pos[0] = prompt_tokens + produced;
        if (llama_decode(g_ctx, batch) < 0) { reason = 3; set_error(16); break; }
    }

    if (reason == 0 && produced >= budget) reason = 1;
    while (complete_utf8_prefix(pending) > 0) {          // flush a trailing complete chunk
        jstring chunk = env->NewStringUTF(pending.c_str());
        env->CallVoidMethod(sink, on_token, chunk);
        env->DeleteLocalRef(chunk);
        break;
    }

    llama_sampler_free(chain);
    llama_batch_free(batch);
    env->CallVoidMethod(sink, on_finished, reason, prompt_tokens, produced);
    return generation;
#else
    (void)env; (void)prompt; (void)maxTokens; (void)grammar; (void)sink;
    set_error(-1);
    return -1L;
#endif
}

JNIEXPORT void JNICALL
Java_app_karin_engine_llm_NativeBridge_nativeCancelGeneration(JNIEnv*, jobject, jlong handle) {
    if (static_cast<long>(handle) == g_active_gen.load()) g_cancel.store(true);
}

JNIEXPORT void JNICALL
Java_app_karin_engine_llm_NativeBridge_nativeUnload(JNIEnv*, jobject) {
#if KARIN_LLAMA_REAL
    std::lock_guard<std::mutex> lock(g_mutex);
    g_cancel.store(true);
    ++g_active_gen;
    free_session_locked();
#endif
}

JNIEXPORT jint JNICALL
Java_app_karin_engine_llm_NativeBridge_nativeCountTokens(JNIEnv* env, jobject, jstring text) {
#if KARIN_LLAMA_REAL
    std::lock_guard<std::mutex> lock(g_mutex);
    if (!g_vocab) return 0;
    const std::string s = jstr(env, text);
    std::vector<llama_token> tokens(s.size() + 8);
    const int n = llama_tokenize(g_vocab, s.c_str(), static_cast<int32_t>(s.size()),
                                 tokens.data(), static_cast<int32_t>(tokens.size()), false, true);
    return n < 0 ? static_cast<jint>(tokens.size()) : n;
#else
    (void)env; (void)text;
    return 0;
#endif
}

JNIEXPORT jint JNICALL
Java_app_karin_engine_llm_NativeBridge_nativeLastError(JNIEnv*, jobject) {
    return g_last_error;
}

}  // extern "C"
