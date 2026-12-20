package com.hhst.youtubelite.mod40

/*
 * The download schema exactly as mod.39 left it (upstream cfbc3fe5, version 4),
 * copied here only so the migration test can build a real pre-mod.40 database
 * with Room itself. Table names and columns are unchanged; the classes are
 * renamed V4 so they cannot be confused with the production entities.
 */

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "dl_batch")
data class BatchV4(
    @PrimaryKey val id: String,
    val source: String,
    val name: String,
    val configJson: String,
    val createdAt: Long,
)

@Entity(tableName = "dl_submission")
data class SubmissionV4(
    @PrimaryKey val submissionId: String,
    val resultJson: String,
    val createdAt: Long,
)

@Entity(
    tableName = "dl_task",
    indices = [Index(value = ["configFingerprint"]), Index(value = ["videoId"])],
)
data class TaskV4(
    @PrimaryKey val id: String,
    val videoId: String,
    val title: String,
    val author: String?,
    val thumbnailUrl: String?,
    val configJson: String,
    val configFingerprint: String,
    val phase: String,
    val status: String,
    val fileAvailability: String,
    val completion: String,
    val executionGeneration: Long,
    val userPaused: Boolean,
    val userCancelled: Boolean,
    val errorMessage: String?,
    val createdAt: Long,
    val updatedAt: Long,
    val removed: Boolean,
)

@Entity(
    tableName = "dl_item",
    foreignKeys = [
        ForeignKey(
            entity = BatchV4::class,
            parentColumns = ["id"],
            childColumns = ["batchId"],
            onDelete = ForeignKey.CASCADE,
        ),
        ForeignKey(
            entity = TaskV4::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("batchId"), Index("taskId"), Index("videoId")],
)
data class ItemV4(
    @PrimaryKey val id: String,
    val batchId: String,
    val taskId: String,
    val videoId: String,
    val title: String,
    val author: String?,
    val thumbnailUrl: String?,
    val position: Int,
    val owned: Boolean,
    val skipped: Boolean,
)

@Entity(
    tableName = "dl_asset",
    foreignKeys = [
        ForeignKey(
            entity = TaskV4::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("taskId")],
)
data class AssetV4(
    @PrimaryKey val id: String,
    val taskId: String,
    val kind: String,
    val phase: String,
    val status: String,
    val fileAvailability: String,
    val published: Boolean,
    val failed: Boolean,
    val outputName: String?,
    val publishedUri: String?,
    val errorMessage: String?,
    val mimeType: String? = null,
)

@Entity(
    tableName = "dl_component",
    foreignKeys = [
        ForeignKey(
            entity = AssetV4::class,
            parentColumns = ["id"],
            childColumns = ["assetId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("assetId")],
)
data class ComponentV4(
    @PrimaryKey val id: String,
    val assetId: String,
    val kind: String,
    val mimeType: String?,
    val expectedBytes: Long?,
    val container: String? = null,
    val codec: String? = null,
    val audioTrackKey: String? = null,
    val resourceIdentity: String? = null,
    val needsRedownload: Boolean = false,
)

@Entity(
    tableName = "dl_chunk",
    foreignKeys = [
        ForeignKey(
            entity = ComponentV4::class,
            parentColumns = ["id"],
            childColumns = ["componentId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("componentId")],
)
data class ChunkV4(
    @PrimaryKey val id: String,
    val componentId: String,
    val startByte: Long,
    val endByte: Long,
    val receivedBytes: Long,
    val verified: Boolean,
    val tempPath: String?,
    val checksum: String? = null,
)

@Entity(
    tableName = "dl_publish",
    foreignKeys = [
        ForeignKey(
            entity = AssetV4::class,
            parentColumns = ["id"],
            childColumns = ["assetId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["assetId"], unique = true)],
)
data class PublishV4(
    @PrimaryKey val id: String,
    val assetId: String,
    val tempFilesJson: String,
    val targetUri: String?,
    val phase: String,
    val keepOnCancel: Boolean,
    val errorMessage: String? = null,
)

@Entity(
    tableName = "dl_schedule",
    foreignKeys = [
        ForeignKey(
            entity = TaskV4::class,
            parentColumns = ["id"],
            childColumns = ["taskId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["taskId"], unique = true)],
)
data class ScheduleV4(
    @PrimaryKey val id: String,
    val taskId: String,
    val uniqueWorkName: String,
    val pending: Boolean,
    val reason: String,
    val createdAt: Long,
    val systemJobId: Int? = null,
    val backend: String = "",
    val workKind: String = "",
)
