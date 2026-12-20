package com.hhst.youtubelite.extension

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hhst.youtubelite.R
import com.hhst.youtubelite.diagnostics.AppLog
import com.hhst.youtubelite.downloader.core.DownloadPrefs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

/**
 * mod.64 suggestion 36: scheduled backup into a folder Ahmad picks
 * outside the app (SAF tree, persistable permission), so the copy
 * survives uninstalling the app. Same JSON as the manual export and
 * the older Downloads auto backup ([SettingsBackup.export]) — any
 * copy restores through the normal Import. Period (daily / 3 days /
 * weekly) and how many copies to keep are his settings; rotation
 * deletes only our own dated files ([ExternalBackup.rotationVictims]).
 *
 * If the folder is not available (permission revoked, card removed,
 * folder deleted) the run records the failure for Settings and posts
 * a notification instead of failing silently — and keeps the
 * schedule, so it recovers by itself when the folder comes back.
 * The older fixed-Downloads auto backup is untouched.
 */
class ExternalBackupWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val koin = GlobalContext.getOrNull() ?: return Result.success()
        val manager = runCatching { koin.get<ExtensionManager>() }.getOrNull()
            ?: return Result.success()
        // A manual "back up now" runs even while the schedule toggle
        // is off; a scheduled run respects it.
        val manual = inputData.getBoolean(KEY_MANUAL, false)
        if (!manual && !manager.isEnabled(PreferenceKeys.BACKUP_EXTERNAL_ENABLED)) {
            return Result.success()
        }
        val folder = manager.backupExternalFolder()
        if (folder.isBlank()) {
            if (!manual) recordAndNotify(manager, ok = false)
            return Result.success()
        }
        val downloadPrefs = runCatching { koin.get<DownloadPrefs>() }.getOrNull()
            ?: return Result.success()
        val json = runCatching { SettingsBackup.export(manager, downloadPrefs, applicationContext) }
            .onFailure { AppLog.event(AppLog.Category.EXTENSION, "external_backup_failed", failure = it) }
            .getOrNull()
        val ok = json != null && withContext(Dispatchers.IO) {
            runCatching { writeAndRotate(Uri.parse(folder), json, manager.backupExternalKeep()) }
                .onFailure { AppLog.event(AppLog.Category.EXTENSION, "external_backup_failed", failure = it) }
                .getOrDefault(false)
        }
        recordAndNotify(manager, ok)
        if (ok) AppLog.event(AppLog.Category.EXTENSION, "external_backup_written")
        return Result.success()
    }

    private fun recordAndNotify(manager: ExtensionManager, ok: Boolean) {
        manager.setBackupExternalLast("${System.currentTimeMillis()}|${if (ok) "ok" else "failed"}")
        if (!ok) notifyFolderUnavailable()
    }

    /** Create the dated copy in the chosen tree, then rotate old ones. */
    private fun writeAndRotate(treeUri: Uri, json: String, keep: Int): Boolean {
        val resolver = applicationContext.contentResolver
        val treeDocId = DocumentsContract.getTreeDocumentId(treeUri)
        val parentUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, treeDocId)
        val name = ExternalBackup.fileName(LocalDateTime.now().format(FILENAME_FORMAT))
        val fileUri = DocumentsContract.createDocument(
            resolver, parentUri, "application/json", name) ?: return false
        val out = resolver.openOutputStream(fileUri)
        if (out == null) {
            runCatching { DocumentsContract.deleteDocument(resolver, fileUri) }
            return false
        }
        try {
            out.use { it.write(json.toByteArray()) }
        } catch (failure: Throwable) {
            runCatching { DocumentsContract.deleteDocument(resolver, fileUri) }
            throw failure
        }
        rotate(treeUri, treeDocId, keep)
        return true
    }

    private fun rotate(treeUri: Uri, treeDocId: String, keep: Int) {
        val resolver = applicationContext.contentResolver
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, treeDocId)
        val byName = mutableMapOf<String, String>()
        resolver.query(
            childrenUri,
            arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null,
        )?.use { cursor ->
            val idIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
            val nameIdx = cursor.getColumnIndex(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
            while (cursor.moveToNext()) {
                val docId = cursor.getString(idIdx) ?: continue
                val displayName = cursor.getString(nameIdx) ?: continue
                byName[displayName] = docId
            }
        }
        for (victim in ExternalBackup.rotationVictims(byName.keys.toList(), keep)) {
            val docId = byName[victim] ?: continue
            runCatching {
                DocumentsContract.deleteDocument(
                    resolver, DocumentsContract.buildDocumentUriUsingTree(treeUri, docId))
            }
        }
    }

    private fun notifyFolderUnavailable() {
        val context = applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val mgr = context.getSystemService(NotificationManager::class.java)
            if (mgr?.getNotificationChannel(CHANNEL_ID) == null) {
                mgr?.createNotificationChannel(NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.settings_backup_external_channel),
                    NotificationManager.IMPORTANCE_DEFAULT))
            }
        }
        if (!NotificationManagerCompat.from(context).areNotificationsEnabled()) return
        val intent = Intent(context, com.hhst.youtubelite.settings.SettingsActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        val pending = PendingIntent.getActivity(
            context, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(context.getString(R.string.settings_backup_external_failed_title))
            .setContentText(context.getString(R.string.settings_backup_external_failed_body))
            .setContentIntent(pending)
            .setAutoCancel(true)
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIFICATION_ID, notification) }
    }

    companion object {
        const val KEY_MANUAL = "manual"
        private const val CHANNEL_ID = "external_backup"
        private const val NOTIFICATION_ID = 6401
        private val FILENAME_FORMAT: DateTimeFormatter =
            DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
    }
}

/** Scheduling for suggestion 36, mirroring the older auto-backup scheduler. */
object ExternalBackupScheduler {
    const val UNIQUE_WORK_NAME = "external_scheduled_backup"

    /** (Re)apply from the toggle + period; off (or no folder) cancels. */
    fun apply(context: Context, manager: ExtensionManager) {
        runCatching {
            val wm = WorkManager.getInstance(context)
            val enabled = manager.isEnabled(PreferenceKeys.BACKUP_EXTERNAL_ENABLED) &&
                manager.backupExternalFolder().isNotBlank()
            if (!enabled) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }
            val days = ExternalBackup.periodDays(manager.backupExternalPeriod())
            val request = PeriodicWorkRequestBuilder<ExternalBackupWorker>(days, TimeUnit.DAYS)
                .build()
            wm.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }

    /** "Back up now" from Settings: one run, right away. */
    fun runNow(context: Context) {
        runCatching {
            val request = OneTimeWorkRequestBuilder<ExternalBackupWorker>()
                .setInputData(androidx.work.workDataOf(ExternalBackupWorker.KEY_MANUAL to true))
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "external_backup_now", ExistingWorkPolicy.REPLACE, request)
        }
    }
}
