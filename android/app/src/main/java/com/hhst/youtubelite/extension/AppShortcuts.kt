package com.hhst.youtubelite.extension

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import com.hhst.youtubelite.R

/**
 * mod.64 suggestion 40: long-press shortcuts on the app icon —
 * Subscriptions, Downloads, Search, Continue watching. Dynamic
 * shortcuts (not static), because Ahmad chooses which ones show;
 * the choice lives in [PreferenceKeys.APP_SHORTCUTS_SELECTION] and
 * the master toggle removes them all. A normal tap on the icon is
 * untouched.
 *
 * Each shortcut opens [ShortcutActivity], a trampoline that routes
 * to the real screen and finishes — so "Continue watching" can read
 * the widget snapshot's video at tap time, and Search can open the
 * search screen ready for typing.
 */
object AppShortcuts {

    fun apply(context: Context, manager: ExtensionManager) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N_MR1) return
        runCatching {
            val shortcutManager =
                context.getSystemService(ShortcutManager::class.java) ?: return
            if (!manager.isEnabled(PreferenceKeys.APP_SHORTCUTS_ENABLED)) {
                shortcutManager.removeAllDynamicShortcuts()
                return
            }
            val chosen = ShortcutSelection.parse(manager.appShortcutsSelection())
            val shortcuts = chosen.map { id ->
                ShortcutInfo.Builder(context, id.key)
                    .setShortLabel(context.getString(labelRes(id)))
                    .setLongLabel(context.getString(labelRes(id)))
                    .setIcon(Icon.createWithResource(context, iconRes(id)))
                    .setIntent(
                        Intent(context, ShortcutActivity::class.java)
                            .setAction(Intent.ACTION_VIEW)
                            .putExtra(ShortcutActivity.EXTRA_TARGET, id.key))
                    .build()
            }
            shortcutManager.dynamicShortcuts = shortcuts
        }
    }

    fun labelRes(id: ShortcutId): Int = when (id) {
        ShortcutId.SUBSCRIPTIONS -> R.string.shortcut_subscriptions
        ShortcutId.DOWNLOADS -> R.string.shortcut_downloads
        ShortcutId.SEARCH -> R.string.shortcut_search
        ShortcutId.CONTINUE -> R.string.shortcut_continue
    }

    private fun iconRes(id: ShortcutId): Int = when (id) {
        ShortcutId.SUBSCRIPTIONS -> R.drawable.ic_queue
        ShortcutId.DOWNLOADS -> R.drawable.ic_download
        ShortcutId.SEARCH -> R.drawable.ic_search_shortcut
        ShortcutId.CONTINUE -> R.drawable.ic_play
    }
}

/** Trampoline for the icon shortcuts: route, then finish. */
class ShortcutActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = intent?.getStringExtra(EXTRA_TARGET)
        val destination: Intent = when (target) {
            ShortcutId.DOWNLOADS.key ->
                com.hhst.youtubelite.downloader.ui.DownloadActivity.intent(this)
            ShortcutId.SEARCH.key ->
                com.hhst.youtubelite.search.SearchResultsActivity.intent(this, "")
            ShortcutId.CONTINUE.key -> {
                val videoId = HomeWidgetSnapshot.read(this).continueVideoId
                if (videoId.isNotBlank()) {
                    com.hhst.youtubelite.watch.WatchActivity.intent(this, videoId)
                } else {
                    com.hhst.youtubelite.subscriptions.SubscriptionsActivity
                        .intent(this, signedIn = true)
                }
            }
            else -> com.hhst.youtubelite.subscriptions.SubscriptionsActivity
                .intent(this, signedIn = true)
        }
        startActivity(destination)
        finish()
    }

    companion object {
        const val EXTRA_TARGET = "shortcut_target"
    }
}
