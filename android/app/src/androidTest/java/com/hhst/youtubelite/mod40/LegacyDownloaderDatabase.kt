package com.hhst.youtubelite.mod40

import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.Query
import androidx.room.RoomDatabase

/** The download database as mod.39 had it: schema version 4, no avatar column. */
@Database(
    entities = [
        BatchV4::class,
        SubmissionV4::class,
        TaskV4::class,
        ItemV4::class,
        AssetV4::class,
        ComponentV4::class,
        ChunkV4::class,
        PublishV4::class,
        ScheduleV4::class,
    ],
    version = 4,
    exportSchema = false,
)
abstract class LegacyDownloaderDatabase : RoomDatabase() {
    abstract fun downloads(): LegacyDownloadsDao
}

@Dao
interface LegacyDownloadsDao {
    @Insert
    suspend fun insertTask(task: TaskV4)

    @Query("SELECT * FROM dl_task WHERE id = :id")
    suspend fun getTask(id: String): TaskV4?
}
