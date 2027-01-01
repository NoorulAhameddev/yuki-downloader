package com.yuki.downloader.engine

import android.Manifest
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.annotation.RequiresApi
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException

data class ExportedMedia(
    val uri: Uri,
    val displayPath: String,
    val mimeType: String,
    val sizeBytes: Long
)

object MediaStoreExporter {
    private const val SUBFOLDER = "Yuki Downloader"
    private const val COPY_BUFFER_SIZE = 64 * 1024

    fun exportToDownloads(context: Context, sourceFile: File): ExportedMedia {
        require(sourceFile.exists() && sourceFile.isFile) {
            "Downloaded file missing: ${sourceFile.name}"
        }

        val sizeBytes = sourceFile.length()
        if (sizeBytes <= 0L) {
            throw IOException("Downloaded file is empty: ${sourceFile.name}")
        }

        val extension = sourceFile.extension.lowercase()
        val mimeType = resolveMimeType(extension)
        val safeName = FormatParser.sanitizeFileName(sourceFile.nameWithoutExtension) +
            if (extension.isNotBlank()) ".$extension" else ""

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            exportWithMediaStore(context.contentResolver, sourceFile, safeName, mimeType, sizeBytes)
        } else {
            exportLegacyWithFileProvider(context, sourceFile, safeName, mimeType, sizeBytes)
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun exportWithMediaStore(
        resolver: ContentResolver,
        sourceFile: File,
        safeName: String,
        mimeType: String,
        sizeBytes: Long
    ): ExportedMedia {
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, safeName)
            put(MediaStore.Downloads.MIME_TYPE, mimeType)
            put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/$SUBFOLDER")
            put(MediaStore.Downloads.IS_PENDING, 1)
        }

        val collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val uri = resolver.insert(collection, values)
            ?: throw IOException("Failed to create MediaStore entry for $safeName")

        try {
            val copiedBytes = resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(sourceFile).use { input ->
                    input.copyTo(out, bufferSize = COPY_BUFFER_SIZE)
                }
            } ?: throw IOException("Failed to open output stream for $uri")

            if (copiedBytes <= 0L || copiedBytes != sizeBytes) {
                throw IOException(
                    "Incomplete export for $safeName: copied $copiedBytes of $sizeBytes bytes"
                )
            }

            val doneValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            val updatedRows = resolver.update(uri, doneValues, null, null)
            if (updatedRows <= 0) {
                throw IOException("Failed to finalize MediaStore entry for $safeName")
            }

            val actualName = queryDisplayName(resolver, uri) ?: safeName
            return ExportedMedia(
                uri = uri,
                displayPath = "Downloads/$SUBFOLDER/$actualName",
                mimeType = mimeType,
                sizeBytes = copiedBytes
            )
        } catch (t: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw t
        }
    }

    private fun exportLegacyWithFileProvider(
        context: Context,
        sourceFile: File,
        safeName: String,
        mimeType: String,
        sizeBytes: Long
    ): ExportedMedia {
        val hasPermission = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.WRITE_EXTERNAL_STORAGE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPermission) {
            throw SecurityException(
                "Storage permission is required to save downloads on Android 8–9."
            )
        }

        @Suppress("DEPRECATION")
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        val targetDir = File(downloadsDir, SUBFOLDER)
        if (!targetDir.mkdirs() && !targetDir.isDirectory) {
            throw IOException("Failed to create downloads directory: ${targetDir.absolutePath}")
        }

        val targetFile = resolveUniqueFile(targetDir, safeName)
        var copySucceeded = false
        try {
            val copiedBytes = FileInputStream(sourceFile).use { input ->
                FileOutputStream(targetFile).use { output ->
                    input.copyTo(output, bufferSize = COPY_BUFFER_SIZE)
                }
            }
            if (copiedBytes <= 0L || copiedBytes != sizeBytes || targetFile.length() != sizeBytes) {
                throw IOException(
                    "Incomplete export for ${targetFile.name}: copied $copiedBytes of $sizeBytes bytes"
                )
            }
            copySucceeded = true

            MediaScannerConnection.scanFile(
                context,
                arrayOf(targetFile.absolutePath),
                arrayOf(mimeType),
                null
            )

            val contentUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                targetFile
            )
            return ExportedMedia(
                uri = contentUri,
                displayPath = "Downloads/$SUBFOLDER/${targetFile.name}",
                mimeType = mimeType,
                sizeBytes = copiedBytes
            )
        } finally {
            if (!copySucceeded) {
                runCatching { targetFile.delete() }
            }
        }
    }

    @RequiresApi(Build.VERSION_CODES.Q)
    private fun queryDisplayName(resolver: ContentResolver, uri: Uri): String? {
        return runCatching {
            resolver.query(
                uri,
                arrayOf(MediaStore.Downloads.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(MediaStore.Downloads.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx)?.takeIf { it.isNotBlank() } else null
                } else {
                    null
                }
            }
        }.getOrNull()
    }

    fun isUriAccessible(context: Context, uriString: String?): Boolean {
        if (!isSupportedContentUriString(uriString)) return false
        return runCatching {
            val uri = Uri.parse(uriString!!.trim())
            context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        }.getOrDefault(false)
    }

    internal fun isSupportedContentUriString(uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        return uriString.trim().startsWith("content://", ignoreCase = true)
    }

    internal fun resolveUniqueFile(dir: File, desiredName: String): File {
        val candidate = File(dir, desiredName)
        if (!candidate.exists()) return candidate

        val dotIndex = desiredName.lastIndexOf('.')
        val (stem, ext) = if (dotIndex > 0) {
            desiredName.substring(0, dotIndex) to desiredName.substring(dotIndex)
        } else {
            desiredName to ""
        }

        var suffix = 1
        while (true) {
            val next = File(dir, "$stem ($suffix)$ext")
            if (!next.exists()) return next
            suffix++
        }
    }

    internal fun resolveMimeType(extension: String): String {
        val normalized = extension.trim().trimStart('.').lowercase()
        return when (normalized) {
            "mp4" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            "opus" -> "audio/opus"
            "ogg" -> "audio/ogg"
            else -> runCatching {
                MimeTypeMap.getSingleton()?.getMimeTypeFromExtension(normalized)
            }.getOrNull() ?: "application/octet-stream"
        }
    }
}
