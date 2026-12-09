package app.karin.engine.llm

/**
 * Thin JNI surface. Everything above this class is Kotlin; everything below is the pinned
 * llama.cpp commit. Kept deliberately small (4 calls + callbacks) so an engine swap to LiteRT-LM
 * (ADR-0002) is a single file.
 */
public class NativeBridge private constructor(public val available: Boolean) {

    public interface TokenSink {
        public fun onToken(text: String)
        public fun onFinished(reason: Int, promptTokens: Int, completionTokens: Int)
    }

    public fun loadModel(path: String, contextSize: Int, threads: Int): Int =
        if (available) nativeLoadModel(path, contextSize, threads) else -1

    public fun startGeneration(prompt: String, maxTokens: Int, grammar: String?, sink: TokenSink): Long =
        if (available) nativeStartGeneration(prompt, maxTokens, grammar, sink) else -1L

    public fun cancelGeneration(handle: Long) { if (available) nativeCancelGeneration(handle) }
    public fun unload() { if (available) nativeUnload() }
    public fun countTokens(text: String): Int = if (available) nativeCountTokens(text) else 0
    public fun lastError(): Int = if (available) nativeLastError() else -1

    private external fun nativeLoadModel(path: String, contextSize: Int, threads: Int): Int
    private external fun nativeStartGeneration(prompt: String, maxTokens: Int, grammar: String?, sink: TokenSink): Long
    private external fun nativeCancelGeneration(handle: Long)
    private external fun nativeUnload()
    private external fun nativeCountTokens(text: String): Int
    private external fun nativeLastError(): Int

    public companion object {
        public fun load(): NativeBridge {
            val ok = runCatching { System.loadLibrary("karin_llm") }.isSuccess
            return NativeBridge(available = ok)
        }

        /** For tests: a bridge that reports unavailable without touching the linker. */
        public fun unavailable(): NativeBridge = NativeBridge(available = false)
    }
}
