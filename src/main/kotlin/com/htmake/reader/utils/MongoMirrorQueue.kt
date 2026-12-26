package com.htmake.reader.utils

import java.util.LinkedHashMap

/**
 * Bounded, coalescing queue for best-effort Mongo mirrors of local JSON files.
 * A newer value for the same path replaces an older pending value in-place
 * (and moves it to the newest position). Failed jobs get capped exponential
 * backoff, while never blocking the local save that scheduled them.
 */
internal class MongoMirrorQueue(
    private val maxEntries: Int = 512,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val maxBackoffMs: Long = 60_000L
) {
    data class Job(
        val path: String,
        val content: String,
        val revision: Long = 0L,
        val attempts: Int = 0,
        val nextAttemptAt: Long = 0L
    )

    private val pending = LinkedHashMap<String, Job>()

    @Synchronized
    fun enqueue(path: String, content: String, revision: Long = 0L) {
        if (path.isEmpty()) return
        pending.remove(path)
        pending[path] = Job(path = path, content = content, revision = revision)
        trimToBound()
    }

    @Synchronized
    fun poll(): Job? {
        val now = clock()
        val iterator = pending.entries.iterator()
        while (iterator.hasNext()) {
            val job = iterator.next().value
            if (job.nextAttemptAt <= now) {
                iterator.remove()
                return job
            }
        }
        return null
    }

    @Synchronized
    fun requeueAfterFailure(job: Job) {
        if (pending.containsKey(job.path)) return
        val attempts = job.attempts + 1
        val shift = (attempts - 1).coerceIn(0, 6)
        val backoff = (1_000L shl shift).coerceAtMost(maxBackoffMs)
        pending[job.path] = job.copy(
            attempts = attempts,
            nextAttemptAt = clock() + backoff
        )
        trimToBound()
    }

    @Synchronized
    fun nextWaitMillis(): Long? {
        if (pending.isEmpty()) return null
        val now = clock()
        return pending.values.minOfOrNull { it.nextAttemptAt }
            ?.minus(now)
            ?.coerceAtLeast(0L)
    }

    @Synchronized
    fun size(): Int = pending.size

    @Synchronized
    fun latestContent(path: String): String? = pending[path]?.content

    private fun trimToBound() {
        if (maxEntries <= 0) {
            pending.clear()
            return
        }
        while (pending.size > maxEntries) {
            val oldest = pending.keys.iterator().next()
            pending.remove(oldest)
        }
    }
}