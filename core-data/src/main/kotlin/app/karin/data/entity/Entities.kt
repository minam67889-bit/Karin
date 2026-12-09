package app.karin.data.entity

/**
 * Persistence DTOs mirroring `docs/DATA_MODEL.md` §3.
 *
 * **Status (M1):** plain immutable data classes, no Room annotations yet. Room + SQLCipher is
 * stage-2 of the storage work and its compatibility is unproven (spike S-02, KNOWN_ISSUES KI-02);
 * adding annotations for a code generator that has never run would be an unverifiable claim, and
 * one that makes the whole APK build depend on an unresolved coordinate. The property names match
 * the documented column names (camelCase ↔ snake_case), so mapping stays mechanical.
 */
data class PersonEntity(
    val id: String,
    val displayName: String,
    val isSelf: Boolean = false,
    val mergedInto: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
)

data class PersonIdentityEntity(
    val provider: String,
    val providerUserId: String,
    val personId: String,
)

data class ChatEntity(
    val id: String,
    val tgChatId: Long,
    val type: String,
    val title: String?,
    val aiEnabled: Boolean = true,
    val createdAt: Long,
    val deletedAt: Long? = null,
)

data class MessageEntity(
    val id: String,
    val chatId: String,
    val tgMessageId: Long,
    val senderPersonId: String?,
    val sentAt: Long,
    val editedAt: Long?,
    val deviceAt: Long,
    val kind: String,
    val text: String?,
    val contentHash: String,
    val deletedAt: Long? = null,
)

data class MemoryItemEntity(
    val id: String,
    val kind: String,
    val status: String,
    val claim: String,
    val payloadJson: String?,
    val subjectPersonId: String?,
    val occurredAt: Long?,
    val occurredPrecision: String,
    val trustClass: String,
    val confidence: Double,
    val extractorModelId: String?,
    val extractorVersion: String,
    val userConfirmed: Boolean,
    val supersededBy: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
)

data class ProvenanceEntity(
    val id: String,
    val memoryId: String,
    val sourceKind: String,
    val sourceId: String,
    val quote: String?,
    val spanStart: Int?,
    val spanEnd: Int?,
    val weight: Double,
    val createdAt: Long,
)

data class JobEntity(
    val id: String,
    val stage: String,
    val targetKind: String,
    val targetId: String?,
    val version: String,
    val state: String,
    val attempts: Int,
    val priority: Int,
    val lastErrorCode: String?,
    val retryAt: Long?,
    val leaseUntil: Long?,
    val createdAt: Long,
    val startedAt: Long?,
    val finishedAt: Long?,
)

data class ToolAuditEntity(
    val id: String,
    val at: Long,
    val toolName: String,
    val risk: String?,
    val argsDigest: String,
    val argsRedacted: String?,
    val capabilityId: String?,
    val decision: String,
    val denyReason: String?,
    val resultSummary: String?,
)
