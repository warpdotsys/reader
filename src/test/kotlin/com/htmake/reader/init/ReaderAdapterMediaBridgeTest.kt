package com.htmake.reader.init

import com.htmake.reader.api.MediaPlaybackEventStore
import io.legado.app.adapters.MediaPlaybackRequest
import kotlinx.coroutines.runBlocking
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReaderAdapterMediaBridgeTest {

    @Test
    fun `reader adapter queues valid playback requests and rejects bad protocols`() = runBlocking {
        val namespace = "r50-adapter-test"
        MediaPlaybackEventStore.default.clear(namespace)
        try {
            val accepted = ReaderAdapter.openMediaPlayer(
                MediaPlaybackRequest(
                    url = "https://media.test/bridge.mp3",
                    title = "Bridge",
                    isAudio = true,
                    isFloat = true,
                    sourceKey = "https://source.test/source",
                    sourceName = "Bridge Source",
                    userNameSpace = namespace
                )
            )
            assertTrue(accepted)
            val rejected = ReaderAdapter.openMediaPlayer(
                MediaPlaybackRequest(
                    url = "javascript:alert(1)",
                    title = "Bad",
                    userNameSpace = namespace
                )
            )
            assertFalse(rejected)

            val event = MediaPlaybackEventStore.default.pull(namespace)
            assertNotNull(event)
            assertEquals("Bridge", event!!.title)
            assertEquals("Bridge Source", event.sourceName)
            assertTrue(event.isAudio && event.isFloat)
            assertEquals(null, MediaPlaybackEventStore.default.pull(namespace))
        } finally {
            MediaPlaybackEventStore.default.clear(namespace)
        }
    }
}
