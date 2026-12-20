package com.hhst.youtubelite.extension

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle

/**
 * mod.65 suggestion 46: the app-lock gate. Installed once from
 * [com.hhst.youtubelite.App]; on every activity resume it asks
 * [AppLockLogic] whether the lock must show and, if so, puts
 * [AppLockActivity] on top. It never touches services, so playback
 * and downloads in the background keep running while locked.
 * Default off: with the toggle off this is a no-op.
 */
object AppLockState {
    @Volatile var unlockedThisRun: Boolean = false
    @Volatile var awaySinceMillis: Long = 0L
    @Volatile var lockShowing: Boolean = false

    fun markUnlocked() {
        unlockedThisRun = true
        awaySinceMillis = 0L
        lockShowing = false
    }

    /** "Lock now" from Settings, so Ahmad can test it at once. */
    fun lockNow(activity: Activity) {
        unlockedThisRun = false
        awaySinceMillis = 0L
        if (!lockShowing) {
            lockShowing = true
            activity.startActivity(Intent(activity, AppLockActivity::class.java))
        }
    }
}

class AppLockGate(private val manager: ExtensionManager) :
    Application.ActivityLifecycleCallbacks {

    private var startedCount = 0

    override fun onActivityResumed(activity: Activity) {
        if (activity is AppLockActivity) return
        if (AppLockState.lockShowing) return
        val shouldLock = AppLockLogic.shouldLock(
            enabled = manager.isEnabled(PreferenceKeys.APP_LOCK_ENABLED),
            hasPin = manager.appLockPinHash().isNotEmpty(),
            unlockedThisRun = AppLockState.unlockedThisRun,
            awaySinceMillis = AppLockState.awaySinceMillis,
            nowMillis = System.currentTimeMillis(),
            idleIndex = manager.appLockIdle(),
        )
        if (shouldLock) {
            AppLockState.lockShowing = true
            activity.startActivity(Intent(activity, AppLockActivity::class.java))
        }
    }

    override fun onActivityStarted(activity: Activity) {
        startedCount++
    }

    override fun onActivityStopped(activity: Activity) {
        startedCount--
        if (startedCount <= 0) {
            startedCount = 0
            // The whole app went to the background: idle timing for
            // the re-lock starts here. Services are unaffected.
            if (AppLockState.unlockedThisRun) {
                AppLockState.awaySinceMillis = System.currentTimeMillis()
            }
        }
    }

    override fun onActivityCreated(activity: Activity, state: Bundle?) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}

/**
 * mod.65 suggestion 47: the chosen start screen. On a fresh launcher
 * open (Home created from the MAIN intent, nothing restored), the
 * chosen main screen is opened on top of Home; Back still returns
 * Home, and every other entry (shortcuts, widget, links, tab taps)
 * is untouched. Default Home = no redirect at all, as before.
 * Also records the last main screen used, for the "last screen"
 * choice.
 */
class StartScreenGate(private val manager: ExtensionManager) :
    Application.ActivityLifecycleCallbacks {

    @Volatile private var redirectedThisRun = false

    override fun onActivityCreated(activity: Activity, state: Bundle?) {
        if (redirectedThisRun || state != null) return
        if (activity.javaClass.name !=
            "com.hhst.youtubelite.home.HomeActivity") return
        if (activity.intent?.action != Intent.ACTION_MAIN) return
        redirectedThisRun = true
        val target = StartScreenLogic.target(
            manager.startScreen(), manager.lastMainScreen()) ?: return
        val signedIn = runCatching {
            com.hhst.youtubelite.data.media.MediaSession.signedIn()
        }.getOrDefault(false)
        val tab = when (target) {
            "subs" -> com.hhst.youtubelite.ui.components.MainTab.Subscriptions
            "downloads" -> com.hhst.youtubelite.ui.components.MainTab.Downloads
            "library" -> com.hhst.youtubelite.ui.components.MainTab.You
            else -> return
        }
        // Subscriptions needs a signed-in session; signed out it would
        // only show the sign-in prompt, so stay on Home instead.
        if (tab == com.hhst.youtubelite.ui.components.MainTab.Subscriptions &&
            !signedIn) return
        com.hhst.youtubelite.ui.components.MainTabs
            .intent(activity, tab, signedIn)
            ?.let { activity.startActivity(it) }
    }

    override fun onActivityResumed(activity: Activity) {
        val key = when (activity.javaClass.name) {
            "com.hhst.youtubelite.home.HomeActivity" -> "home"
            "com.hhst.youtubelite.subscriptions.SubscriptionsActivity" -> "subs"
            "com.hhst.youtubelite.downloader.ui.DownloadActivity" -> "downloads"
            "com.hhst.youtubelite.library.YouActivity" -> "library"
            else -> return
        }
        manager.setLastMainScreen(key)
    }

    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, state: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
