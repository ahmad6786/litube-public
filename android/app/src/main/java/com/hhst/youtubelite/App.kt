package com.hhst.youtubelite

import android.app.Application
import android.webkit.WebSettings
import androidx.work.Configuration
import androidx.work.WorkManager
import com.hhst.youtubelite.core.Constants
import com.hhst.youtubelite.di.appModule
import com.hhst.youtubelite.diagnostics.AppLog
import com.hhst.youtubelite.downloader.engine.DownloadNetworkRestore
import com.hhst.youtubelite.downloader.engine.DownloadStartupReconciler
import com.hhst.youtubelite.downloader.engine.KoinDownloadWorkerFactory
import com.hhst.youtubelite.downloader.engine.DownloadNotificationWatcher
import com.hhst.youtubelite.extractor.EjsRuntimeProcess
import com.hhst.youtubelite.extractor.Promise
import com.hhst.youtubelite.player.datasource.PlayerDataSource
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get
import org.koin.android.ext.koin.androidContext
import org.koin.android.ext.koin.androidLogger
import org.koin.core.context.startKoin
import org.koin.core.logger.Level

/** Lightweight process entry. Playback/download startup is explicitly opt-in. */
class App : Application(), Configuration.Provider {

    @Volatile var mediaRuntimeStarted = false
        private set

    override val workManagerConfiguration: Configuration
        get() = Configuration.Builder().setWorkerFactory(KoinDownloadWorkerFactory()).build()

    override fun onCreate() {
        super.onCreate()
        // Mod (mod.12): default the whole app to Arabic on first launch.
        // Only seeds when no language choice was ever stored, so an
        // explicit choice (Arabic, English, or System default) is never
        // overridden. Uses the stock AppLocale path, so on API 33+ the
        // system per-app locale is set and the whole UI switches.
        if (!com.hhst.youtubelite.core.AppSettings.hasLanguage(this)) {
            com.hhst.youtubelite.core.AppLocale.apply(this, "ar")
        }
        AppLog.initialize(this)
        if (EjsRuntimeProcess.initialize(this)) return
        com.hhst.youtubelite.core.YoutubeThumbnail.initialize(this)
        // Restore only for this exact WebView and OS build. Playback need not initialize
        // Chromium on the main thread just to read the same User-Agent on every cold open.
        userAgentStamp()?.let { stamp ->
            getSharedPreferences("webview-runtime", MODE_PRIVATE).let { saved ->
                if (saved.getString("stamp", null) == stamp) {
                    Constants.genuineUserAgent = saved.getString("user-agent", "").orEmpty()
                }
            }
        }
        com.hhst.youtubelite.data.media.MediaSession.initialize(com.hhst.youtubelite.data.media.PreferencesAuthStore(this)) {
            get<com.hhst.youtubelite.extension.ExtensionManager>()
                .isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.PRIVATE_BROWSING)
        }
        startKoin {
            androidLogger(Level.ERROR)
            androidContext(this@App)
            modules(appModule)
        }
        // Nightly auto-download (mod.17): re-apply the schedule on every
        // launch from the stored toggle, so a cancelled job comes back.
        // Unique work + UPDATE policy make this a no-op when already set.
        com.hhst.youtubelite.subscriptions.additions.NightlyAutoDownloadScheduler.apply(this,
            get<com.hhst.youtubelite.extension.ExtensionManager>()
                .isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_NIGHTLY_DOWNLOAD_ENABLED))
        // Mod.20: same re-apply on launch for the three new scheduled
        // jobs — periodic refresh (item 1), followed-playlist
        // auto-download (item 10), scheduled auto backup (item 11).
        // Each scheduler is idempotent (unique work + UPDATE policy).
        val extensionManager = get<com.hhst.youtubelite.extension.ExtensionManager>()
        com.hhst.youtubelite.subscriptions.additions.SubsPeriodicRefreshScheduler.apply(this,
            extensionManager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_PERIODIC_REFRESH_ENABLED))
        com.hhst.youtubelite.library.FollowedPlaylistAutoDownloadScheduler.apply(this,
            extensionManager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_FOLLOWED_PLAYLIST_AUTODOWNLOAD_ENABLED))
        com.hhst.youtubelite.extension.SubsAutoBackupScheduler.apply(this,
            extensionManager.isEnabled(com.hhst.youtubelite.extension.PreferenceKeys.SUBS_AUTO_BACKUP_ENABLED))
        // mod.64: same re-apply for the external-folder backup and the
        // widget refresh; icon shortcuts are (re)published too, so a
        // launcher that dropped them gets them back on next open.
        com.hhst.youtubelite.extension.ExternalBackupScheduler.apply(this, extensionManager)
        com.hhst.youtubelite.extension.HomeWidgetRefreshScheduler.apply(this, extensionManager)
        com.hhst.youtubelite.extension.AppShortcuts.apply(this, extensionManager)
        // mod.65: app-lock gate (46, off by default) and chosen start
        // screen (47, Home by default). Both are no-ops at defaults.
        registerActivityLifecycleCallbacks(
            com.hhst.youtubelite.extension.AppLockGate(extensionManager))
        registerActivityLifecycleCallbacks(
            com.hhst.youtubelite.extension.StartScreenGate(extensionManager))
        // Atlas order #2 (18): auto-download on app open. Opt-in, off
        // by default; enqueues a one-time check gated by its own
        // network policy. No-op while the toggle is off.
        com.hhst.youtubelite.subscriptions.additions.AppOpenAutoDownloadScheduler
            .enqueueOnAppOpen(this, extensionManager)
        // Home card warm-up still prepares the web fallback while browsing. A direct VOD
        // cold-open must not start an unused JS runtime alongside its first media requests.
        registerActivityLifecycleCallbacks(com.hhst.youtubelite.player.PlaybackLifecycle())
        // Publish the persisted appearance before the first activity composes.
        get<com.hhst.youtubelite.extension.ExtensionManager>().let { prefs ->
            com.hhst.youtubelite.ui.theme.AppAppearance.update(prefs.themeMode())
        }
    }

    @Synchronized fun startMediaRuntime() {
        if (mediaRuntimeStarted) return
        if (Constants.genuineUserAgent.isBlank()) {
            Constants.genuineUserAgent = WebSettings.getDefaultUserAgent(this)
            userAgentStamp()?.let { stamp ->
                getSharedPreferences("webview-runtime", MODE_PRIVATE).edit()
                    .putString("stamp", stamp).putString("user-agent", Constants.genuineUserAgent).apply()
            }
        }
        com.hhst.youtubelite.core.PreferenceStore.app(this).let { kv ->
            if (!kv.getBool("youtube-engine-v1-migrated", false)) {
                kv.keys().filter { it.startsWith("extractor:stream:") || it == "extractor:client_order" }
                    .forEach(kv::remove)
                kv.putBool("youtube-engine-v1-migrated", true)
            }
        }
        WorkManager.getInstance(this)
        Promise.DEFAULT_SCOPE.launch {
            PlayerDataSource.precache(this@App)
        }
        Promise.DEFAULT_SCOPE.launch {
            get<DownloadStartupReconciler>().reconcile()
        }
        get<DownloadNotificationWatcher>().start()
        DownloadNetworkRestore.start(this)
        mediaRuntimeStarted = true
    }

    private fun userAgentStamp(): String? = runCatching {
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.O) return@runCatching null
        val provider = android.webkit.WebView.getCurrentWebViewPackage() ?: return@runCatching null
        "${provider.packageName}:${androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(provider)}:${android.os.Build.FINGERPRINT}"
    }.getOrNull()
}
