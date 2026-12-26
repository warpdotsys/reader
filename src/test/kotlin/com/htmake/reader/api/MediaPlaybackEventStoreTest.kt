package com.htmake.reader.api

import io.legado.app.adapters.MediaPlaybackRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MediaPlaybackEventStoreTest {

    @Test
    fun `events are isolated by namespace and consumed once`() = runBlocking {
        val store = MediaPlaybackEventStore()
        val audio = request("https://media.test/a.mp3", "音频")
        val video = request("https://media.test/v.mp4", "视频", isAudio = false)

        store.enqueue("alice", audio)
        store.enqueue("bob", video)

        assertEquals(1, store.pendingCount("alice"))
        assertEquals(1, store.pendingCount("bob"))
        val bobEvent = store.pull("bob")
        assertNotNull(bobEvent)
        assertEquals("视频", bobEvent!!.title)
        assertNull(store.pull("bob"))
        val aliceEvent = store.pull("alice")
        assertNotNull(aliceEvent)
        assertEquals("音频", aliceEvent!!.title)
        assertTrue(aliceEvent.isAudio)
        assertNull(store.pull("alice"))
        assertEquals(0, store.pendingCount("bob"))
    }

    @Test
    fun `unsafe protocols and namespaces are rejected`() = runBlocking {
        val store = MediaPlaybackEventStore()

        assertNull(store.enqueue("alice", request("javascript:alert(1)", "bad")))
        assertNull(store.enqueue("alice", request("file:///etc/passwd", "bad")))
        assertNull(store.enqueue("alice", request("data:audio/wav;base64,AAAA", "bad")))
        assertNull(store.enqueue("alice", request("//evil.test/a.mp3", "bad")))
        assertNull(store.enqueue("../bob", request("https://media.test/a.mp3", "bad")))
        assertNull(store.pull("../bob"))

        assertNull(store.pull("alice"))
        assertEquals(0, store.pendingCount("alice"))
    }

    @Test
    fun `relative media urls are kept while text metadata is normalized`() = runBlocking {
        val store = MediaPlaybackEventStore()
        val marked = store.enqueue(
            " alice ",
            MediaPlaybackRequest(
                url = " __API_ROOT__/book-assets/default/book/a.mp3 ",
                title = "  第一章\n音频  ",
                isAudio = true,
                isFloat = true,
                sourceKey = " https://source.test/source ",
                sourceName = " 示例\u0000书源 "
            )
        )
        assertNotNull(marked)
        val event = store.pull("alice")
        assertNotNull(event)
        assertEquals("__API_ROOT__/book-assets/default/book/a.mp3", event!!.url)
        assertEquals("第一章 音频", event.title)
        assertEquals("https://source.test/source", event.sourceKey)
        assertEquals("示例 书源", event.sourceName)
        assertTrue(event.isAudio && event.isFloat)
    }

    @Test
    fun `duplicate pending requests coalesce and capacity evicts the oldest`() = runBlocking {
        val store = MediaPlaybackEventStore(maxPerNamespace = 2)
        val first = request("https://media.test/1.mp3", "1")
        val duplicate = store.enqueue("alice", first)
        val same = store.enqueue("alice", first)
        assertNotNull(duplicate)
        assertEquals(duplicate!!.id, same!!.id)
        assertEquals(1, store.pendingCount("alice"))

        store.enqueue("alice", request("https://media.test/2.mp3", "2"))
        store.enqueue("alice", request("https://media.test/3.mp3", "3"))
        assertEquals(2, store.pendingCount("alice"))
        val second = store.pull("alice")!!
        val third = store.pull("alice")!!
        assertEquals("2", second.title)
        assertEquals("3", third.title)
    }

    @Test
    fun `expired events are pruned and old namespaces are bounded`() = runBlocking {
        var now = 1_000L
        val store = MediaPlaybackEventStore(
            ttlMs = 100L,
            maxNamespaces = 2,
            clock = { now }
        )
        store.enqueue("alice", request("https://media.test/a.mp3", "a"))
        store.enqueue("bob", request("https://media.test/b.mp3", "b"))
        now = 1_100L
        assertNull(store.pull("alice"))
        assertEquals(0, store.pendingCount("alice"))

        store.enqueue("alice", request("https://media.test/a2.mp3", "a2"))
        store.enqueue("carol", request("https://media.test/c.mp3", "c"))
        assertEquals(0, store.pendingCount("bob"))
        assertEquals("a2", store.pull("alice")!!.title)
        assertEquals("c", store.pull("carol")!!.title)
    }

    @Test
    fun `long polling wakes when another coroutine enqueues an event`() = runBlocking {
        val store = MediaPlaybackEventStore()
        launch(Dispatchers.Default) {
            delay(80)
            store.enqueue("alice", request("https://media.test/wake.mp3", "wake"))
        }
        val started = System.nanoTime()
        val event = store.pull("alice", waitMs = 2_000)
        val elapsedMs = (System.nanoTime() - started) / 1_000_000
        assertNotNull(event)
        assertEquals("wake", event!!.title)
        assertTrue(elapsedMs < 1_500, "long poll took ${elapsedMs}ms")
    }

    private fun request(
        url: String,
        title: String,
        isAudio: Boolean = true,
        isFloat: Boolean = false
    ) = MediaPlaybackRequest(
        url = url,
        title = title,
        isAudio = isAudio,
        isFloat = isFloat
    )
}
