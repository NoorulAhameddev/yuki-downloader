package com.yuki.downloader.engine

import com.yuki.downloader.data.DownloadEntity
import com.yuki.downloader.data.DownloadFormat
import com.yuki.downloader.data.YukiSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.nio.file.Files

class YukiEngineArgsTest {

    private fun sampleItem(
        format: DownloadFormat,
        selector: String = "best",
        audioBitrateKbps: Int? = null
    ) = DownloadEntity(
        id = 42L,
        url = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        title = "Sample Video",
        uploader = "Author",
        thumbnailUrl = null,
        format = format,
        qualityLabel = "test",
        formatSelector = selector,
        audioBitrateKbps = audioBitrateKbps
    )

    @Test
    fun buildDownloadArgs_mp3UsesExplicitBitrateTargets() {
        val workDir = Files.createTempDirectory("yuki_args_mp3").toFile()
        try {
            val sentinel = File(workDir, ".yuki_output_path_test.txt")
            val settings = YukiSettings(embedMetadata = true, sponsorBlockEnabled = true)

            for ((kbps, expected) in listOf(320 to "320K", 192 to "192K", 128 to "128K", null to "192K")) {
                val args = YukiEngine.buildDownloadArgs(
                    sampleItem(DownloadFormat.MP3, "bestaudio/best", kbps),
                    settings,
                    workDir,
                    sentinel
                )
                assertTrue(args.contains("--audio-quality" to expected))
                assertTrue(args.contains("--audio-format" to "mp3"))
                assertTrue(args.contains("--embed-metadata" to null))
                assertTrue(args.contains("--embed-thumbnail" to null))
                assertTrue(args.contains("--sponsorblock-remove" to "sponsor,selfpromo"))
                assertTrue(args.contains("--socket-timeout" to "30"))
                assertTrue(args.contains("--print-to-file" to "after_move:filepath"))
                assertTrue(args.contains(sentinel.absolutePath to null))
            }
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun buildDownloadArgs_mp4IncludesRemuxAndThumbnailWhenEmbedMetadataEnabled() {
        val workDir = Files.createTempDirectory("yuki_args_mp4").toFile()
        try {
            val sentinel = File(workDir, ".yuki_output_path_test.txt")
            val withMeta = YukiEngine.buildDownloadArgs(
                sampleItem(DownloadFormat.MP4, "bestvideo[ext=mp4]+bestaudio[ext=m4a]/best"),
                YukiSettings(embedMetadata = true, sponsorBlockEnabled = false),
                workDir,
                sentinel
            )
            assertTrue(withMeta.contains("--merge-output-format" to "mp4"))
            assertTrue(withMeta.contains("--remux-video" to "mp4"))
            assertTrue(withMeta.contains("--embed-metadata" to null))
            assertTrue(withMeta.contains("--embed-thumbnail" to null))
            assertFalse(withMeta.any { it.first == "--sponsorblock-remove" })
            assertTrue(withMeta.contains("--socket-timeout" to "30"))
            assertTrue(withMeta.contains("--print-to-file" to "after_move:filepath"))

            val withoutMeta = YukiEngine.buildDownloadArgs(
                sampleItem(DownloadFormat.MP4, "best"),
                YukiSettings(embedMetadata = false),
                workDir,
                sentinel
            )
            assertFalse(withoutMeta.any { it.first == "--embed-metadata" })
            assertFalse(withoutMeta.any { it.first == "--embed-thumbnail" })
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun parseExtraArgs_handlesSingleQuotesDoubleQuotesAndEscapes() {
        val parsed = YukiEngine.parseExtraArgs("""--sub-langs "en,es" --output 'my file.mp4' --note hello\ world --escaped "a\"b" """)
        assertEquals(
            listOf("--sub-langs", "en,es", "--output", "my file.mp4", "--note", "hello world", "--escaped", "a\"b"),
            parsed
        )
        assertTrue(YukiEngine.parseExtraArgs("   ").isEmpty())
    }

    @Test
    fun buildDownloadArgs_rejectsDangerousCustomYtDlpFlags() {
        val workDir = Files.createTempDirectory("yuki_args_deny").toFile()
        try {
            val sentinel = File(workDir, ".yuki_output_path_deny.txt")
            val blockedSamples = listOf(
                "--exec whoami",
                "--exec=id",
                "--config-location /tmp/evil.conf",
                "--batch-file /tmp/urls.txt",
                "-a /tmp/urls.txt",
                "--output /tmp/escape.mp4",
                "-o /tmp/escape.mp4",
                "--cookies-from-browser chrome",
                "--netrc-cmd cat"
            )
            for (raw in blockedSamples) {
                try {
                    YukiEngine.buildDownloadArgs(
                        sampleItem(DownloadFormat.MP4, "best"),
                        YukiSettings(customArgs = raw),
                        workDir,
                        sentinel
                    )
                    fail("Expected IllegalArgumentException for dangerous custom arg: $raw")
                } catch (e: IllegalArgumentException) {
                    assertTrue(e.message.orEmpty().contains("Blocked unsafe custom yt-dlp option"))
                }
            }

            // Safe options remain permitted
            val safe = YukiEngine.buildDownloadArgs(
                sampleItem(DownloadFormat.MP4, "best"),
                YukiSettings(customArgs = "--sub-langs en,es --write-subs"),
                workDir,
                sentinel
            )
            assertTrue(safe.contains("--sub-langs" to null))
            assertTrue(safe.contains("en,es" to null))
            assertTrue(safe.contains("--write-subs" to null))
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun resolveOutputFile_prefersSentinelPathOverLargerDecoyFile() {
        val workDir = Files.createTempDirectory("yuki_resolve").toFile()
        try {
            val decoy = File(workDir, "older_huge.mp4").apply { writeBytes(ByteArray(4096)) }
            val actual = File(workDir, "final_output.mp4").apply { writeBytes(ByteArray(64)) }
            val sentinel = File(workDir, ".yuki_output_path_1.txt").apply {
                writeText("${decoy.absolutePath}\n${actual.absolutePath}\n\n")
            }

            val resolved = YukiEngine.resolveOutputFile(sentinel, DownloadFormat.MP4)
            assertEquals(actual.canonicalPath, resolved.canonicalPath)
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun resolveOutputFile_rejectsWrongContainerExtensionForMp4AndMp3() {
        val workDir = Files.createTempDirectory("yuki_ext_check").toFile()
        try {
            val webm = File(workDir, "video.webm").apply { writeBytes(ByteArray(128)) }
            val sentinel = File(workDir, ".yuki_output_path_2.txt").apply {
                writeText(webm.absolutePath)
            }

            try {
                YukiEngine.resolveOutputFile(sentinel, DownloadFormat.MP4)
                fail("Expected IllegalStateException for .webm output when MP4 was requested")
            } catch (e: IllegalStateException) {
                assertTrue(e.message.orEmpty().contains(".webm"))
                assertTrue(e.message.orEmpty().contains(".mp4"))
            }

            try {
                YukiEngine.resolveOutputFile(sentinel, DownloadFormat.MP3)
                fail("Expected IllegalStateException for .webm output when MP3 was requested")
            } catch (e: IllegalStateException) {
                assertTrue(e.message.orEmpty().contains(".webm"))
                assertTrue(e.message.orEmpty().contains(".mp3"))
            }

            // Original format accepts any existing container.
            val original = YukiEngine.resolveOutputFile(sentinel, DownloadFormat.ORIGINAL)
            assertEquals(webm.canonicalPath, original.canonicalPath)
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun buildDownloadArgs_escapesPercentInTitleWithoutCorruptingExtTemplate() {
        val workDir = Files.createTempDirectory("yuki_args_pct").toFile()
        try {
            val sentinel = File(workDir, ".yuki_output_path_pct.txt")
            val trickyItem = sampleItem(DownloadFormat.MP4, "best").copy(
                title = "100% %(uploader)s mix"
            )
            val args = YukiEngine.buildDownloadArgs(
                trickyItem,
                YukiSettings(),
                workDir,
                sentinel
            )
            val outputTemplate = args.firstOrNull { it.first == "-o" }?.second
            assertEquals(
                File(workDir, "100%% %%(uploader)s mix.%(ext)s").absolutePath,
                outputTemplate
            )
        } finally {
            workDir.deleteRecursively()
        }
    }

    @Test
    fun resolveOutputFile_rejectsFileOutsideWorkDir() {
        val parentDir = Files.createTempDirectory("yuki_contain_parent").toFile()
        try {
            val workDir = File(parentDir, "work").apply { mkdirs() }
            val siblingPrefixDir = File(parentDir, "work_other").apply { mkdirs() }
            val insideFile = File(workDir, "inside.mp4").apply { writeBytes(ByteArray(32)) }
            val outsideFile = File(siblingPrefixDir, "outside.mp4").apply { writeBytes(ByteArray(32)) }
            val sentinel = File(workDir, ".yuki_output_path_contain.txt")

            sentinel.writeText(insideFile.absolutePath)
            val resolved = YukiEngine.resolveOutputFile(sentinel, DownloadFormat.MP4, workDir)
            assertEquals(insideFile.canonicalPath, resolved.canonicalPath)

            sentinel.writeText(outsideFile.absolutePath)
            try {
                YukiEngine.resolveOutputFile(sentinel, DownloadFormat.MP4, workDir)
                fail("Expected IllegalStateException for output file outside workDir")
            } catch (e: IllegalStateException) {
                assertTrue(e.message.orEmpty().contains("outside the download directory"))
            }
        } finally {
            parentDir.deleteRecursively()
        }
    }
}
