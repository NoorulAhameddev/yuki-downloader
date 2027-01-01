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
        assertEquals(5000000L, media.mp3Options[0].estimatedBytes) // 320 kbps * 125s
        assertEquals(3000000L, media.mp3Options[1].estimatedBytes) // 192 kbps * 125s
        assertEquals(2000000L, media.mp3Options[2].estimatedBytes) // 128 kbps * 125s
        val origBest = media.originalOptions.firstOrNull { it.formatSelector == "bestvideo+bestaudio/best" }
        assertNotNull(origBest)
        assertEquals(22000000L, origBest?.estimatedBytes)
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
    fun normalizePlaylistEntryUrl_handlesBareIdsRelativePathsAndNonYouTube() {
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            FormatParser.normalizePlaylistEntryUrl("dQw4w9WgXcQ", "dQw4w9WgXcQ", "YoutubeTab")
        )
        assertEquals(
            "https://www.youtube.com/watch?v=abc123def45",
            FormatParser.normalizePlaylistEntryUrl("/watch?v=abc123def45", null, "Youtube")
        )
        assertEquals(
            "https://www.youtube.com/shorts/xyz789uvw12",
            FormatParser.normalizePlaylistEntryUrl("/shorts/xyz789uvw12", null, "Youtube")
        )
        assertEquals(
            "https://vimeo.com/123456",
            FormatParser.normalizePlaylistEntryUrl("https://vimeo.com/123456", "123456", "Vimeo")
        )
        assertNull(FormatParser.normalizePlaylistEntryUrl("123456", "123456", "Vimeo"))
        assertNull(FormatParser.normalizePlaylistEntryUrl(null, null, "Youtube"))
    }

    @Test
    fun normalizePlaylistEntryUrl_rejectsMalformedYouTubeIds() {
        assertNull(FormatParser.normalizePlaylistEntryUrl(null, "abc def", "Youtube"))
        assertNull(FormatParser.normalizePlaylistEntryUrl(null, "../evil", "Youtube"))
        assertNull(FormatParser.normalizePlaylistEntryUrl(null, "abc&list=PL123", "Youtube"))
        assertNull(FormatParser.normalizePlaylistEntryUrl(null, "abc?foo=bar", "Youtube"))
        assertNull(FormatParser.normalizePlaylistEntryUrl(null, "abc#frag", "Youtube"))
        assertNull(FormatParser.normalizePlaylistEntryUrl(null, "   ", "Youtube"))
        assertEquals(
            "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
            FormatParser.normalizePlaylistEntryUrl(null, "dQw4w9WgXcQ", "Youtube")
        )
    }

    @Test
    fun parseSingleJson_prefersM4aAudioAndUsesTbrDurationFallback() {
        val json = """
            {
              "id": "tbr1",
              "title": "TBR Fallback Demo",
              "duration": 100,
              "extractor_key": "Youtube",
              "formats": [
                {"format_id": "251", "ext": "webm", "vcodec": "none", "acodec": "opus", "filesize": 9000000},
                {"format_id": "140", "ext": "m4a", "vcodec": "none", "acodec": "mp4a.40.2", "filesize": 1600000},
                {"format_id": "137", "ext": "mp4", "vcodec": "avc1", "acodec": "none", "height": 1080, "fps": 30, "tbr": 800.0}
              ]
            }
        """.trimIndent()

        val media = FormatParser.parseSingleJson(json, "https://www.youtube.com/watch?v=tbr1")
        // Video: 800 kbps * 1000 / 8 * 100s = 10,000,000 bytes; m4a audio = 1,600,000 bytes (not 9MB opus)
        assertEquals(11600000L, media.mp4Options.first().estimatedBytes)
        // Original uses best video (10,000,000) + best audio (9,000,000)
        assertEquals(19000000L, media.originalOptions.first().estimatedBytes)
        // MP3 estimates strictly decrease by bitrate
        val mp3Sizes = media.mp3Options.mapNotNull { it.estimatedBytes }
        assertEquals(3, mp3Sizes.size)
        assertTrue(mp3Sizes[0] > mp3Sizes[1] && mp3Sizes[1] > mp3Sizes[2])
    }

    @Test
    fun sanitizeFileName_replacesIllegalPathCharacters() {
        assertEquals("Hello_ World_ 2026", FormatParser.sanitizeFileName("Hello: World?   2026"))
    }

    @Test
    fun sanitizeFileName_stripsTrailingDotsControlCharsAndEmptyStems() {
        assertEquals("my_video", FormatParser.sanitizeFileName("my_video..."))
        assertEquals("cleanname", FormatParser.sanitizeFileName("clean\u0000\u0007name\n"))
        assertEquals("yuki_media", FormatParser.sanitizeFileName("..."))
        assertEquals("yuki_media", FormatParser.sanitizeFileName("   "))
        assertEquals("yuki_media", FormatParser.sanitizeFileName(""))
    }
}
