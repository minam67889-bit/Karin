package app.karin.crypto

import com.google.crypto.tink.Aead
import com.google.crypto.tink.aead.AeadConfig
import com.google.crypto.tink.subtle.AesGcmJce
import java.io.File
import java.io.InputStream
import java.io.OutputStream

/**
 * Encrypted blob storage (audio, voiceprints, exports-in-progress). Per-file DEK wrapped by the
 * Keystore KEK; the file itself is AEAD-protected, so tampering is detected on read.
 *
 * Tink's streaming AEAD is the intended primitive (`docs/THREAT_MODEL.md` §5); the simple
 * in-memory variant below is a placeholder that keeps the API honest until the streaming keyset
 * is wired in P1. NOT RUN — see TEST_RESULTS.md TR-02.
 */
class BlobCipher(
    private val keysetBytes: ByteArray,
) {
    init {
        runCatching { AeadConfig.register() }
    }

    private fun aead(): Aead = AesGcmJce(keysetBytes)

    fun write(file: File, associatedData: ByteArray, body: ByteArray) {
        file.parentFile?.mkdirs()
        file.writeBytes(aead().encrypt(body, associatedData))
    }

    fun read(file: File, associatedData: ByteArray): ByteArray =
        aead().decrypt(file.readBytes(), associatedData)

    /** Bulk path for large files; implemented with streaming AEAD in P1. */
    fun writeStream(file: File, associatedData: ByteArray, body: InputStream): Long =
        throw UnsupportedOperationException("streaming AEAD lands in P1 (see IMPLEMENTATION_LOG M3)")

    fun readStream(file: File, associatedData: ByteArray): OutputStream =
        throw UnsupportedOperationException("streaming AEAD lands in P1")
}
