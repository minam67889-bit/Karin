package app.karin.app.store

import app.karin.crypto.BlobCipher
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.Json
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Small encrypted JSON documents — conversations, cards, the model registry.
 *
 * Why not SQLite yet: spike S-02 (SQLCipher + Room on API 31) has not run, and shipping an
 * unverified database would either break the build or silently store plaintext. This store is the
 * honest interim: every byte on disk is AES-256-GCM under the Keystore-wrapped key, writes are
 * atomic (tmp + rename), and the whole file is rewritten on change — fine for kilobytes to a few
 * megabytes, not for a chat history of years (D-053).
 */
class EncryptedJson(
    private val cipher: BlobCipher,
    private val dir: File,
    private val json: Json = Json { ignoreUnknownKeys = true; encodeDefaults = true },
) {
    private val locks = ConcurrentHashMap<String, ReentrantLock>()
    private fun lockFor(name: String): ReentrantLock = locks.computeIfAbsent(name) { ReentrantLock() }

    fun <T> read(name: String, serializer: KSerializer<T>, fallback: T): T = lockFor(name).withLock {
        val file = File(dir, name)
        if (!file.exists()) return@withLock fallback
        return runCatching {
            val plain = cipher.read(file, name.toByteArray())
            json.decodeFromString(serializer, plain.toString(Charsets.UTF_8))
        }.onSuccess {
            StoreHealth.readOk(name)
        }.getOrElse { error ->
            // A corrupt or foreign-key document must not take the app down; the caller shows the
            // empty state and the file is left in place for recovery (never silently overwritten).
            // Silently is the part that had to change: the screen can now say *why* it is empty (D-086).
            StoreHealth.readFailed(name, error)
            app.karin.app.diagnostic.DiagnosticLog.error("STORE", "could not read $name", error)
            fallback
        }
    }

    fun <T> write(name: String, serializer: KSerializer<T>, value: T) = lockFor(name).withLock {
        dir.mkdirs()
        val file = File(dir, name)
        val tmp = File(dir, "$name.${Thread.currentThread().id}.${System.nanoTime()}.tmp")
        val bytes = json.encodeToString(serializer, value).toByteArray(Charsets.UTF_8)
        runCatching { cipher.write(tmp, name.toByteArray(), bytes) }
            .onSuccess { StoreHealth.readOk("write:$name") }
            .onFailure {
                StoreHealth.writeFailed(name, it)
                app.karin.app.diagnostic.DiagnosticLog.error("STORE", "could not write $name", it)
                throw it
            }
        if (!tmp.renameTo(file)) {
            file.delete()
            check(tmp.renameTo(file)) { "could not replace $name" }
        }
    }

    fun exists(name: String): Boolean = File(dir, name).exists()
    fun sizeOf(name: String): Long = File(dir, name).let { if (it.exists()) it.length() else 0L }
}
