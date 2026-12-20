package com.hhst.youtubelite.extension

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hhst.youtubelite.diagnostics.AppLog
import com.hhst.youtubelite.downloader.core.DownloadPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * Scheduled auto backup (mod.20 item 11): a periodic WorkManager job
 * that writes the same settings-backup JSON as the manual export
 * ([SettingsBackup.export], same format — so a scheduled file imports
 * through the normal Import), once a day, to a fixed folder the user
 * can find. Only the latest [KEEP_COUNT] files are kept.
 *
 * Folder: Downloads / "LiTube backup" (via MediaStore, no permission
 * needed on API 29+ for the app's own files), falling back to the
 * app's external files dir ("LiTube backup" under
 * getExternalFilesDir) below API 29, where MediaStore Downloads does
 * not exist. No constraints: the backup is a local write, so it runs
 * offline too, and it needs neither Wi-Fi nor charging.
 *
 * The worker resolves its dependencies from Koin at run time
 * ([GlobalContext]) instead of through the worker factory, so no
 * factory or manifest change is needed: the default factory can
 * instantiate a worker whose only constructor arguments are
 * (Context, WorkerParameters). When Koin is not up yet, or the
 * toggle is off, the run is a quiet success — a backup must never
 * fail loudly or retry forever.
 *
 * Wiring (integration step, same pattern as the mod.17 nightly job):
 * call [SubsAutoBackupScheduler.apply] from the toggle's onToggle in
 * SettingsActivity and from App.onCreate, reading
 * [PreferenceKeys.SUBS_AUTO_BACKUP_ENABLED].
 */
class ScheduledAutoBackupWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val koin = GlobalContext.getOrNull() ?: return Result.success()
        val manager = runCatching { koin.get<ExtensionManager>() }.getOrNull() ?: return Result.success()
        if (!manager.isEnabled(PreferenceKeys.SUBS_AUTO_BACKUP_ENABLED)) return Result.success()
        val downloadPrefs = runCatching { koin.get<DownloadPrefs>() }.getOrNull() ?: return Result.success()
        val json = runCatching { SettingsBackup.export(manager, downloadPrefs, applicationContext) }
            .onFailure { AppLog.event(AppLog.Category.EXTENSION, "scheduled_auto_backup_failed", failure = it) }
            .getOrNull() ?: return Result.success()
        val fileName = FILE_PREFIX + LocalDateTime.now().format(FILENAME_FORMAT) + ".json"
        val written = withContext(Dispatchers.IO) {
            runCatching {
                if (Build.VERSION.SDK_INT >= 29) writeViaMediaStore(fileName, json)
                else writeViaExternalFiles(fileName, json)
            }.onFailure { AppLog.event(AppLog.Category.EXTENSION, "scheduled_auto_backup_failed", failure = it) }
                .getOrDefault(false)
        }
        if (written) {
            withContext(Dispatchers.IO) {
                runCatching { rotate() }
                    .onFailure { AppLog.event(AppLog.Category.EXTENSION, "scheduled_auto_backup_rotate_failed", failure = it) }
            }
            AppLog.event(AppLog.Category.EXTENSION, "scheduled_auto_backup_written",
                mapOf("file" to fileName))
        }
        return Result.success()
    }

    /** API 29+: insert into Downloads / "LiTube backup" via MediaStore. */
    private fun writeViaMediaStore(fileName: String, json: String): Boolean {
        val resolver = applicationContext.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Downloads.DISPLAY_NAME, fileName)
            put(MediaStore.Downloads.MIME_TYPE, "application/json")
            put(MediaStore.Downloads.IS_PENDING, 1)
            put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/" + BACKUP_FOLDER_NAME)
        }
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
        val out = resolver.openOutputStream(uri)
        if (out == null) {
            resolver.delete(uri, null, null)
            return false
        }
        try {
            out.use { it.write(json.toByteArray()) }
        } catch (failure: Throwable) {
            runCatching { resolver.delete(uri, null, null) }
            throw failure
        }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Downloads.IS_PENDING, 0) }, null, null)
        return true
    }

    /** Below API 29: the app's external files dir, always writable with no permission. */
    private fun writeViaExternalFiles(fileName: String, json: String): Boolean {
        val dir = applicationContext.getExternalFilesDir(null)?.resolve(BACKUP_FOLDER_NAME) ?: return false
        if (!dir.exists() && !dir.mkdirs()) return false
        File(dir, fileName).writeText(json)
        return true
    }

    /** Keep the latest [KEEP_COUNT] backup files, delete the rest. */
    private fun rotate() {
        if (Build.VERSION.SDK_INT >= 29) rotateMediaStore() else rotateExternalFiles()
    }

    private fun rotateMediaStore() {
        val resolver = applicationContext.contentResolver
        val uris = mutableListOf<Uri>()
        resolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI,
            arrayOf(MediaStore.MediaColumns._ID),
            "${MediaStore.Downloads.RELATIVE_PATH} LIKE ? AND ${MediaStore.Downloads.DISPLAY_NAME} LIKE ?",
            arrayOf("%$BACKUP_FOLDER_NAME%", "$FILE_PREFIX%.json"),
            "${MediaStore.Downloads.DATE_ADDED} DESC",
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(MediaStore.MediaColumns._ID)
            while (cursor.moveToNext()) {
                uris += ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cursor.getLong(idIdx))
            }
        }
        for (uri in uris.drop(KEEP_COUNT)) runCatching { resolver.delete(uri, null, null) }
    }

    private fun rotateExternalFiles() {
        val dir = applicationContext.getExternalFilesDir(null)?.resolve(BACKUP_FOLDER_NAME) ?: return
        val files = dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith(FILE_PREFIX) && it.name.endsWith(".json") }
            ?.sortedByDescending { it.lastModified() }
            .orEmpty()
        for (file in files.drop(KEEP_COUNT)) runCatching { file.delete() }
    }

    companion object {
        /** Folder name, both in Downloads and under the external files dir. */
        const val BACKUP_FOLDER_NAME = "LiTube backup"
        private const val FILE_PREFIX = "litube-settings-"
        private val FILENAME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
        /** Recent files kept; older ones are deleted on every run. */
        private const val KEEP_COUNT = 3
    }
}

/** Scheduling for the auto backup (mod.20 item 11), mirroring the mod.17 nightly job. */
object SubsAutoBackupScheduler {
    const val UNIQUE_WORK_NAME = "subs_scheduled_auto_backup"

    /** (Re)apply the schedule from the toggle: on schedules it, off cancels it. */
    fun apply(context: Context, enabled: Boolean) {
        runCatching {
            val wm = WorkManager.getInstance(context)
            if (!enabled) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            // No constraints: the backup is a local write, so it runs
            // offline too and needs neither Wi-Fi nor charging.
            val request = PeriodicWorkRequestBuilder<ScheduledAutoBackupWorker>(24, TimeUnit.HOURS).build()
            wm.enqueueUniquePeriodicWork(UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
