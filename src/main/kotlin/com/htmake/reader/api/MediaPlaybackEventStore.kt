package com.htmake.reader.api

import com.htmake.reader.api.controller.SafePathSegment
import io.legado.app.adapters.MediaPlaybackRequest
import kotlinx.coroutines.delay
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.UUID

/**
 * 书源 JS 调用 openAudioPlayer/openVideoPlayer 后产生的宿主播放事件。
 *
 * 队列只驻留在当前 JVM 进程内：按用户命名空间隔离、限制单用户容量与全局
 * 命名空间数量，并按时间过期。拉取即消费，避免同一事件在多个轮询中被重复播放。
 */
data class MediaPlaybackEvent(
    val id: String,
    val url: String,
    val title: String,
    val isAudio: Boolean,
    val isFloat: Boolean,
    val sourceKey: String?,
    val sourceName: String,
    val createdAt: Long,
    val expiresAt: Long
)

class MediaPlaybackEventStore(
    private val ttlMs: Long = DEFAULT_TTL_MS,
    private val maxPerNamespace: Int = DEFAULT_MAX_PER_NAMESPACE,
    private val maxNamespaces: Int = DEFAULT_MAX_NAMESPACES,
    private val clock: () -> Long = { System.currentTimeMillis() },
    private val idGenerator: () -> String = { UUID.randomUUID().toString() }
) {
    private data class NormalizedRequest(
        val url: String,
        val title: String,
        val isAudio: Boolean,
        val isFloat: Boolean,
        val sourceKey: String?,
        val sourceName: String
    ) {
        val dedupKey: String
            get() = listOf(url, title, isAudio, isFloat, sourceKey.orEmpty(), sourceName).joinToString("\u0000")
    }

    private data class QueuedEvent(
        val event: MediaPlaybackEvent,
        val dedupKey: String
    )

    private val lock = Any()
    private val queues = object :
        LinkedHashMap<String, ArrayDeque<QueuedEvent>>(16, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, ArrayDeque<QueuedEvent>>?
        ): Boolean = size > maxNamespaces
    }

    /**
     * 入队成功返回事件（重复的待播放请求返回既有事件）；非法输入返回 null。
     */
    fun enqueue(request: MediaPlaybackRequest): MediaPlaybackEvent? =
        enqueue(request.userNameSpace, request)

    fun enqueue(userNameSpace: String, request: MediaPlaybackRequest): MediaPlaybackEvent? {
        val namespace = normalizeNamespace(userNameSpace) ?: return null
        val normalized = normalizeRequest(request) ?: return null
        synchronized(lock) {
            val now = clock()
            pruneExpiredLocked(now)
            val queue = queues.getOrPut(namespace) { ArrayDeque() }
            val duplicate = queue.firstOrNull { it.dedupKey == normalized.dedupKey }
            if (duplicate != null) return duplicate.event
            while (queue.size >= maxPerNamespace.coerceAtLeast(1)) {
                queue.removeFirst()
            }
            val event = MediaPlaybackEvent(
                id = idGenerator(),
                url = normalized.url,
                title = normalized.title,
                isAudio = normalized.isAudio,
                isFloat = normalized.isFloat,
                sourceKey = normalized.sourceKey,
                sourceName = normalized.sourceName,
                createdAt = now,
                expiresAt = now + ttlMs.coerceAtLeast(1L)
            )
            queue.addLast(QueuedEvent(event, normalized.dedupKey))
            return event
        }
    }

    /**
     * 消费指定命名空间的下一条事件。waitMs > 0 时进行可取消长轮询，
     * 有新事件即返回，超时返回 null。
     */
    suspend fun pull(
        userNameSpace: String,
        waitMs: Long = 0L,
        pollIntervalMs: Long = DEFAULT_POLL_INTERVAL_MS
    ): MediaPlaybackEvent? {
        val namespace = normalizeNamespace(userNameSpace) ?: return null
        val boundedWait = waitMs.coerceIn(0L, MAX_PULL_WAIT_MS)
        val deadlineNs = System.nanoTime() + boundedWait * 1_000_000L
        while (true) {
            val event = synchronized(lock) {
                val now = clock()
                pruneExpiredLocked(now)
                val queue = queues[namespace]
                if (queue == null || queue.isEmpty()) {
                    null
                } else {
                    val next = queue.removeFirst()
                    if (queue.isEmpty()) queues.remove(namespace)
                    next.event
                }
            }
            if (event != null) return event
            if (boundedWait <= 0L) return null
            val remainingNs = deadlineNs - System.nanoTime()
            if (remainingNs <= 0L) return null
            val sleepMs = minOf(
                pollIntervalMs.coerceAtLeast(1L),
                (remainingNs + 999_999L) / 1_000_000L
            )
            delay(sleepMs)
        }
    }

    fun pendingCount(userNameSpace: String): Int {
        val namespace = normalizeNamespace(userNameSpace) ?: return 0
        return synchronized(lock) {
            pruneExpiredLocked(clock())
            queues[namespace]?.size ?: 0
        }
    }

    fun clear(userNameSpace: String? = null) {
        synchronized(lock) {
            if (userNameSpace == null) {
                queues.clear()
            } else {
                normalizeNamespace(userNameSpace)?.let { queues.remove(it) }
            }
        }
    }

    private fun pruneExpiredLocked(now: Long) {
        val iterator = queues.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            val queue = entry.value
            while (queue.isNotEmpty() && queue.first().event.expiresAt <= now) {
                queue.removeFirst()
            }
            if (queue.isEmpty()) iterator.remove()
        }
    }

    private fun normalizeNamespace(raw: String?): String? {
        val namespace = raw?.trim().orEmpty().ifEmpty { "default" }
        if (namespace.length > MAX_NAMESPACE_LENGTH) return null
        if (!SafePathSegment.isValid(namespace)) return null
        return namespace
    }

    private fun normalizeRequest(request: MediaPlaybackRequest): NormalizedRequest? {
        val url = normalizeMediaUrl(request.url) ?: return null
        val title = sanitizeText(request.title, MAX_TITLE_LENGTH)
        val sourceKey = sanitizeText(request.sourceKey.orEmpty(), MAX_SOURCE_KEY_LENGTH)
            .ifEmpty { null }
        val sourceName = sanitizeText(request.sourceName, MAX_SOURCE_NAME_LENGTH)
        return NormalizedRequest(
            url = url,
            title = title,
            isAudio = request.isAudio,
            isFloat = request.isFloat,
            sourceKey = sourceKey,
            sourceName = sourceName
        )
    }

    private fun normalizeMediaUrl(raw: String?): String? {
        val url = raw?.trim().orEmpty()
        if (url.isEmpty() || url.length > MAX_URL_LENGTH) return null
        if (url.any { it.isISOControl() || it == '\u007f' }) return null
        if (url.startsWith("__API_ROOT__/", ignoreCase = true)) {
            return "__API_ROOT__/" + url.substring("__API_ROOT__/".length)
        }
        if (url.startsWith("/") && !url.startsWith("//")) return url
        if (url.startsWith("http://", ignoreCase = true) ||
            url.startsWith("https://", ignoreCase = true)
        ) {
            return url.toHttpUrlOrNull()?.toString()
        }
        return null
    }

    private fun sanitizeText(raw: String?, maxLength: Int): String {
        if (raw.isNullOrEmpty()) return ""
        return raw.replace(CONTROL_CHARS, " ").trim().take(maxLength)
    }

    companion object {
        const val DEFAULT_TTL_MS: Long = 3 * 60_000L
        const val DEFAULT_MAX_PER_NAMESPACE: Int = 16
        const val DEFAULT_MAX_NAMESPACES: Int = 256
        const val DEFAULT_POLL_INTERVAL_MS: Long = 50L
        const val MAX_PULL_WAIT_MS: Long = 20_000L
        const val MAX_URL_LENGTH: Int = 8192
        const val MAX_TITLE_LENGTH: Int = 300
        const val MAX_SOURCE_KEY_LENGTH: Int = 2048
        const val MAX_SOURCE_NAME_LENGTH: Int = 200
        const val MAX_NAMESPACE_LENGTH: Int = 128

        private val CONTROL_CHARS = Regex("[\\u0000-\\u001f\\u007f]+")

        val default: MediaPlaybackEventStore = MediaPlaybackEventStore()
    }
}
