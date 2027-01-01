package com.yuki.downloader.data

import org.junit.Assert.assertEquals
import org.junit.Test

class YukiTypeConvertersTest {

    private val converters = YukiTypeConverters()

    @Test
    fun format_roundTripsAllKnownValues() {
        for (format in DownloadFormat.entries) {
            val encoded = converters.fromFormat(format)
            assertEquals(format, converters.toFormat(encoded))
        }
    }

    @Test
    fun format_unknownValueFallsBackToMp4() {
        assertEquals(DownloadFormat.MP4, converters.toFormat("LEGACY_WEBM"))
        assertEquals(DownloadFormat.MP4, converters.toFormat(""))
    }

    @Test
    fun status_roundTripsAllKnownValues() {
        for (status in DownloadStatus.entries) {
            val encoded = converters.fromStatus(status)
            assertEquals(status, converters.toStatus(encoded))
        }
    }

    @Test
    fun status_unknownValueFallsBackToFailed() {
        assertEquals(DownloadStatus.FAILED, converters.toStatus("REMOVED_STATUS"))
        assertEquals(DownloadStatus.FAILED, converters.toStatus(""))
    }
}
