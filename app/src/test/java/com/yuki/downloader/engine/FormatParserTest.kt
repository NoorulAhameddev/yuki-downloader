package com.yuki.downloader.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormatParserTest {

    @Test
    fun extractFirstUrl_extractsCleanUrlFromSharedText() {
        val raw = "Check out this video https://www.youtube.com/watch?v=dQw4w9WgXcQ&si=abc123."
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ&si=abc123",
            FormatParser.extractFirstUrl(raw)
        )
        assertNull(FormatParser.extractFirstUrl("no link here"))
    }

    @Test
    fun parseSingleJson_parsesSingleVideoFormatsAndSizes() {
        val json = """
            {
              "id": "abc123",
              "title": "Test Video: 4K/Demo",
              "uploader": "YukiChannel",
              "duration": 125,
              "extractor_key": "Youtube",
              "webpage_url": "https://www.youtube.com/watch?v=abc123",
              "thumbnail": "https://img.example.com/thumb.jpg",
              "formats": [
                {"format_id": "140", "ext": "m4a", "vcodec": "none", "acodec": "mp4a.40.2", "filesize": 2000000},
                {"format_id": "137", "ext": "mp4", "vcodec": "avc1", "acodec": "none", "height": 1080, "fps": 60, "filesize": 20000000},
                {"format_id": "248", "ext": "webm", "vcodec": "vp9", "acodec": "none", "height": 1080, "fps": 30, "filesize": 18000000},
                {"format_id": "136", "ext": "mp4", "vcodec": "avc1", "acodec": "none", "height": 720, "fps": 30, "filesize": 10000000},
                {"format_id": "18", "ext": "mp4", "vcodec": "avc1", "acodec": "mp4a.40.2", "height": 360, "fps": 30, "filesize": 5000000}
              ]
            }
        """.trimIndent()

        val media = FormatParser.parseSingleJson(json, "https://youtu.be/abc123")
        assertFalse(media.isPlaylist)
        assertEquals("Test Video: 4K/Demo", media.title)
        assertEquals("YukiChannel", media.uploader)
        assertEquals(125L, media.durationSeconds)
        assertEquals("Youtube", media.extractorName)

        // 1080p, 720p, 360p
        assertEquals(3, media.mp4Options.size)
        val hd1080 = media.mp4Options.first()
        assertEquals("1080p 60fps", hd1080.label)
        assertEquals(22000000L, hd1080.estimatedBytes)

        assertEquals(3, media.mp3Options.size)
        assertEquals(2000000L, media.mp3Options.first().estimatedBytes)
        assertTrue(media.originalOptions.any { it.formatSelector == "bestvideo+bestaudio/best" })
    }

    @Test
    fun parseSingleJson_parsesPlaylistEntries() {
        val json = """
            {
              "_type": "playlist",
              "title": "My Study Mix",
              "uploader": "Creator",
              "extractor_key": "YoutubeTab",
              "webpage_url": "https://www.youtube.com/playlist?list=PL123",
              "entries": [
                {"id": "vid1", "title": "First Track", "duration": 210},
                {"id": "vid2", "title": "Second Track", "url": "https://www.youtube.com/watch?v=vid2", "duration": 180}
              ]
            }
        """.trimIndent()

        val media = FormatParser.parseSingleJson(json, "https://www.youtube.com/playlist?list=PL123")
        assertTrue(media.isPlaylist)
        assertEquals("My Study Mix", media.title)
        assertEquals(2, media.playlistEntries.size)
        assertEquals("https://www.youtube.com/watch?v=vid1", media.playlistEntries[0].url)
        assertEquals("https://www.youtube.com/watch?v=vid2", media.playlistEntries[1].url)
        assertNotNull(media.mp4Options.firstOrNull())
    }

    @Test
    fun sanitizeFileName_replacesIllegalPathCharacters() {
        assertEquals("Hello_ World_ 2026", FormatParser.sanitizeFileName("Hello: World?   2026"))
    }
}
