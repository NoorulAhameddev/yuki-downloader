package com.yuki.downloader.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileInputStream

data class ExportedMedia(
    val uri: Uri,
    val displayPath: String,
    val mimeType: String,
    val sizeBytes: Long
)

object MediaStoreExporter {
    private const val SUBFOLDER = "Yuki Downloader"

    fun exportToDownloads(context: Context, sourceFile: File): ExportedMedia {
        require(sourceFile.exists() && sourceFile.isFile) {
            "Downloaded file missing: ${sourceFile.name}"
        }

        val extension = sourceFile.extension.lowercase()
        val mimeType = resolveMimeType(extension)
        val safeName = FormatParser.sanitizeFileName(sourceFile.nameWithoutExtension) +
            if (extension.isNotBlank()) ".$extension" else ""
        val sizeBytes = sourceFile.length()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }

            val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
            val uri = resolver.insert(collection, values)
                ?: error("Failed to create MediaStore entry for $safeName")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(sourceFile).use { input ->
                        input.copyTo(out, bufferSize = 64 * 1024)
                    }
                } ?: error("Failed to open output stream for $uri")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Downloads.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)

                return ExportedMedia(
                    uri = uri,
                    displayPath = "Downloads/$SUBFOLDER/$safeName",
                    mimeType = mimeType,
                    sizeBytes = sizeBytes
                )
            } catch (t: Throwable) {
                resolver.delete(uri, null, null)
                throw t
            }
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val targetDir = File(downloadsDir, SUBFOLDER).apply { mkdirs() }
            var targetFile = File(targetDir, safeName)
            var suffix = 1
            while (targetFile.exists()) {
                val base = FormatParser.sanitizeFileName(sourceFile.nameWithoutExtension)
                val extPart = if (extension.isNotBlank()) ".$extension" else ""
                targetFile = File(targetDir, "$base ($suffix)$extPart")
                suffix++
            }
            sourceFile.copyTo(targetFile, overwrite = false)
            return ExportedMedia(
                uri = Uri.fromFile(targetFile),
                displayPath = "Downloads/$SUBFOLDER/${targetFile.name}",
                mimeType = mimeType,
                sizeBytes = targetFile.length()
            )
        }
    }

    private fun resolveMimeType(ext: String): String {
        return when (ext) {
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "opus" -> "audio/opus"
            "ogg" -> "audio/ogg"
            else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "application/octet-stream"
        }
    }
}
