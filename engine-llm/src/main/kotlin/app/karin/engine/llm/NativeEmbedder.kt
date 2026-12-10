package app.karin.engine.llm

import app.karin.domain.port.Embedder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Embeddings from llama.cpp itself (D-077).
 *
 * Why not a separate ONNX runtime: the APK already ships llama.cpp for chat, and llama.cpp loads
 * GGUF embedding models (bge, e5, gte, snowflake-arctic) perfectly well. One native stack instead of
 * two means one thing to build, cache and get wrong.
 *
 * The same `.so` is used, so loading happens once per process; vectors are L2-normalised natively, so
 * [app.karin.vector] can compare them with a plain dot product.
 */
class NativeEmbedder private constructor(
    private val handle: Long,
    override val dim: Int,
    override val modelId: String,
    private val threads: Int,
) : Embedder, AutoCloseable {

    override suspend fun embed(texts: List<String>): List<FloatArray> = withContext(Dispatchers.Default) {
        texts.map { text ->
            if (text.isBlank()) FloatArray(dim)
            else NativeEmbed.embed(handle, text) ?: FloatArray(dim)
        }
    }

    override fun close() = NativeEmbed.free(handle)

    companion object {
        /** Null when the model cannot be loaded — callers must fall back to term search, not crash. */
        fun open(file: File, threads: Int = 4): NativeEmbedder? {
            if (!NativeEmbed.available || !file.exists()) return null
            val handle = NativeEmbed.load(file.absolutePath, threads) ?: return null
            val dim = NativeEmbed.dim(handle)
            if (dim <= 0) {
                NativeEmbed.free(handle)
                return null
            }
            return NativeEmbedder(handle, dim, file.nameWithoutExtension, threads)
        }

        fun supported(): Boolean = NativeEmbed.available
    }
}

internal object NativeEmbed {

    private val loaded: Boolean by lazy {
        runCatching { System.loadLibrary("karin_llm") }.isSuccess
    }

    val available: Boolean by lazy { loaded && runCatching { nativeIsReal() }.getOrDefault(false) }

    private external fun nativeIsReal(): Boolean
    private external fun nativeLoad(path: String, threads: Int): Long
    private external fun nativeDim(handle: Long): Int
    private external fun nativeEmbed(handle: Long, text: String): FloatArray?
    private external fun nativeFree(handle: Long)

    fun load(path: String, threads: Int): Long? =
        if (available) nativeLoad(path, threads).takeIf { it != 0L } else null

    fun dim(handle: Long): Int = if (available) nativeDim(handle) else 0

    fun embed(handle: Long, text: String): FloatArray? = if (available) nativeEmbed(handle, text) else null

    fun free(handle: Long) { if (available) nativeFree(handle) }
}
