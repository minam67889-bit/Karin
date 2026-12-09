package app.karin.data.db

import android.content.Context
import androidx.room.RoomDatabase
import app.karin.data.entity.ChatEntity
import app.karin.data.entity.JobEntity
import app.karin.data.entity.MemoryItemEntity
import app.karin.data.entity.MessageEntity
import app.karin.data.entity.PersonEntity
import app.karin.data.entity.PersonIdentityEntity
import app.karin.data.entity.ProvenanceEntity
import app.karin.data.entity.ToolAuditEntity
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

/**
 * One encrypted database (ADR-0006). Opening requires the SQLCipher key from
 * [app.karin.crypto.KeystoreKeyProvider]; there is no code path that opens it unencrypted.
 *
 * STATUS: the Room 3 annotations/entities are written but never compiled against Room 3 — see
 * KNOWN_ISSUES KI-02 and spike S-02. The SQLCipher factory wiring below is the documented
 * integration point verified in the sqlcipher-android README.
 */
@androidx.room.Database(
    entities = [
        PersonEntity::class,
        PersonIdentityEntity::class,
        ChatEntity::class,
        MessageEntity::class,
        MemoryItemEntity::class,
        ProvenanceEntity::class,
        JobEntity::class,
        ToolAuditEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class KarinDatabase : RoomDatabase() {

    companion object {
        const val NAME = "karin.db"

        /**
         * @param key 32-byte raw SQLCipher key from the KeyProvider; caller must zero it after use.
         */
        fun factory(key: ByteArray, legacyCompatibility: Boolean = false): SupportOpenHelperFactory =
            SupportOpenHelperFactory(key, legacyCompatibility)
    }
}
