package com.yuki.downloader.data

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class YukiDatabaseMigrationTest {

    private lateinit var context: Context
    private lateinit var db: YukiDatabase
    private lateinit var dao: DownloadDao

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, YukiDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        dao = db.downloadDao()
    }

    @After
    fun tearDown() {
        db.close()
    }

    private fun sampleEntity(
        url: String = "https://www.youtube.com/watch?v=dQw4w9WgXcQ",
        format: DownloadFormat = DownloadFormat.MP4,
        formatSelector: String = "bestvideo[height<=720]+bestaudio/best",
        status: DownloadStatus = DownloadStatus.QUEUED
    ) = DownloadEntity(
        url = url,
        title = "Sample Video",
        uploader = "Uploader",
        thumbnailUrl = null,
        format = format,
        qualityLabel = "720p",
        formatSelector = formatSelector,
        audioBitrateKbps = null,
        status = status
    )

    @Test
    fun claimForRun_transitionsQueuedToRunningAndRejectsDoubleClaim() = runTest {
        val id = dao.insert(sampleEntity(status = DownloadStatus.QUEUED))

        val firstClaim = dao.claimForRun(id, "Starting")
        val secondClaim = dao.claimForRun(id, "Duplicate start")
        val row = dao.getById(id)

        assertEquals(1, firstClaim)
        assertEquals(0, secondClaim)
        assertNotNull(row)
        assertEquals(DownloadStatus.RUNNING, row!!.status)
        assertEquals("Starting", row.statusLine)
    }

    @Test
    fun markCanceledIfActive_cancelsQueuedAndRunningAndRejectsCompleted() = runTest {
        val queuedId = dao.insert(sampleEntity(status = DownloadStatus.QUEUED))
        val runningId = dao.insert(sampleEntity(status = DownloadStatus.RUNNING))
        val completedId = dao.insert(sampleEntity(status = DownloadStatus.COMPLETED))

        assertEquals(1, dao.markCanceledIfActive(queuedId))
        assertEquals(1, dao.markCanceledIfActive(runningId))
        assertEquals(0, dao.markCanceledIfActive(completedId))

        assertEquals(DownloadStatus.CANCELED, dao.getById(queuedId)?.status)
        assertEquals(DownloadStatus.CANCELED, dao.getById(runningId)?.status)
        assertEquals(DownloadStatus.COMPLETED, dao.getById(completedId)?.status)
    }

    @Test
    fun markCompletedIfRunning_rejectsCanceledToCompleted() = runTest {
        val id = dao.insert(sampleEntity(status = DownloadStatus.RUNNING))

        assertEquals(1, dao.markCanceledIfActive(id))
        val completedRows = dao.markCompletedIfRunning(
            id = id,
            outputUri = "content://media/external/downloads/42",
            displayPath = "Downloads/Yuki Downloader/sample.mp4",
            mimeType = "video/mp4",
            fileSizeBytes = 1024L
        )
        val row = dao.getById(id)

        assertEquals(0, completedRows)
        assertNotNull(row)
        assertEquals(DownloadStatus.CANCELED, row!!.status)
        assertNull(row.outputUri)
        assertNull(row.displayPath)
        assertNull(row.fileSizeBytes)
    }

    @Test
    fun requeueIfRetryable_clearsStaleFieldsAndRejectsRunning() = runTest {
        val failedId = dao.insert(
            sampleEntity(status = DownloadStatus.FAILED).copy(
                progress = 64.5f,
                etaSeconds = 12L,
                statusLine = "Failed",
                logTail = "ERROR: network timeout",
                outputUri = "content://media/external/downloads/99",
                displayPath = "Downloads/Yuki Downloader/stale.mp4",
                mimeType = "video/mp4",
                fileSizeBytes = 4096L,
                errorMessage = "Network error",
                completedAt = 123456789L
            )
        )
        val runningId = dao.insert(sampleEntity(status = DownloadStatus.RUNNING))

        assertEquals(1, dao.requeueIfRetryable(failedId))
        assertEquals(0, dao.requeueIfRetryable(runningId))

        val requeued = dao.getById(failedId)!!
        assertEquals(DownloadStatus.QUEUED, requeued.status)
        assertEquals(0f, requeued.progress, 0.001f)
        assertEquals(-1L, requeued.etaSeconds)
        assertEquals("Queued", requeued.statusLine)
        assertEquals("", requeued.logTail)
        assertNull(requeued.outputUri)
        assertNull(requeued.displayPath)
        assertNull(requeued.mimeType)
        assertNull(requeued.fileSizeBytes)
        assertNull(requeued.errorMessage)
        assertNull(requeued.completedAt)
    }

    @Test
    fun existsActiveDuplicate_matchesOnlyQueuedOrRunningSameSelection() = runTest {
        val url = "https://www.youtube.com/watch?v=abc123def45"
        val selector = "bestaudio[ext=m4a]"

        dao.insert(
            sampleEntity(
                url = url,
                format = DownloadFormat.MP3,
                formatSelector = selector,
                status = DownloadStatus.COMPLETED
            )
        )
        assertFalse(dao.existsActiveDuplicate(url, DownloadFormat.MP3, selector))

        val activeId = dao.insert(
            sampleEntity(
                url = url,
                format = DownloadFormat.MP3,
                formatSelector = selector,
                status = DownloadStatus.QUEUED
            )
        )
        assertTrue(dao.existsActiveDuplicate(url, DownloadFormat.MP3, selector))
        assertFalse(dao.existsActiveDuplicate(url, DownloadFormat.MP4, selector))

        dao.claimForRun(activeId, "Downloading")
        assertTrue(dao.existsActiveDuplicate(url, DownloadFormat.MP3, selector))

        dao.markCanceledIfActive(activeId)
        assertFalse(dao.existsActiveDuplicate(url, DownloadFormat.MP3, selector))
    }

    @Test
    fun migration1To2_createsStatusIndexWithoutLosingRows() {
        val dbName = "yuki_migration_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `downloads` (
                                `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                                `url` TEXT NOT NULL,
                                `title` TEXT NOT NULL,
                                `uploader` TEXT,
                                `thumbnailUrl` TEXT,
                                `format` TEXT NOT NULL,
                                `qualityLabel` TEXT NOT NULL,
                                `formatSelector` TEXT NOT NULL,
                                `audioBitrateKbps` INTEGER,
                                `status` TEXT NOT NULL,
                                `progress` REAL NOT NULL,
                                `etaSeconds` INTEGER NOT NULL,
                                `statusLine` TEXT NOT NULL,
                                `logTail` TEXT NOT NULL,
                                `outputUri` TEXT,
                                `displayPath` TEXT,
                                `mimeType` TEXT,
                                `fileSizeBytes` INTEGER,
                                `errorMessage` TEXT,
                                `createdAt` INTEGER NOT NULL,
                                `completedAt` INTEGER
                            )
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build()
        )

        try {
            val writable = helper.writableDatabase
            writable.execSQL(
                """
                INSERT INTO `downloads` (
                    `url`, `title`, `format`, `qualityLabel`, `formatSelector`,
                    `status`, `progress`, `etaSeconds`, `statusLine`, `logTail`, `createdAt`
                ) VALUES (
                    'https://www.youtube.com/watch?v=test1234567',
                    'Existing v1 Row',
                    'MP4',
                    '1080p',
                    'bestvideo+bestaudio',
                    'COMPLETED',
                    100.0,
                    0,
                    'Saved',
                    '',
                    1700000000000
                )
                """.trimIndent()
            )

            YukiDatabase.MIGRATION_1_2.migrate(writable)

            writable.query(
                "SELECT name FROM sqlite_master WHERE type = 'index' AND name = 'index_downloads_status'"
            ).use { cursor ->
                assertTrue("index_downloads_status should exist after MIGRATION_1_2", cursor.moveToFirst())
            }

            writable.query("SELECT title, status, qualityLabel FROM downloads").use { cursor ->
                assertTrue("Existing v1 row should survive MIGRATION_1_2", cursor.moveToFirst())
                assertEquals("Existing v1 Row", cursor.getString(0))
                assertEquals("COMPLETED", cursor.getString(1))
                assertEquals("1080p", cursor.getString(2))
            }
        } finally {
            helper.close()
            SQLiteDatabase.deleteDatabase(context.getDatabasePath(dbName))
        }
    }
}
