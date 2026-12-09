package app.karin.pipeline

import app.karin.common.Ulid

/**
 * The job journal (ADR-0014). Android kills processes; a pipeline stage that is not recorded here
 * is work the user loses silently. Every stage implementation must be idempotent for
 * (stage, target, version), which is why [Job] carries a version.
 */
public enum class Stage { INGEST, EXTRACT, EMBED, INDEX, SUMMARIZE, TRANSCRIBE, DIARIZE, PURGE, REINDEX, EXPORT }

public enum class JobState { QUEUED, RUNNING, DONE, FAILED, INTERRUPTED, CANCELLED }

public data class Job(
    val id: String,
    val stage: Stage,
    val targetKind: String,
    val targetId: String?,
    val version: String,
    val state: JobState = JobState.QUEUED,
    val attempts: Int = 0,
    val priority: Int = 100,
    val retryAtMs: Long? = null,
    val leaseUntilMs: Long? = null,
    val lastErrorCode: String? = null,
    val createdAtMs: Long,
    val startedAtMs: Long? = null,
    val finishedAtMs: Long? = null,
) {
    public val key: String get() = "$stage|$targetKind|${targetId.orEmpty()}|$version"
}

public interface JobStore {
    public suspend fun enqueue(job: Job): String
    public suspend fun claimNext(nowMs: Long, leaseMs: Long): Job?
    public suspend fun complete(id: String, nowMs: Long)
    public suspend fun fail(id: String, code: String, retryAtMs: Long?, nowMs: Long)
    /** Called on process start: RUNNING rows from a previous process are dead. */
    public suspend fun reconcileInterrupted(processStartMs: Long): Int
    public suspend fun all(): List<Job>
}

/**
 * In-memory store used by tests and by the first integration slice. The Room-backed
 * implementation (`job` table, DATA_MODEL §3.7) lands with the data module.
 */
public class InMemoryJobStore : JobStore {
    private val jobs = LinkedHashMap<String, Job>()

    /** key = stage|target|version → id, so a re-enqueue returns the existing job. */
    private val byKey = HashMap<String, String>()

    override suspend fun enqueue(job: Job): String {
        val existingId = byKey[job.key]
        val existing = existingId?.let { jobs[it] }
        if (existing != null && existing.state != JobState.FAILED && existing.state != JobState.CANCELLED) {
            return existing.id   // idempotent enqueue
        }
        val id = job.id.ifBlank { Ulid.at(job.createdAtMs) }
        jobs[id] = job.copy(id = id)
        byKey[job.key] = id
        return id
    }

    override suspend fun claimNext(nowMs: Long, leaseMs: Long): Job? {
        val candidate = jobs.values
            .filter { it.state == JobState.QUEUED && (it.retryAtMs == null || it.retryAtMs <= nowMs) }
            .minByOrNull { it.priority }
            ?: return null
        val claimed = candidate.copy(state = JobState.RUNNING, startedAtMs = nowMs, leaseUntilMs = nowMs + leaseMs, attempts = candidate.attempts + 1)
        jobs[claimed.id] = claimed
        return claimed
    }

    override suspend fun complete(id: String, nowMs: Long) {
        jobs[id]?.let { jobs[id] = it.copy(state = JobState.DONE, finishedAtMs = nowMs, leaseUntilMs = null) }
    }

    override suspend fun fail(id: String, code: String, retryAtMs: Long?, nowMs: Long) {
        jobs[id]?.let {
            jobs[id] = it.copy(
                state = if (retryAtMs != null) JobState.QUEUED else JobState.FAILED,
                lastErrorCode = code, retryAtMs = retryAtMs, leaseUntilMs = null,
                finishedAtMs = if (retryAtMs == null) nowMs else null,
            )
        }
    }

    override suspend fun reconcileInterrupted(processStartMs: Long): Int {
        var n = 0
        for ((id, job) in jobs.toList()) {
            if (job.state == JobState.RUNNING && (job.startedAtMs ?: 0) < processStartMs) {
                jobs[id] = job.copy(state = JobState.INTERRUPTED, leaseUntilMs = null)
                n++
            } else if (job.state == JobState.RUNNING && (job.leaseUntilMs ?: Long.MAX_VALUE) < processStartMs) {
                jobs[id] = job.copy(state = JobState.QUEUED, retryAtMs = processStartMs)
                n++
            }
        }
        return n
    }

    override suspend fun all(): List<Job> = jobs.values.toList()
}
