package com.htmake.reader.utils

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class MongoMirrorQueueTest {

    @Test
    fun `newer writes for the same path coalesce and move to newest position`() {
        var now = 100L
        val queue = MongoMirrorQueue(maxEntries = 8, clock = { now })

        queue.enqueue("bookmark.json", "one", revision = 10L)
        queue.enqueue("bookSource.json", "two")
        queue.enqueue("bookmark.json", "three", revision = 30L)

        assertEquals(2, queue.size())
        assertEquals("three", queue.latestContent("bookmark.json"))
        val first = queue.poll()
        assertEquals("bookSource.json", first?.path)
        val second = queue.poll()
        assertEquals("bookmark.json", second?.path)
        assertEquals("three", second?.content)
        assertEquals(30L, second?.revision)
        assertNull(queue.poll())
    }

    @Test
    fun `pending paths stay bounded by evicting the oldest entry`() {
        val queue = MongoMirrorQueue(maxEntries = 2, clock = { 0L })
        queue.enqueue("a", "1")
        queue.enqueue("b", "2")
        queue.enqueue("c", "3")

        assertEquals(2, queue.size())
        assertNull(queue.latestContent("a"))
        assertEquals("2", queue.latestContent("b"))
        assertEquals("3", queue.latestContent("c"))
    }

    @Test
    fun `failed jobs back off and newer content is never overwritten by a stale failure`() {
        var now = 10_000L
        val queue = MongoMirrorQueue(clock = { now })
        val failed = MongoMirrorQueue.Job("bookmark.json", "old")
        queue.requeueAfterFailure(failed)
        assertNull(queue.poll())
        assertEquals(1_000L, queue.nextWaitMillis())

        now += 1_000L
        assertEquals("old", queue.poll()?.content)

        queue.enqueue("bookmark.json", "new")
        val staleJob = MongoMirrorQueue.Job("bookmark.json", "stale", attempts = 0)
        queue.requeueAfterFailure(staleJob)
        assertEquals("new", queue.latestContent("bookmark.json"))
    }
}