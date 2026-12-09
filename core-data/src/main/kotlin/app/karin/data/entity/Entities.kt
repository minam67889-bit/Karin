package app.karin.data.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room entities mirroring docs/DATA_MODEL.md §3 (subset implemented so far: people, telegram
 * sources, memory, jobs, search projection). Column names are snake_case to match the DDL so the
 * SQL in the design documents stays reviewable against the code.
 *
 * Room 3 (`androidx.room3`) — annotation imports may differ from Room 2; resolving that is part
 * of S-02 (see KNOWN_ISSUES KI-02).
 */

@Entity(tableName = "person")
data class PersonEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "display_name") val displayName: String,
    @ColumnInfo(name = "is_self") val isSelf: Boolean = false,
    @ColumnInfo(name = "merged_into") val mergedInto: String? = null,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
)

@Entity(
    tableName = "person_identity",
    primaryKeys = ["provider", "provider_user_id"],
    indices = [Index("person_id")],
    foreignKeys = [ForeignKey(
        entity = PersonEntity::class,
        parentColumns = ["id"],
        childColumns = ["person_id"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class PersonIdentityEntity(
    val provider: String,
    @ColumnInfo(name = "provider_user_id") val providerUserId: String,
    @ColumnInfo(name = "person_id") val personId: String,
)

@Entity(tableName = "chat")
data class ChatEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "tg_chat_id") val tgChatId: Long,
    val type: String,
    val title: String?,
    @ColumnInfo(name = "ai_enabled") val aiEnabled: Boolean = true,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
)

@Entity(
    tableName = "message",
    indices = [Index(value = ["chat_id", "tg_message_id"], unique = true), Index("sent_at")],
    foreignKeys = [ForeignKey(
        entity = ChatEntity::class,
        parentColumns = ["id"],
        childColumns = ["chat_id"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class MessageEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "chat_id") val chatId: String,
    @ColumnInfo(name = "tg_message_id") val tgMessageId: Long,
    @ColumnInfo(name = "sender_person_id") val senderPersonId: String?,
    @ColumnInfo(name = "sent_at") val sentAt: Long,
    @ColumnInfo(name = "edited_at") val editedAt: Long?,
    @ColumnInfo(name = "device_at") val deviceAt: Long,
    val kind: String,
    val text: String?,
    @ColumnInfo(name = "content_hash") val contentHash: String,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
)

@Entity(tableName = "memory_item", indices = [Index("kind"), Index("subject_person_id"), Index("occurred_at")])
data class MemoryItemEntity(
    @PrimaryKey val id: String,
    val kind: String,
    val status: String,
    val claim: String,
    @ColumnInfo(name = "payload_json") val payloadJson: String?,
    @ColumnInfo(name = "subject_person_id") val subjectPersonId: String?,
    @ColumnInfo(name = "occurred_at") val occurredAt: Long?,
    @ColumnInfo(name = "occurred_precision") val occurredPrecision: String,
    @ColumnInfo(name = "trust_class") val trustClass: String,
    val confidence: Double,
    @ColumnInfo(name = "extractor_model_id") val extractorModelId: String?,
    @ColumnInfo(name = "extractor_version") val extractorVersion: String,
    @ColumnInfo(name = "user_confirmed") val userConfirmed: Boolean,
    @ColumnInfo(name = "superseded_by") val supersededBy: String?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
)

@Entity(
    tableName = "memory_provenance",
    indices = [Index("memory_id"), Index(value = ["source_kind", "source_id"])],
    foreignKeys = [ForeignKey(
        entity = MemoryItemEntity::class,
        parentColumns = ["id"],
        childColumns = ["memory_id"],
        onDelete = ForeignKey.CASCADE,
    )],
)
data class ProvenanceEntity(
    @PrimaryKey val id: String,
    @ColumnInfo(name = "memory_id") val memoryId: String,
    @ColumnInfo(name = "source_kind") val sourceKind: String,
    @ColumnInfo(name = "source_id") val sourceId: String,
    val quote: String?,
    @ColumnInfo(name = "span_start") val spanStart: Int?,
    @ColumnInfo(name = "span_end") val spanEnd: Int?,
    val weight: Double,
    @ColumnInfo(name = "created_at") val createdAt: Long,
)

@Entity(tableName = "job", indices = [Index(value = ["state", "priority"])])
data class JobEntity(
    @PrimaryKey val id: String,
    val stage: String,
    @ColumnInfo(name = "target_kind") val targetKind: String,
    @ColumnInfo(name = "target_id") val targetId: String?,
    val version: String,
    val state: String,
    val attempts: Int,
    val priority: Int,
    @ColumnInfo(name = "last_error_code") val lastErrorCode: String?,
    @ColumnInfo(name = "retry_at") val retryAt: Long?,
    @ColumnInfo(name = "lease_until") val leaseUntil: Long?,
    @ColumnInfo(name = "created_at") val createdAt: Long,
    @ColumnInfo(name = "started_at") val startedAt: Long?,
    @ColumnInfo(name = "finished_at") val finishedAt: Long?,
)

@Entity(tableName = "tool_audit", indices = [Index("at")])
data class ToolAuditEntity(
    @PrimaryKey val id: String,
    val at: Long,
    @ColumnInfo(name = "tool_name") val toolName: String,
    val risk: String?,
    @ColumnInfo(name = "args_digest") val argsDigest: String,
    @ColumnInfo(name = "args_redacted") val argsRedacted: String?,
    @ColumnInfo(name = "capability_id") val capabilityId: String?,
    val decision: String,
    @ColumnInfo(name = "deny_reason") val denyReason: String?,
    @ColumnInfo(name = "result_summary") val resultSummary: String?,
)
