package com.hhst.youtubelite.downloader.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        BatchEntity::class,
        SubmissionEntity::class,
        TaskEntity::class,
        ItemEntity::class,
        AssetEntity::class,
        ComponentEntity::class,
        ChunkEntity::class,
        PublishEntity::class,
        ScheduleEntity::class,
    ],
    version = 5,
    exportSchema = false,
)
abstract class DownloaderDatabase : RoomDatabase() {
    abstract fun downloads(): DownloadsDao

    companion object {
        /**
         * mod.40: the download request carries the channel avatar, so a
         * finished download shows the right picture offline instead of a
         * blank row. Additive and nullable: every row written before mod.40
         * survives the upgrade with no avatar and keeps its title, channel
         * and file. Never destructive - the downloads are the user's files.
         */
        val MIGRATION_4_5: Migration = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE dl_task ADD COLUMN avatarUrl TEXT")
            }
        }
    }
}
