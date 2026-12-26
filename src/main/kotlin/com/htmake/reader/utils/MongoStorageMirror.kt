package com.htmake.reader.utils

import mu.KLogger
import mu.KotlinLogging
import java.util.concurrent.atomic.AtomicLong

/**
 * Single daemon worker that mirrors local JSON saves to Mongo without blocking
 * the request that performed the durable local write. During a network outage
 * the worker may be occupied by one driver call, while newer writes coalesce in
 * the bounded queue and are retried with backoff.
 */
internal object MongoStorageMirror {
    private val logger: KLogger = KotlinLogging.logger {}
    private val queue = MongoMirrorQueue()
    private val stateLock = Any()
    private var workerActive = false
    private val revisionClock = AtomicLong(System.currentTimeMillis())

    internal fun nextRevision(): Long =
        revisionClock.updateAndGet { previous -> maxOf(System.currentTimeMillis(), previous + 1L) }

    fun schedule(path: String, content: String) {
        if (path.isEmpty() || !MongoManager.isInit()) return
        queue.enqueue(path, content, nextRevision())
        synchronized(stateLock) {
            if (!workerActive) {
                workerActive = true
                Thread(::runLoop, "reader-mongo-mirror").apply {
                    isDaemon = true
                    start()
                }
            }
        }
    }

    internal fun pendingCount(): Int = queue.size()

    private fun runLoop() {
        while (true) {
            if (!MongoManager.isInit()) {
                synchronized(stateLock) { workerActive = false }
                return
            }
            val job = queue.poll()
            if (job == null) {
                val waitMs = queue.nextWaitMillis()
                if (waitMs == null) {
                    synchronized(stateLock) {
                        if (queue.size() == 0) {
                            workerActive = false
                            return
                        }
                    }
                    continue
                }
                try {
                    Thread.sleep(waitMs.coerceIn(25L, 1_000L))
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    synchronized(stateLock) { workerActive = false }
                    return
                }
                continue
            }
            val saved = runCatching {
                saveMongoFile(job.path, job.content, durable = false, revision = job.revision)
            }.getOrElse { error ->
                logger.warn("Mongo mirror {} failed: {}", job.path, error.message)
                false
            }
            if (!saved) {
                queue.requeueAfterFailure(job)
            }
        }
    }
}