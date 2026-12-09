package app.karin.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import app.karin.domain.port.KeyProvider
import app.karin.domain.port.KeyStatus
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Keystore-backed key hierarchy (ADR-0012):
 *
 *   KEK (in Keystore, never exported)
 *     └─ wraps → DEK_db  (SQLCipher raw key)      ← [dbKey]
 *     └─ wraps → DEK_blobs (per-file keys)        ← [BlobCipher]
 *
 * The wrapped DEK lives in a private file; the KEK never leaves the TEE/StrongBox where available.
 *
 * NOT RUN ON A DEVICE in this environment (no Android runtime). The Keystore interactions follow
 * the documented API but are unverified — see TEST_RESULTS.md TR-01.
 */
class KeystoreKeyProvider(
    private val keystoreAlias: String = "karin.kek.v1",
    private val wrappedKeyFile: java.io.File,
) : KeyProvider {

    private var cached: ByteArray? = null

    override suspend fun status(): KeyStatus = when {
        cached != null -> KeyStatus.Unlocked(KeyStatus.Unlocked.Level.DEVICE)
        wrappedKeyFile.exists() -> KeyStatus.Locked
        else -> KeyStatus.Uninitialised
    }

    override suspend fun initialise(passphrase: CharArray?, requireBiometric: Boolean): Result<Unit> = runCatching {
        require(passphrase == null || passphrase.isEmpty()) { "passphrase mode is not implemented yet (D-023)" }
        if (!wrappedKeyFile.exists()) {
            val dek = ByteArray(32).also { java.security.SecureRandom().nextBytes(it) }
            wrappedKeyFile.parentFile?.mkdirs()
            wrappedKeyFile.writeBytes(wrap(dek))
            dek.fill(0)
        }
        cached = unwrap(wrappedKeyFile.readBytes())
        ensureKek(requireBiometric)
        Unit
    }

    override suspend fun unlock(): Result<KeyStatus> = runCatching {
        ensureKek(false)
        cached = unwrap(wrappedKeyFile.readBytes())
        KeyStatus.Unlocked(KeyStatus.Unlocked.Level.DEVICE) as KeyStatus
    }

    override suspend fun dbKey(): Result<ByteArray> {
        val key = cached ?: return Result.failure(IllegalStateException("locked"))
        return Result.success(key.copyOf())
    }

    override suspend fun lock() {
        cached?.fill(0)
        cached = null
    }

    // ── internals ────────────────────────────────────────────────────────────

    private fun keyStore(): KeyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }

    private fun ensureKek(requireBiometric: Boolean): SecretKey {
        val ks = keyStore()
        (ks.getEntry(keystoreAlias, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }

        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val builder = KeyGenParameterSpec.Builder(
            keystoreAlias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
        if (requireBiometric) builder.setUserAuthenticationRequired(true)
        gen.init(builder.build())
        return gen.generateKey()
    }

    private fun wrap(plain: ByteArray): ByteArray {
        val kek = ensureKek(false)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, kek)
        return cipher.iv + cipher.doFinal(plain)
    }

    private fun unwrap(blob: ByteArray): ByteArray {
        val kek = ensureKek(false)
        val iv = blob.copyOfRange(0, 12)
        val ct = blob.copyOfRange(12, blob.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, kek, GCMParameterSpec(128, iv))
        return cipher.doFinal(ct)
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
    }
}
