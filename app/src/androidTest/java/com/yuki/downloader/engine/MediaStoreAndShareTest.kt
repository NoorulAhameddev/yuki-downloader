package com.yuki.downloader.engine

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import androidx.core.content.FileProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class MediaStoreAndShareTest {

    private val context: Context = ApplicationProvider.getApplicationContext()

    @Test
    fun fileProvider_returnsContentUriForDownloadsYukiDownloader() {
        @Suppress("DEPRECATION")
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val targetFile = File(File(downloadsDir, "Yuki Downloader"), "sample_video.mp4")

        val authority = "${context.packageName}.fileprovider"
        val uri = FileProvider.getUriForFile(context, authority, targetFile)

        assertEquals("content", uri.scheme)
        assertEquals(authority, uri.authority)
        assertTrue(
            "Expected FileProvider path to contain yuki_downloads segment, got: $uri",
            uri.path?.contains("yuki_downloads") == true
        )
    }

    @Test
    fun isUriAccessible_returnsFalseForInvalidOrNonExistentUris() {
        assertFalse(MediaStoreExporter.isUriAccessible(context, null))
        assertFalse(MediaStoreExporter.isUriAccessible(context, ""))
        assertFalse(MediaStoreExporter.isUriAccessible(context, "file:///sdcard/Download/test.mp4"))
        assertFalse(
            MediaStoreExporter.isUriAccessible(
                context,
                "content://${context.packageName}.fileprovider/yuki_downloads/does_not_exist_12345.mp4"
            )
        )
        assertFalse(
            MediaStoreExporter.isUriAccessible(
                context,
                "content://media/external/downloads/999999999"
            )
        )
    }

    @Test
    fun shareIntent_includesReadGrantFlagAndClipData() {
        val sampleUri = Uri.parse(
            "content://${context.packageName}.fileprovider/yuki_downloads/sample_video.mp4"
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, sampleUri)
            clipData = ClipData.newRawUri("Sample Video", sampleUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        assertEquals(Intent.ACTION_SEND, intent.action)
        assertEquals("video/mp4", intent.type)
        assertTrue((intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) != 0)
        assertNotNull(intent.clipData)
        assertEquals(1, intent.clipData!!.itemCount)
        assertEquals(sampleUri, intent.clipData!!.getItemAt(0).uri)
    }
}
