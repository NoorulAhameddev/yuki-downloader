package com.yuki.downloader.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class MediaStoreExporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun resolveUniqueFile_returnsDesiredNameWhenNoConflict() {
        val dir = tempFolder.newFolder("downloads")
        val resolved = MediaStoreExporter.resolveUniqueFile(dir, "video.mp4")
        assertEquals("video.mp4", resolved.name)
        assertEquals(dir, resolved.parentFile)
    }

    @Test
    fun resolveUniqueFile_appendsSuffixOnSingleConflict() {
        val dir = tempFolder.newFolder("downloads")
        File(dir, "video.mp4").createNewFile()

        val resolved = MediaStoreExporter.resolveUniqueFile(dir, "video.mp4")
        assertEquals("video (1).mp4", resolved.name)
    }

    @Test
    fun resolveUniqueFile_incrementsSuffixAcrossMultipleConflicts() {
        val dir = tempFolder.newFolder("downloads")
        File(dir, "track.mp3").createNewFile()
        File(dir, "track (1).mp3").createNewFile()
        File(dir, "track (2).mp3").createNewFile()

        val resolved = MediaStoreExporter.resolveUniqueFile(dir, "track.mp3")
        assertEquals("track (3).mp3", resolved.name)
    }

    @Test
    fun resolveUniqueFile_handlesExtensionlessFile() {
        val dir = tempFolder.newFolder("downloads")
        File(dir, "mediafile").createNewFile()

        val resolved = MediaStoreExporter.resolveUniqueFile(dir, "mediafile")
        assertEquals("mediafile (1)", resolved.name)
    }

    @Test
    fun resolveUniqueFile_handlesDotfileWithoutExtension() {
        val dir = tempFolder.newFolder("downloads")
        File(dir, ".hidden").createNewFile()

        val resolved = MediaStoreExporter.resolveUniqueFile(dir, ".hidden")
        assertEquals(".hidden (1)", resolved.name)
    }

    @Test
    fun resolveMimeType_mapsKnownMediaExtensions() {
        assertEquals("video/mp4", MediaStoreExporter.resolveMimeType("mp4"))
        assertEquals("video/x-matroska", MediaStoreExporter.resolveMimeType("mkv"))
        assertEquals("video/webm", MediaStoreExporter.resolveMimeType("webm"))
        assertEquals("audio/mpeg", MediaStoreExporter.resolveMimeType("mp3"))
        assertEquals("audio/mp4", MediaStoreExporter.resolveMimeType("m4a"))
        assertEquals("audio/opus", MediaStoreExporter.resolveMimeType("opus"))
        assertEquals("audio/ogg", MediaStoreExporter.resolveMimeType("ogg"))
    }

    @Test
    fun resolveMimeType_normalizesCaseAndLeadingDot() {
        assertEquals("video/mp4", MediaStoreExporter.resolveMimeType(".MP4"))
        assertEquals("audio/mpeg", MediaStoreExporter.resolveMimeType("  .Mp3 "))
    }

    @Test
    fun resolveMimeType_returnsOctetStreamForUnknownExtension() {
        assertEquals("application/octet-stream", MediaStoreExporter.resolveMimeType("unknownext123"))
        assertEquals("application/octet-stream", MediaStoreExporter.resolveMimeType(""))
    }

    @Test
    fun isSupportedContentUriString_acceptsOnlyContentUris() {
        assertTrue(MediaStoreExporter.isSupportedContentUriString("content://media/external/downloads/42"))
        assertTrue(MediaStoreExporter.isSupportedContentUriString("CONTENT://com.yuki.downloader.fileprovider/yuki_downloads/a.mp4"))
        assertFalse(MediaStoreExporter.isSupportedContentUriString("file:///storage/emulated/0/Download/a.mp4"))
        assertFalse(MediaStoreExporter.isSupportedContentUriString("https://example.com/a.mp4"))
        assertFalse(MediaStoreExporter.isSupportedContentUriString(""))
        assertFalse(MediaStoreExporter.isSupportedContentUriString("   "))
        assertFalse(MediaStoreExporter.isSupportedContentUriString(null))
    }
}
