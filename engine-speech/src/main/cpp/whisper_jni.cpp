// JNI bridge to whisper.cpp (docs/AUDIO_PIPELINE.md, D-063).
//
// The model is opened once and kept for the session: whisper's context costs hundreds of megabytes to
// load, so per-segment loading would make transcription pointless on a phone.
//
// Voice is multilingual on purpose. Two monolingual models cannot transcribe a sentence that changes
// language in the middle, and the owner's conversations do exactly that; `language` is a hint from the
// caller (Bilingual.languageHint) and empty means "detect per recording".
#include <jni.h>
#include <cstring>
#include <cmath>
#include <cstdio>
#include <string>
#include <vector>

#if KARIN_WHISPER_REAL
#include "whisper.h"
#endif

namespace {

std::string to_std(JNIEnv* env, jstring value) {
    if (!value) return {};
    const char* raw = env->GetStringUTFChars(value, nullptr);
    std::string out(raw ? raw : "");
    if (raw) env->ReleaseStringUTFChars(value, raw);
    return out;
}

}  // namespace

extern "C" {

JNIEXPORT jboolean JNICALL
Java_app_karin_engine_speech_WhisperNative_nativeIsReal(JNIEnv*, jobject) {
#if KARIN_WHISPER_REAL
    return JNI_TRUE;
#else
    return JNI_FALSE;
#endif
}

JNIEXPORT jlong JNICALL
Java_app_karin_engine_speech_WhisperNative_nativeLoad(JNIEnv* env, jobject, jstring path) {
#if KARIN_WHISPER_REAL
    const std::string model = to_std(env, path);
    if (model.empty()) return 0;
    auto params = whisper_context_default_params();
    params.use_gpu = false;           // no GPU backend for Kirin (ADR-0002)
    struct whisper_context* ctx = whisper_init_from_file_with_params(model.c_str(), params);
    return reinterpret_cast<jlong>(ctx);
#else
    (void)env; (void)path;
    return 0;
#endif
}

JNIEXPORT void JNICALL
Java_app_karin_engine_speech_WhisperNative_nativeFree(JNIEnv*, jobject, jlong handle) {
#if KARIN_WHISPER_REAL
    if (handle != 0) whisper_free(reinterpret_cast<struct whisper_context*>(handle));
#else
    (void)handle;
#endif
}

/// Returns UTF-8 JSON: {"lang":"fa","segments":[{"t0":0,"t1":120,"text":"…"}]}, t in centiseconds.
JNIEXPORT jbyteArray JNICALL
Java_app_karin_engine_speech_WhisperNative_nativeTranscribe(
        JNIEnv* env, jobject, jlong handle, jfloatArray samples, jint threads,
        jstring languageHint, jstring initialPrompt) {
#if KARIN_WHISPER_REAL
    if (handle == 0 || !samples) return nullptr;
    auto* ctx = reinterpret_cast<struct whisper_context*>(handle);

    const jsize count = env->GetArrayLength(samples);
    std::vector<float> pcm(static_cast<size_t>(count));
    env->GetFloatArrayRegion(samples, 0, count, pcm.data());

    auto params = whisper_full_default_params(WHISPER_SAMPLING_GREEDY);
    params.n_threads = threads > 0 ? threads : 4;
    params.translate = false;
    params.print_progress = false;
    params.print_realtime = false;
    params.print_timestamps = false;
    params.print_special = false;
    params.no_context = true;              // every call is one window; nothing carries over
    // The owner said "how are you" once and got it six times (D-093).
    //
    // In this pinned version (v1.9.6) there is no `condition_on_previous_text`; the rolling self-context is
    // in whisper.cpp itself: while `n_max_text_ctx > 0`, each decode appends the tokens it just produced to
    // `prompt_past1` (src/whisper.cpp, the `prompt_past1.insert(...)` after every segment) and feeds them
    // back in as the prompt for the next one. Setting n_max_text_ctx to 16384 "to leave room for the initial
    // prompt" therefore turned *on* the exact loop the owner heard: the model conditioned on its own output.
    //
    // Zero disables it. The cost is that `initial_prompt` no longer biases the decode — which is what D-091
    // concluded anyway (the bilingual prompt caused repetition), so the prompt is empty by default and this
    // is a trade that loses nothing.
    params.n_max_text_ctx = 0;
    params.single_segment = false;
    // Accuracy knobs that matter on real recordings (D-082). The defaults are tuned for clean
    // 30-second audiobook input; a phone's kitchen is neither clean nor 30 seconds.
    params.suppress_blank = true;          // never emit an empty "…" token run as an answer
    // The encoder costs what its context costs, and whisper otherwise always pads a clip to the
    // model's whole 30 s window (1500 frames). The app feeds 3-25 s windows, so the default paid up to
    // ten times for silence. Measured (D-091): one 6.5 s Persian clip, ggml-large-v3-turbo-q8_0, two
    // threads — audio_ctx=0 (1500) took 30.4 s; audio_ctx=500 took 9.9 s with the same text and one
    // word better. One encoder frame is 20 ms at 16 kHz; 1.2x headroom, 128 as the floor, 1500 as the
    // ceiling (whisper_full refuses an audio_ctx larger than n_audio_ctx).
    {
        const int frames = (count + 319) / 320;
        int ctx = static_cast<int>(frames * 1.2f) + 2;
        ctx += ctx & 1;                    // even
        params.audio_ctx = ctx < 128 ? 128 : (ctx > 1500 ? 1500 : ctx);
    }
    params.temperature_inc = 0.2f;         // fallback decoding when the first pass is low-confidence
    params.no_speech_thold = 0.6f;         // rather "no speech" than a hallucinated sentence
    params.max_initial_ts = 1.0f;          // do not invent a long leading silence

    const std::string hint = to_std(env, languageHint);
    const std::string prompt = to_std(env, initialPrompt);
    params.language = hint.empty() ? "auto" : hint.c_str();
    if (!prompt.empty()) params.initial_prompt = prompt.c_str();

    if (whisper_full(ctx, params, pcm.data(), count) != 0) return nullptr;

    // One record per line, tab-separated, no parser needed on the Kotlin side (D-098).
    //
    // This used to be JSON. On the phone it failed to parse — twice in a row, on both windows — with
    // "Expected end of the object or comma at offset 70" pointing at a byte that was part of perfectly valid
    // JSON. Rather than guess which layer mangled it (escapes, R8, the JNI string path), the transport is now
    // line-and-tab: the first line is `lang\t<code>`, every following line is
    // `t0\tt1\tlogprob\tnspeech\ttext`. Tabs and newlines inside the text are replaced by spaces, which costs
    // nothing: a transcript is one line, and the UI already flattens it.
    const char* lang = whisper_lang_str(whisper_full_lang_id(ctx));
    const int n = whisper_full_n_segments(ctx);
    std::string out;
    out += "lang\t";
    out += (lang ? lang : "?");
    out += "\n";
    for (int i = 0; i < n; ++i) {
        out += std::to_string(whisper_full_get_segment_t0(ctx, i));
        out += "\t";
        out += std::to_string(whisper_full_get_segment_t1(ctx, i));
        out += "\t";
        // Confidence, so "which of three decodes is better" can be answered by a number rather than by the
        // length of the string (D-094). `logprob` is whisper's own average token log-probability for the
        // segment — it collapses towards 0 when the model is guessing and towards -1 or worse when it is
        // lost — and `nspeech` is the no-speech probability, which is how a hallucination over silence
        // announces itself. Both are computed here because the values only exist inside whisper.
        float avg_logprob = 0.0f;
        const int n_tokens = whisper_full_n_tokens(ctx, i);
        int counted = 0;
        for (int t = 0; t < n_tokens; ++t) {
            const float p = whisper_full_get_token_p(ctx, i, t);
            if (p > 0.0f) {
                avg_logprob += std::log(p);
                counted++;
            }
        }
        avg_logprob = counted > 0 ? avg_logprob / counted : -10.0f;
        char numbers[64];
        // Fixed six decimals, and a locale-proof conversion: a stray comma here would corrupt a record the
        // same way the JSON path was corrupted.
        std::snprintf(numbers, sizeof(numbers), "%.6f\t%.6f\t",
                      static_cast<double>(avg_logprob),
                      static_cast<double>(whisper_full_get_segment_no_speech_prob(ctx, i)));
        out += numbers;
        for (const char* ch = whisper_full_get_segment_text(ctx, i); ch && *ch; ++ch) {
            out += (*ch == '\t' || *ch == '\n' || *ch == '\r') ? ' ' : *ch;
        }
        out += "\n";
    }

    jbyteArray bytes = env->NewByteArray(static_cast<jsize>(out.size()));
    env->SetByteArrayRegion(bytes, 0, static_cast<jsize>(out.size()),
                            reinterpret_cast<const jbyte*>(out.data()));
    return bytes;
#else
    (void)env; (void)handle; (void)samples; (void)threads; (void)languageHint; (void)initialPrompt;
    return nullptr;
#endif
}

}  // extern "C"
