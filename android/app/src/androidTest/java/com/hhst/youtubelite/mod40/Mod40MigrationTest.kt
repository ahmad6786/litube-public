package com.hhst.youtubelite.mod40

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.hhst.youtubelite.downloader.data.DownloaderDatabase
import com.hhst.youtubelite.downloader.data.TaskEntity
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/**
 * mod.40: the avatar column is added by an additive migration, never by
 * dropping the table. These two tests are the ones that would have caught a
 * destructive upgrade:
 *  - a database written by mod.39 (schema 4) opens under mod.40 with every
 *    row still there and a null avatar;
 *  - a task written under mod.40 keeps its avatar after a reopen.
 */
@RunWith(AndroidJUnit4::class)
class Mod40MigrationTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dbName = "mod40-migration-test.db"

    @After
    fun cleanUp() {
        context.deleteDatabase(dbName)
    }

    @Test
    fun preMod40DatabaseKeepsItsRowsAndGetsANullAvatar() {
        context.deleteDatabase(dbName)
        // 1. A phone that has been downloading since before mod.40.
        val legacy = Room.databaseBuilder(context, LegacyDownloaderDatabase::class.java, dbName).build()
        runBlocking {
            legacy.downloads().insertTask(
                TaskV4(
                    id = "task-legacy",
                    videoId = "YJ6MBae2ODE",
                    title = "I Survived 100 Days",
                    author = "MrBeast Gaming",
                    thumbnailUrl = "https://i.ytimg.com/vi/YJ6MBae2ODE/hqdefault.jpg",
                    configJson = "{}",
                    configFingerprint = "YJ6MBae2ODE||0|||||||0",
                    phase = "COMPLETE",
                    status = "COMPLETED",
                    fileAvailability = "PRESENT",
                    completion = "COMPLETE",
                    executionGeneration = 3L,
                    userPaused = false,
                    userCancelled = false,
                    errorMessage = null,
                    createdAt = 1_700_000_000_000L,
                    updatedAt = 1_700_000_100_000L,
                    removed = false,
                ),
            )
        }
        legacy.close()

        // 2. The mod.40 build opens the same file with its migration.
        val upgraded = Room.databaseBuilder(context, DownloaderDatabase::class.java, dbName)
            .addMigrations(DownloaderDatabase.MIGRATION_4_5)
            .build()
        val task: TaskEntity? = runBlocking { upgraded.downloads().getTask("task-legacy") }
        upgraded.close()

        assertNotNull("the download written before mod.40 must survive the upgrade", task)
        val saved = requireNotNull(task)
        assertEquals("YJ6MBae2ODE", saved.videoId)
        assertEquals("I Survived 100 Days", saved.title)
        assertEquals("MrBeast Gaming", saved.author)
        assertEquals("PRESENT", saved.fileAvailability)
        assertEquals("COMPLETED", saved.status)
        assertEquals(1_700_000_000_000L, saved.createdAt)
        assertTrue("the file is still owned by the task", !saved.removed)
        assertNull("a row written before mod.40 has no avatar yet", saved.avatarUrl)
    }

    @Test
    fun avatarWrittenUnderMod40SurvivesAReopen() {
        context.deleteDatabase(dbName)
        val first = Room.databaseBuilder(context, DownloaderDatabase::class.java, dbName)
            .addMigrations(DownloaderDatabase.MIGRATION_4_5)
            .build()
        runBlocking {
            first.downloads().insertTask(
                TaskEntity(
                    id = "task-new",
                    videoId = "abc123",
                    title = "New download",
                    author = "MrBeast Gaming",
                    thumbnailUrl = null,
                    avatarUrl = "https://yt3.ggpht.com/avatar.jpg",
                    configJson = "{}",
                    configFingerprint = "abc123||0|||||||0",
                    phase = "RESOLVE",
                    status = "QUEUED",
                    fileAvailability = "MISSING",
                    completion = "NONE",
                    executionGeneration = 0L,
                    userPaused = false,
                    userCancelled = false,
                    errorMessage = null,
                    createdAt = 1L,
                    updatedAt = 1L,
                    removed = false,
                ),
            )
        }
        first.close()

        val reopened = Room.databaseBuilder(context, DownloaderDatabase::class.java, dbName)
            .addMigrations(DownloaderDatabase.MIGRATION_4_5)
            .build()
        val task = runBlocking { reopened.downloads().getTask("task-new") }
        reopened.close()
        assertEquals("https://yt3.ggpht.com/avatar.jpg", task?.avatarUrl)
    }
}
