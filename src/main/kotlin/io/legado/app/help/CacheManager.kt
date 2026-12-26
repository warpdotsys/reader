package io.legado.app.help

import io.legado.app.adapters.ReaderAdapterHelper
import io.legado.app.model.analyzeRule.QueryTTF
import io.legado.app.utils.ACache
import java.io.File
import java.util.concurrent.ConcurrentHashMap

class CacheManager(private val userNameSpace: String) {

    private val queryTTFMap = ConcurrentHashMap<String, Pair<Long, QueryTTF>>()
    private val memoryLock = Any()
    private var memoryBytes: Long = 0L
    private val memoryMap = object : LinkedHashMap<String, Any>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Any>?): Boolean {
            if (eldest == null) return false
            val overCount = size > MAX_MEMORY_ENTRIES
            val overBytes = memoryBytes > MAX_MEMORY_BYTES
            if (overCount || overBytes) {
                memoryBytes = (memoryBytes - estimateBytes(eldest.value)).coerceAtLeast(0L)
                return true
            }
            return false
        }
    }

    val cacheInstance: ACache

    init {
        val cacheDir =
            File(ReaderAdapterHelper.getAdapter().getWorkDir("storage", "cache", "runtimeCache", userNameSpace))
        cacheInstance = ACache.get(cacheDir, 50000000L, 1000000)
    }

    fun getUserNameSpace(): String {
        return userNameSpace
    }

    @JvmOverloads
    fun put(key: String, value: Any, saveTime: Int = 0) {
        if (key.isEmpty()) {
            return
        }
        val deadline = if (saveTime == 0) 0L else System.currentTimeMillis() + saveTime * 1000
        when (value) {
            is QueryTTF -> queryTTFMap[key] = Pair(deadline, value)
            is ByteArray -> {
                queryTTFMap.remove(key)
                cacheInstance.put(key, value, saveTime)
            }
            else -> {
                queryTTFMap.remove(key)
                cacheInstance.put(key, value.toString(), saveTime)
            }
        }
    }

    fun get(key: String): String? {
        if (key.isEmpty()) {
            return null
        }
        return cacheInstance.getAsString(key)
    }

    fun getInt(key: String): Int? {
        return get(key)?.toIntOrNull()
    }

    fun getLong(key: String): Long? {
        return get(key)?.toLongOrNull()
    }

    fun getDouble(key: String): Double? {
        return get(key)?.toDoubleOrNull()
    }

    fun getFloat(key: String): Float? {
        return get(key)?.toFloatOrNull()
    }

    fun getByteArray(key: String): ByteArray? {
        if (key.isEmpty()) {
            return null
        }
        return cacheInstance.getAsBinary(key)
    }

    fun getQueryTTF(key: String): QueryTTF? {
        val cache = queryTTFMap[key] ?: return null
        if (cache.first == 0L || cache.first > System.currentTimeMillis()) {
            return cache.second
        }
        queryTTFMap.remove(key, cache)
        return null
    }

    fun putFile(key: String, value: String, saveTime: Int = 0) {
        if (key.isEmpty()) {
            return
        }
        cacheInstance.put(key, value, saveTime)
    }

    fun getFile(key: String): String? {
        if (key.isEmpty()) {
            return null
        }
        return cacheInstance.getAsString(key)
    }

    fun delete(key: String) {
        if (key.isEmpty()) {
            return
        }
        queryTTFMap.remove(key)
        deleteMemory(key)
        cacheInstance.remove(key)
    }

    /**
     * legado-E 兼容：仅在当前用户命名空间内生效的有界内存缓存（防跨用户串数据与 OOM）。
     */
    fun putMemory(key: String, value: Any) {
        if (key.isEmpty()) return
        val incomingBytes = estimateBytes(value)
        if (incomingBytes > MAX_MEMORY_BYTES) return
        synchronized(memoryLock) {
            memoryMap.remove(key)?.let { old ->
                memoryBytes = (memoryBytes - estimateBytes(old)).coerceAtLeast(0L)
            }
            memoryBytes += incomingBytes
            memoryMap[key] = value
            while (memoryBytes > MAX_MEMORY_BYTES && memoryMap.size > 1) {
                val it = memoryMap.entries.iterator()
                if (!it.hasNext()) break
                val eldest = it.next()
                memoryBytes = (memoryBytes - estimateBytes(eldest.value)).coerceAtLeast(0L)
                it.remove()
            }
        }
    }

    fun getFromMemory(key: String): Any? {
        if (key.isEmpty()) return null
        synchronized(memoryLock) {
            return memoryMap[key]
        }
    }

    fun deleteMemory(key: String) {
        if (key.isEmpty()) return
        synchronized(memoryLock) {
            memoryMap.remove(key)?.let { old ->
                memoryBytes = (memoryBytes - estimateBytes(old)).coerceAtLeast(0L)
            }
        }
    }

    fun clearSourceVariables() {
        synchronized(memoryLock) {
            val it = memoryMap.entries.iterator()
            while (it.hasNext()) {
                val entry = it.next()
                val k = entry.key
                if (k.startsWith("v_") ||
                    k.startsWith("userInfo_") ||
                    k.startsWith("loginHeader_") ||
                    k.startsWith("sourceVariable_")
                ) {
                    memoryBytes = (memoryBytes - estimateBytes(entry.value)).coerceAtLeast(0L)
                    it.remove()
                }
            }
        }
    }

    private fun estimateBytes(value: Any): Long = when (value) {
        is ByteArray -> value.size.toLong()
        is CharSequence -> value.length.toLong() * 2L
        else -> value.toString().length.toLong() * 2L
    }

    companion object {
        private const val MAX_MEMORY_ENTRIES = 512
        private const val MAX_MEMORY_BYTES = 4L * 1024L * 1024L
    }
}
