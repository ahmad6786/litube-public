package com.hhst.youtubelite.extension

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hhst.youtubelite.R
import com.hhst.youtubelite.diagnostics.AppLog
import org.koin.core.context.GlobalContext
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.TimeUnit

/**
 * mod.64 suggestion 39: home-screen widget with "continue watching"
 * and the new-videos count. It only ever shows a small local
 * snapshot ([HomeWidgetSnapshot]) — refreshed from the Subscriptions
 * screen whenever it loads, by the widget's own refresh button, or
 * periodically under its OWN network setting (manual only by
 * default, Wi-Fi only, or any network). If the widget is never
 * placed, nothing runs; the toggle in Settings stops refreshes and
 * the widget says so instead of showing stale numbers.
 *
 * Tapping the continue title opens that video (the player resumes
 * by itself); tapping the count opens Subscriptions; the refresh
 * button fetches the first subscriptions page and recounts.
 */
object HomeWidgetSnapshot {
    private const val PREFS = "home_widget"
    private const val KEY_CONTINUE_ID = "continue_id"
    private const val KEY_CONTINUE_TITLE = "continue_title"
    private const val KEY_NEW_COUNT = "new_count"
    private const val KEY_UPDATED_AT = "updated_at"

    data class Snapshot(
        val continueVideoId: String,
        val continueTitle: String,
        val newCount: Int,
        val updatedAt: Long,
    )

    fun read(context: Context): Snapshot {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Snapshot(
            continueVideoId = prefs.getString(KEY_CONTINUE_ID, "").orEmpty(),
            continueTitle = prefs.getString(KEY_CONTINUE_TITLE, "").orEmpty(),
            newCount = prefs.getInt(KEY_NEW_COUNT, -1),
            updatedAt = prefs.getLong(KEY_UPDATED_AT, 0L),
        )
    }

    /** Full update from the Subscriptions screen (it knows both). */
    fun save(context: Context, continueVideoId: String, continueTitle: String, newCount: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_CONTINUE_ID, continueVideoId)
            .putString(KEY_CONTINUE_TITLE, continueTitle)
            .putInt(KEY_NEW_COUNT, newCount)
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
        HomeWidgetProvider.refreshAll(context)
    }

    /** Count-only update from the refresh worker; continue stays. */
    fun saveCount(context: Context, newCount: Int) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_NEW_COUNT, newCount)
            .putLong(KEY_UPDATED_AT, System.currentTimeMillis())
            .apply()
        HomeWidgetProvider.refreshAll(context)
    }
}

class HomeWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        for (id in ids) manager.updateAppWidget(id, buildViews(context))
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        if (intent.action == ACTION_REFRESH) {
            HomeWidgetRefreshScheduler.refreshNow(context)
        }
    }

    companion object {
        const val ACTION_REFRESH = "com.hhst.youtubelite.HOME_WIDGET_REFRESH"

        fun refreshAll(context: Context) {
            runCatching {
                val manager = AppWidgetManager.getInstance(context)
                val ids = manager.getAppWidgetIds(
                    ComponentName(context, HomeWidgetProvider::class.java))
                if (ids.isEmpty()) return
                val views = buildViews(context)
                for (id in ids) manager.updateAppWidget(id, views)
            }
        }

        /** True when at least one widget sits on a home screen. */
        fun isPlaced(context: Context): Boolean = runCatching {
            AppWidgetManager.getInstance(context)
                .getAppWidgetIds(ComponentName(context, HomeWidgetProvider::class.java))
                .isNotEmpty()
        }.getOrDefault(false)

        private fun buildViews(context: Context): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_home)
            val manager = runCatching {
                GlobalContext.getOrNull()?.getOrNull<ExtensionManager>()
            }.getOrNull()
            val enabled = manager?.isEnabled(PreferenceKeys.HOME_WIDGET_ENABLED) != false
            val snapshot = HomeWidgetSnapshot.read(context)
            views.setTextViewText(R.id.widget_title,
                context.getString(R.string.widget_title))
            if (!enabled) {
                views.setTextViewText(R.id.widget_continue,
                    context.getString(R.string.widget_disabled))
                views.setTextViewText(R.id.widget_new_count, "")
                views.setTextViewText(R.id.widget_updated, "")
            } else {
                views.setTextViewText(R.id.widget_continue,
                    if (snapshot.continueTitle.isNotBlank()) snapshot.continueTitle
                    else context.getString(R.string.widget_no_continue))
                views.setTextViewText(R.id.widget_new_count,
                    if (snapshot.newCount >= 0)
                        context.getString(R.string.widget_new_count, snapshot.newCount)
                    else context.getString(R.string.widget_new_unknown))
                views.setTextViewText(R.id.widget_updated,
                    if (snapshot.updatedAt > 0L) context.getString(
                        R.string.widget_updated,
                        DateFormat.getTimeInstance(DateFormat.SHORT)
                            .format(Date(snapshot.updatedAt)))
                    else "")
            }
            // Continue -> the video itself (resumes); no video -> Subscriptions.
            val continueIntent = if (snapshot.continueVideoId.isNotBlank()) {
                com.hhst.youtubelite.watch.WatchActivity
                    .intent(context, snapshot.continueVideoId)
            } else {
                com.hhst.youtubelite.subscriptions.SubscriptionsActivity
                    .intent(context, signedIn = true)
            }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            views.setOnClickPendingIntent(R.id.widget_continue, PendingIntent.getActivity(
                context, 1, continueIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            val subsIntent = com.hhst.youtubelite.subscriptions.SubscriptionsActivity
                .intent(context, signedIn = true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            views.setOnClickPendingIntent(R.id.widget_new_count, PendingIntent.getActivity(
                context, 2, subsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            views.setOnClickPendingIntent(R.id.widget_title, PendingIntent.getActivity(
                context, 3, subsIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            val refreshIntent = Intent(context, HomeWidgetProvider::class.java)
                .setAction(ACTION_REFRESH)
            views.setOnClickPendingIntent(R.id.widget_refresh, PendingIntent.getBroadcast(
                context, 4, refreshIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE))
            return views
        }
    }
}

/**
 * Widget refresh: fetch the first subscriptions page and recount the
 * unwatched, not-hidden videos — the same definition the
 * Subscriptions screen badge uses, over the first page. A failed or
 * signed-out run leaves the snapshot untouched.
 */
class HomeWidgetRefreshWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val koin = GlobalContext.getOrNull() ?: return Result.success()
        val manager = runCatching { koin.get<ExtensionManager>() }.getOrNull()
            ?: return Result.success()
        if (!manager.isEnabled(PreferenceKeys.HOME_WIDGET_ENABLED)) return Result.success()
        if (!HomeWidgetProvider.isPlaced(applicationContext)) return Result.success()
        if (!com.hhst.youtubelite.data.media.MediaSession.signedIn()) return Result.success()
        val repositories = runCatching {
            koin.get<com.hhst.youtubelite.data.media.ContentRepositories>()
        }.getOrNull() ?: return Result.success()
        val page = runCatching {
            repositories.subscriptions.subscriptions(
                com.hhst.youtubelite.subscriptions.data.SubscriptionsFilter.All, null)
        }.onFailure {
            AppLog.event(AppLog.Category.EXTENSION, "home_widget_refresh_failed", failure = it)
        }.getOrNull() ?: return Result.success()
        val watched = com.hhst.youtubelite.subscriptions.additions
            .WatchedStore(applicationContext).watchedIds()
        val hidden = com.hhst.youtubelite.subscriptions.additions
            .HiddenVideosStore(applicationContext).hiddenIds()
        val count = page.items.count { it.id !in watched && it.id !in hidden }
        HomeWidgetSnapshot.saveCount(applicationContext, count)
        return Result.success()
    }
}

object HomeWidgetRefreshScheduler {
    const val UNIQUE_WORK_NAME = "home_widget_refresh"

    /** Periodic refresh under the widget's own network setting:
     *  manual-only cancels the periodic job entirely. */
    fun apply(context: Context, manager: ExtensionManager) {
        runCatching {
            val wm = WorkManager.getInstance(context)
            val mode = manager.homeWidgetNetwork()
            if (!manager.isEnabled(PreferenceKeys.HOME_WIDGET_ENABLED) || mode == 0) {
                wm.cancelUniqueWork(UNIQUE_WORK_NAME)
                HomeWidgetProvider.refreshAll(context)
                return
            }
            val network = if (mode == 1) NetworkType.UNMETERED else NetworkType.CONNECTED
            val request = PeriodicWorkRequestBuilder<HomeWidgetRefreshWorker>(3, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(network).build())
                .build()
            wm.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
            HomeWidgetProvider.refreshAll(context)
        }
    }

    /** The widget's refresh button: the tap itself is the consent,
     *  so it runs on whatever network is up. */
    fun refreshNow(context: Context) {
        runCatching {
            val request = OneTimeWorkRequestBuilder<HomeWidgetRefreshWorker>()
                .setConstraints(Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "home_widget_refresh_now", ExistingWorkPolicy.REPLACE, request)
        }
    }
}
