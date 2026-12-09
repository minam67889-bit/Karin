package app.karin.engine.llm

import app.karin.domain.port.ModelDescriptor
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.security.MessageDigest

/**
 * Model manifest handling (ADR-0011). The manifest is signed by the project key; a manifest that
 * fails verification disables *downloads* but never invalidates models already on disk.
 */
public class ModelRegistry(
    private val manifestJson: String,
    private val signatureVerifier: (payload: ByteArray, signature: ByteArray) -> Boolean,
    private val signatureB64: String,
) {

    @Serializable
    private data class Manifest(
        val version: Int,
        val models: List<Entry>,
    )

    @Serializable
    private data class Entry(
        val id: String,
        val role: String,
        @SerialName("display_name") val displayName: String,
        val sha256: String,
        @SerialName("size_bytes") val sizeBytes: Long,
        @SerialName("params_b") val paramsB: Double? = null,
        val quant: String? = null,
        @SerialName("ctx_max") val contextMax: Int,
        @SerialName("license_id") val licenseId: String,
        @SerialName("min_ram_gb") val minRamGb: Int,
    )

    public sealed class LoadResult {
        public data class Ok(val models: List<ModelDescriptor>) : LoadResult()
        public data class Rejected(val reason: String) : LoadResult()
    }

    public fun load(): LoadResult {
        val payload = manifestJson.toByteArray()
        val sig = runCatching { java.util.Base64.getDecoder().decode(signatureB64) }.getOrNull()
            ?: return LoadResult.Rejected("manifest signature is not valid base64")

        if (!signatureVerifier(payload, sig)) return LoadResult.Rejected("manifest signature verification failed")

        val manifest = runCatching { JSON.decodeFromString(Manifest.serializer(), manifestJson) }
            .getOrElse { return LoadResult.Rejected("manifest is not parseable: ${it.message}") }

        val models = manifest.models.mapNotNull { entry ->
            val role = runCatching { ModelDescriptor.Role.valueOf(entry.role.uppercase()) }.getOrNull() ?: return@mapNotNull null
            if (entry.sha256.length != 64) return@mapNotNull null
            ModelDescriptor(
                id = entry.id, role = role, displayName = entry.displayName,
                sha256 = entry.sha256, sizeBytes = entry.sizeBytes, paramsB = entry.paramsB,
                quant = entry.quant, contextMax = entry.contextMax,
                licenseId = entry.licenseId, minRamGb = entry.minRamGb,
            )
        }
        return LoadResult.Ok(models)
    }

    public companion object {
        private val JSON = Json { ignoreUnknownKeys = true }

        /** Streaming hash so a 2.4 GB model can be verified without loading it. */
        public fun sha256(file: java.io.File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { input ->
                val buf = ByteArray(1 shl 20)
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    md.update(buf, 0, read)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/**
 * Hardware-fit policy (AI_RUNTIME §5.3): refuse to offer a model the device cannot run. This
 * exists because "it downloaded but won't load" is a review-killing experience.
 */
public object HardwareFit {

    public fun allowedMaxParamsGb(totalRamGb: Int): Double = when {
        totalRamGb >= 11 -> 4.0
        totalRamGb >= 8 -> 3.0
        totalRamGb >= 6 -> 2.0
        else -> 1.0
    }

    public fun fits(model: ModelDescriptor, totalRamGb: Int): Boolean {
        val params = model.paramsB ?: return true
        return params <= allowedMaxParamsGb(totalRamGb)
    }

    public fun recommendedContext(model: ModelDescriptor, totalRamGb: Int): Int = when {
        totalRamGb >= 11 && (model.paramsB ?: 0.0) <= 3.0 -> minOf(model.contextMax, 8_192)
        totalRamGb >= 11 -> minOf(model.contextMax, 4_096)
        else -> minOf(model.contextMax, 4_096)
    }
}
