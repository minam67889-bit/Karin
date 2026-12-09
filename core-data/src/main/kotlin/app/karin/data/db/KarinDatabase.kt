package app.karin.data.db

/**
 * Placeholder for the single encrypted database (ADR-0006).
 *
 * Deliberately not a working database: the SQLCipher + Room stack has never been compiled here
 * (spike S-02, KI-02), and a class that *looks* like it opens an encrypted database but cannot be
 * built is worse than an empty slot with a name. What is fixed now:
 *
 * - exactly one database file, `karin.db`, in the app's private storage;
 * - the key is a 32-byte raw key from `KeyProvider.dbKey()`, never a passphrase;
 * - there is no unencrypted code path — when [open] is implemented, it takes the key as an
 *   argument and fails without it.
 */
object KarinDatabase {
    const val NAME: String = "karin.db"

    /** Schema version owned by this codebase; migrations are explicit, never destructive. */
    const val SCHEMA_VERSION: Int = 1

    fun open(key: ByteArray): Nothing =
        throw UnsupportedOperationException(
            "encrypted database lands with spike S-02 (Room+SQLCipher on API 31); key length=${key.size}",
        )
}
