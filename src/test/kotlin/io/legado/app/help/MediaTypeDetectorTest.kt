package io.legado.app.help

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class MediaTypeDetectorTest {

    @Test
    fun `sniffs common audio and video magic bytes`() {
        val mp3 = MediaTypeDetector.detect("ID3\u0004\u0000".toByteArray(Charsets.ISO_8859_1))
        val flac = MediaTypeDetector.detect("fLaC\u0000".toByteArray(Charsets.ISO_8859_1))
        val ogg = MediaTypeDetector.detect("OggS\u0000".toByteArray(Charsets.ISO_8859_1))
        val wav = MediaTypeDetector.detect("RIFF\u0000\u0000\u0000\u0000WAVEfmt ".toByteArray(Charsets.ISO_8859_1))
        val mp4 = MediaTypeDetector.detect(
            byteArrayOf(0, 0, 0, 24) +
                "ftypisom".toByteArray(Charsets.US_ASCII) +
                ByteArray(12)
        )
        val flv = MediaTypeDetector.detect("FLV\u0001".toByteArray(Charsets.ISO_8859_1))

        assertEquals(MediaKind.AUDIO, mp3?.kind)
        assertEquals("audio/flac", flac?.mimeType)
        assertEquals("audio/ogg", ogg?.mimeType)
        assertEquals("audio/wav", wav?.mimeType)
        assertEquals("video/mp4", mp4?.mimeType)
        assertEquals("video/x-flv", flv?.mimeType)
        assertTrue(listOf(mp3, flac, ogg, wav, mp4, flv).all { it?.fromMagic == true })
    }

    @Test
    fun `detects hls and dash manifests from text`() {
        val hls = MediaTypeDetector.detect("#EXTM3U\n#EXT-X-VERSION:3\n".toByteArray(), "playlist.txt")
        val dash = MediaTypeDetector.detect(
            "\uFEFF  <?xml version=\"1.0\"?><MPD></MPD>".toByteArray(),
            "manifest.bin"
        )

        assertEquals(MediaKind.PLAYLIST, hls?.kind)
        assertEquals("application/vnd.apple.mpegurl", hls?.mimeType)
        assertEquals(MediaKind.MANIFEST, dash?.kind)
        assertEquals("application/dash+xml", dash?.mimeType)
        assertTrue(hls?.isStreamableMedia == true)
        assertTrue(dash?.isStreamableMedia == true)
    }

    @Test
    fun `falls back to extension and keeps images out of range media path`() {
        val audio = MediaTypeDetector.detect(byteArrayOf(1, 2, 3), "voice.MP3")
        val video = MediaTypeDetector.detect(byteArrayOf(1, 2, 3), "episode.m3u8")
        val png = MediaTypeDetector.detect(
            byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A),
            "cover.bin"
        )
        val unknown = MediaTypeDetector.detect(byteArrayOf(1, 2, 3), "blob.bin")

        assertEquals("audio/mpeg", audio?.mimeType)
        assertFalse(audio?.fromMagic == true)
        assertEquals("application/vnd.apple.mpegurl", video?.mimeType)
        assertEquals(MediaKind.IMAGE, png?.kind)
        assertFalse(png?.isStreamableMedia == true)
        assertNull(unknown)
    }

    @Test
    fun `range parser supports open ended suffix and rejects invalid ranges`() {
        assertEquals(MediaRangeResult.Full, MediaByteRange.parse(null, 100))
        assertEquals(
            MediaRangeResult.Partial(10, 19, 100),
            MediaByteRange.parse("bytes=10-19", 100)
        )
        assertEquals(
            MediaRangeResult.Partial(90, 99, 100),
            MediaByteRange.parse("bytes=-10", 100)
        )
        assertEquals(
            MediaRangeResult.Partial(50, 99, 100),
            MediaByteRange.parse("bytes=50-", 100)
        )
        assertEquals(
            MediaRangeResult.Partial(90, 99, 100),
            MediaByteRange.parse("bytes=90-500", 100)
        )
        assertInstanceOf(
            MediaRangeResult.Unsatisfiable::class.java,
            MediaByteRange.parse("bytes=100-", 100)
        )
        assertInstanceOf(
            MediaRangeResult.Unsatisfiable::class.java,
            MediaByteRange.parse("bytes=0-1,4-5", 100)
        )
        assertInstanceOf(
            MediaRangeResult.Unsatisfiable::class.java,
            MediaByteRange.parse("bytes=20-10", 100)
        )
    }
}
