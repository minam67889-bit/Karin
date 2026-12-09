package app.karin.crypto

import java.io.File
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted blob storage (audio, voiceprints, exports-in-progress): AES-256-GCM with a 12-byte
 * nonce prefix and the associated data bound in, so a file moved to another context fails to open.
 *
 * Why not Tink yet: Tink's streaming AEAD is the right primitive for multi-hundred-megabyte audio,
 * and it is the intended replacement (D-051). The JCE primitive is used now because it needs no
 * dependency and is already the same construction the Keystore path uses — and because a
 * dependency that cannot be resolved here would break the build.
 */
class BlobCipher(private val key: ByteArray) {

    init {
        require(key.size == 32) { "AES-256 requires a 32-byte key, got ${key.size}" }
    }

    fun write(file: File, associatedData: ByteArray, body: ByteArray) {
        file.parentFile?.mkdirs()
        val nonce = ByteArray(NONCE_LEN).also { SecureRandom().nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce))
        cipher.updateAAD(associatedData)
        val ciphertext = cipher.doFinal(body)
        file.writeBytes(nonce + ciphertext)
    }

    fun read(file: File, associatedData: ByteArray): ByteArray {
        val blob = file.readBytes()
        require(blob.size > NONCE_LEN) { "file too short to be a Karin blob" }
        val cipher = Cipher.getInstance(TRANSFORM)
        cipher.init(
            Cipher.DECRYPT_MODE,
            SecretKeySpec(key, "AES"),
            GCMParameterSpec(TAG_BITS, blob.copyOfRange(0, NONCE_LEN)),
        )
        cipher.updateAAD(associatedData)
        return cipher.doFinal(blob.copyOfRange(NONCE_LEN, blob.size))
    }

    private companion object {
        const val TRANSFORM = "AES/GCM/NoPadding"
        const val NONCE_LEN = 12
        const val TAG_BITS = 128
    }
}
