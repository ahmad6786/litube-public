package com.hhst.youtubelite.settings.presentation

import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.extension.AppLockCrypto
import com.hhst.youtubelite.extension.AppLockState
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.LanSync
import com.hhst.youtubelite.extension.LanSyncAndroid
import com.hhst.youtubelite.extension.LanSyncServer
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.extension.SyncConflict
import com.hhst.youtubelite.extension.SwipeCardAction
import com.hhst.youtubelite.extension.SwipePlaylistRunner
import com.hhst.youtubelite.extension.SwipePlaylistSlot
import com.hhst.youtubelite.extension.SwipePlaylistTarget
import com.hhst.youtubelite.extension.SyncPayload
import com.hhst.youtubelite.ui.components.AppAlertDialog
import com.hhst.youtubelite.ui.components.AppTextButton
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.AppIcon
import com.hhst.youtubelite.ui.design.DesignTokens
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * mod.65, fourth (last) approved batch (suggestions 42, 46, 47, 50):
 * settings rows under Settings ← Mod additions ← Control & privacy.
 * Every feature has its own toggle and starts off / at the old
 * behaviour: swipe off, lock off until a PIN is set, start screen
 * Home, sync off and listening on no port until started by hand.
 */

@Composable
private fun rememberControlManager(): ExtensionManager? =
    remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<ExtensionManager>() }

@Composable
private fun ControlChoiceRow(
    titleRes: Int,
    summaryRes: Int?,
    options: List<Int>,
    current: Int,
    tag: String,
    onPick: (Int) -> Unit,
) {
    var dialog by remember { mutableStateOf(false) }
    var value by remember { mutableIntStateOf(current) }
    SettingsRow(
        stringResource(titleRes),
        summaryRes?.let { stringResource(it) },
        value = stringResource(options[value.coerceIn(0, options.lastIndex)]),
        tag = tag, onClick = { dialog = true })
    if (dialog) RadioDialog(
        title = stringResource(titleRes),
        options = options.mapIndexed { index, res -> stringResource(res) to (index == value) },
        tag = "$tag-dialog",
        onSelect = { index -> onPick(index); value = index; dialog = false },
        onDismiss = { dialog = false })
}

@Composable
internal fun Mod65ControlExtras(
    preferences: Map<String, Boolean>,
    onToggle: (String, Boolean) -> Unit,
) {
    val manager = rememberControlManager()

    // --- 42: swipe actions on video cards ---
    SettingsGroup(stringResource(R.string.settings_swipe_group))
    SettingsToggle(
        stringResource(R.string.settings_swipe),
        stringResource(R.string.settings_swipe_summary),
        PreferenceKeys.CARD_SWIPE_ENABLED, preferences, onToggle,
    )
    val swipeActions = listOf(
        R.string.settings_swipe_none,
        R.string.settings_swipe_hide,
        R.string.settings_swipe_watched,
        R.string.settings_swipe_watch_later,
        R.string.settings_swipe_download,
        R.string.settings_swipe_playlist,
    )
    // mod.71: the chosen action per direction is tracked here too, so
    // a direction set to "save to playlist" shows its playlist row
    // right under it. Left defaults to the playlist action.
    var swipeRefresh by remember { mutableIntStateOf(0) }
    var subsRight by remember { mutableIntStateOf(manager?.cardSwipeRight() ?: 0) }
    var subsLeft by remember {
        mutableIntStateOf(manager?.cardSwipeLeft() ?: SwipeCardAction.PLAYLIST.ordinal)
    }
    var homeRight by remember { mutableIntStateOf(manager?.homeCardSwipeRight() ?: 0) }
    var homeLeft by remember {
        mutableIntStateOf(manager?.homeCardSwipeLeft() ?: SwipeCardAction.PLAYLIST.ordinal)
    }
    if (preferences[PreferenceKeys.CARD_SWIPE_ENABLED] == true && manager != null) {
        ControlChoiceRow(
            R.string.settings_swipe_right, null, swipeActions,
            subsRight, "settings-row-swipe-right",
        ) { manager.setCardSwipeRight(it); subsRight = it }
        if (subsRight == SwipeCardAction.PLAYLIST.ordinal) {
            SwipePlaylistTargetRow(manager, SwipePlaylistSlot.SUBS_RIGHT,
                R.string.settings_swipe_right, swipeRefresh) { swipeRefresh++ }
        }
        ControlChoiceRow(
            R.string.settings_swipe_left, null, swipeActions,
            subsLeft, "settings-row-swipe-left",
        ) { manager.setCardSwipeLeft(it); subsLeft = it }
        if (subsLeft == SwipeCardAction.PLAYLIST.ordinal) {
            SwipePlaylistTargetRow(manager, SwipePlaylistSlot.SUBS_LEFT,
                R.string.settings_swipe_left, swipeRefresh) { swipeRefresh++ }
        }
    }
    // mod.70: Home swipe has its own toggle and its own action per
    // direction, independent of Subscriptions above. It stays OFF
    // by default until Ahmad turns it on (mod.71 keeps that).
    SettingsToggle(
        stringResource(R.string.settings_swipe_home),
        stringResource(R.string.settings_swipe_home_summary),
        PreferenceKeys.HOME_CARD_SWIPE_ENABLED, preferences, onToggle,
    )
    if (preferences[PreferenceKeys.HOME_CARD_SWIPE_ENABLED] == true && manager != null) {
        ControlChoiceRow(
            R.string.settings_swipe_home_right, null, swipeActions,
            homeRight, "settings-row-swipe-home-right",
        ) { manager.setHomeCardSwipeRight(it); homeRight = it }
        if (homeRight == SwipeCardAction.PLAYLIST.ordinal) {
            SwipePlaylistTargetRow(manager, SwipePlaylistSlot.HOME_RIGHT,
                R.string.settings_swipe_home_right, swipeRefresh) { swipeRefresh++ }
        }
        ControlChoiceRow(
            R.string.settings_swipe_home_left, null, swipeActions,
            homeLeft, "settings-row-swipe-home-left",
        ) { manager.setHomeCardSwipeLeft(it); homeLeft = it }
        if (homeLeft == SwipeCardAction.PLAYLIST.ordinal) {
            SwipePlaylistTargetRow(manager, SwipePlaylistSlot.HOME_LEFT,
                R.string.settings_swipe_home_left, swipeRefresh) { swipeRefresh++ }
        }
    }
    // mod.71: the «التحميل لاحقًا» playlist itself — create it empty
    // now, or rename it. Shown whether or not a swipe toggle is on,
    // so it can be set up before any swipe is enabled.
    if (manager != null) {
        DownloadLaterRows(manager, swipeRefresh) { swipeRefresh++ }
    }

    // --- 47: start screen ---
    SettingsGroup(stringResource(R.string.settings_start_group))
    if (manager != null) {
        ControlChoiceRow(
            R.string.settings_start_screen,
            R.string.settings_start_screen_summary,
            listOf(
                R.string.settings_start_home,
                R.string.settings_start_subs,
                R.string.settings_start_downloads,
                R.string.settings_start_library,
                R.string.settings_start_last,
            ),
            manager.startScreen(), "settings-row-start-screen",
        ) { manager.setStartScreen(it) }
    }

    // --- 46: app lock ---
    SettingsGroup(stringResource(R.string.settings_lock_group))
    if (manager != null) {
        AppLockRows(manager, preferences, onToggle)
    }

    // --- 50: manual Wi-Fi sync ---
    SettingsGroup(stringResource(R.string.settings_sync_group))
    SettingsToggle(
        stringResource(R.string.settings_sync),
        stringResource(R.string.settings_sync_summary),
        PreferenceKeys.LAN_SYNC_ENABLED, preferences, onToggle,
    )
    if (preferences[PreferenceKeys.LAN_SYNC_ENABLED] == true && manager != null) {
        LanSyncRows(manager)
    }
}

// --- mod.71: swipe playlist rows ---

@Composable
private fun rememberSavesRepository() = remember {
    org.koin.core.context.GlobalContext.getOrNull()
        ?.getOrNull<com.hhst.youtubelite.data.media.ContentRepositories>()?.saves
}

/**
 * The «التحميل لاحقًا» playlist: its state, creating it fresh and
 * empty right now, and renaming it. Without a tap here it is created
 * empty on the first swipe that needs it.
 */
@Composable
private fun DownloadLaterRows(
    manager: ExtensionManager,
    refresh: Int,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saves = rememberSavesRepository()
    var renameDialog by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    // Reading refresh keeps these rows current after a create/rename.
    val title = manager.downloadLaterTitle().also { refresh }
    val created = manager.downloadLaterPlaylistId().isNotBlank()
    SettingsRow(
        stringResource(R.string.settings_download_later_title),
        stringResource(R.string.settings_download_later_summary),
        value = if (created) {
            stringResource(R.string.settings_download_later_created, title)
        } else {
            stringResource(R.string.settings_download_later_not_created, title)
        },
        tag = "settings-row-download-later",
    )
    if (!created) {
        SettingsRow(
            stringResource(R.string.settings_download_later_create),
            null,
            tag = "settings-row-download-later-create",
            onClick = {
                if (!busy && saves != null) {
                    busy = true
                    scope.launch {
                        try {
                            val name = SwipePlaylistRunner
                                .createDownloadLaterNow(manager, saves)
                            Toast.makeText(context,
                                context.getString(
                                    R.string.settings_playlist_created_toast, name),
                                Toast.LENGTH_SHORT).show()
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            Toast.makeText(context,
                                R.string.settings_playlist_create_failed_toast,
                                Toast.LENGTH_LONG).show()
                        } finally {
                            busy = false
                            onChanged()
                        }
                    }
                }
            },
        )
    }
    SettingsRow(
        stringResource(R.string.settings_download_later_rename),
        null,
        value = title,
        tag = "settings-row-download-later-rename",
        onClick = { renameDialog = true },
    )
    if (renameDialog) {
        PlaylistNameDialog(
            titleRes = R.string.settings_download_later_rename,
            initial = title,
            confirmRes = R.string.settings_playlist_save_button,
            onDismiss = { renameDialog = false },
        ) { name ->
            renameDialog = false
            if (saves == null) {
                manager.setDownloadLaterTitle(name)
                onChanged()
            } else if (!busy) {
                busy = true
                scope.launch {
                    try {
                        val renamed = SwipePlaylistRunner
                            .renameDownloadLater(manager, saves, name)
                        Toast.makeText(context,
                            context.getString(
                                R.string.settings_playlist_renamed_toast, renamed),
                            Toast.LENGTH_SHORT).show()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        Toast.makeText(context,
                            R.string.settings_playlist_rename_failed_toast,
                            Toast.LENGTH_LONG).show()
                    } finally {
                        busy = false
                        onChanged()
                    }
                }
            }
        }
    }
}

/**
 * One direction's playlist: the shared «التحميل لاحقًا», an existing
 * playlist picked from the account (or this device when signed out),
 * or a brand-new one named here and created empty right away — and
 * if that creation fails, named and created on the first swipe.
 */
@Composable
private fun SwipePlaylistTargetRow(
    manager: ExtensionManager,
    slot: SwipePlaylistSlot,
    directionTitleRes: Int,
    refresh: Int,
    onChanged: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val saves = rememberSavesRepository()
    var dialog by remember { mutableStateOf(false) }
    var newDialog by remember { mutableStateOf(false) }
    var existing by remember {
        mutableStateOf<List<com.hhst.youtubelite.saves.domain.SaveChoice>?>(null)
    }
    var loadFailed by remember { mutableStateOf(false) }
    val target = manager.swipePlaylistTarget(slot).also { refresh }
    SettingsRow(
        stringResource(R.string.settings_swipe_playlist_for,
            stringResource(directionTitleRes)),
        null,
        value = target.displayTitle(manager.downloadLaterTitle()),
        tag = "settings-row-swipe-playlist-${slot.key}",
        onClick = { dialog = true },
    )
    if (dialog) {
        androidx.compose.runtime.LaunchedEffect(slot) {
            existing = null
            loadFailed = false
            existing = try {
                saves?.playlists().orEmpty()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                loadFailed = true
                emptyList()
            }
        }
        AppAlertDialog(
            onDismissRequest = { dialog = false },
            title = {
                AppText(stringResource(R.string.settings_playlist_pick_title),
                    size = 16, line = 22)
            },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    PlaylistPickRow(
                        label = manager.downloadLaterTitle(),
                        selected = target is SwipePlaylistTarget.DownloadLater,
                    ) {
                        manager.setSwipePlaylistTarget(slot,
                            SwipePlaylistTarget.DownloadLater)
                        dialog = false
                        onChanged()
                    }
                    PlaylistPickRow(
                        label = stringResource(R.string.settings_playlist_new),
                        selected = target is SwipePlaylistTarget.PendingNew,
                    ) {
                        dialog = false
                        newDialog = true
                    }
                    val choices = existing
                    when {
                        choices == null -> AppText(
                            stringResource(R.string.settings_playlist_loading),
                            Modifier.padding(vertical = 10.dp),
                            size = 14, line = 20, color = DesignTokens.Secondary)
                        loadFailed -> AppText(
                            stringResource(R.string.settings_playlist_load_failed),
                            Modifier.padding(vertical = 10.dp),
                            size = 14, line = 20, color = DesignTokens.Red)
                        choices.isEmpty() -> AppText(
                            stringResource(R.string.settings_playlist_none),
                            Modifier.padding(vertical = 10.dp),
                            size = 14, line = 20, color = DesignTokens.Secondary)
                        else -> choices.forEach { choice ->
                            PlaylistPickRow(
                                label = choice.title,
                                selected = target is SwipePlaylistTarget.Existing &&
                                    target.id == choice.id,
                            ) {
                                manager.setSwipePlaylistTarget(slot,
                                    SwipePlaylistTarget.Existing(choice.id, choice.title))
                                dialog = false
                                onChanged()
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                AppTextButton(onClick = { dialog = false }) {
                    AppText(stringResource(R.string.cancel), size = 14, line = 20)
                }
            },
        )
    }
    if (newDialog) {
        PlaylistNameDialog(
            titleRes = R.string.settings_playlist_new_title,
            initial = "",
            confirmRes = R.string.settings_playlist_create_button,
            onDismiss = { newDialog = false },
        ) { name ->
            newDialog = false
            if (saves == null) {
                manager.setSwipePlaylistTarget(slot,
                    SwipePlaylistTarget.PendingNew(name))
                onChanged()
            } else {
                scope.launch {
                    try {
                        val created = SwipePlaylistRunner
                            .createSlotPlaylistNow(manager, saves, slot, name)
                        Toast.makeText(context,
                            context.getString(
                                R.string.settings_playlist_created_toast, created),
                            Toast.LENGTH_SHORT).show()
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        manager.setSwipePlaylistTarget(slot,
                            SwipePlaylistTarget.PendingNew(name))
                        Toast.makeText(context,
                            R.string.settings_playlist_create_pending_toast,
                            Toast.LENGTH_LONG).show()
                    } finally {
                        onChanged()
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistPickRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 44.dp)
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AppText(label, Modifier.weight(1f), size = 14, line = 20)
        if (selected) {
            AppIcon(AppIcon.Check, color = DesignTokens.Link,
                modifier = Modifier.padding(start = 8.dp))
        }
    }
}

/** One text field for a playlist name; empty names never confirm. */
@Composable
private fun PlaylistNameDialog(
    titleRes: Int,
    initial: String,
    confirmRes: Int,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var name by remember { mutableStateOf(initial) }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { AppText(stringResource(titleRes), size = 16, line = 22) },
        text = {
            Column {
                AppText(stringResource(R.string.settings_playlist_name_title),
                    Modifier.padding(bottom = 6.dp),
                    size = 13, line = 18, color = DesignTokens.Secondary)
                BasicTextField(
                    value = name,
                    onValueChange = { name = it.take(100) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(DesignTokens.Surface)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                )
            }
        },
        confirmButton = {
            AppTextButton(onClick = {
                val clean = name.trim()
                if (clean.isNotEmpty()) onConfirm(clean)
            }) {
                AppText(stringResource(confirmRes), size = 14, line = 20)
            }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) {
                AppText(stringResource(R.string.cancel), size = 14, line = 20)
            }
        },
    )
}

// --- 46 rows ---

@Composable
private fun AppLockRows(
    manager: ExtensionManager,
    preferences: Map<String, Boolean>,
    onToggle: (String, Boolean) -> Unit,
) {
    val context = LocalContext.current
    var setupDialog by remember { mutableStateOf(false) }
    var disableDialog by remember { mutableStateOf(false) }
    var changeDialog by remember { mutableStateOf(false) }
    val lockOn = preferences[PreferenceKeys.APP_LOCK_ENABLED] == true

    SettingsToggle(
        stringResource(R.string.settings_lock),
        stringResource(R.string.settings_lock_summary),
        PreferenceKeys.APP_LOCK_ENABLED, preferences,
    ) { key, value ->
        when {
            value && manager.appLockPinHash().isEmpty() -> setupDialog = true
            !value -> disableDialog = true
            else -> onToggle(key, true)
        }
    }
    if (lockOn) {
        SettingsToggle(
            stringResource(R.string.settings_lock_biometric),
            stringResource(R.string.settings_lock_biometric_summary),
            PreferenceKeys.APP_LOCK_BIOMETRIC, preferences, onToggle,
        )
        ControlChoiceRow(
            R.string.settings_lock_idle,
            R.string.settings_lock_idle_summary,
            listOf(
                R.string.settings_lock_idle_open,
                R.string.settings_lock_idle_1,
                R.string.settings_lock_idle_5,
                R.string.settings_lock_idle_15,
                R.string.settings_lock_idle_30,
            ),
            manager.appLockIdle(), "settings-row-lock-idle",
        ) { manager.setAppLockIdle(it) }
        SettingsRow(
            stringResource(R.string.settings_lock_change),
            stringResource(R.string.settings_lock_change_summary),
            tag = "settings-row-lock-change",
            onClick = { changeDialog = true })
        SettingsRow(
            stringResource(R.string.settings_lock_now),
            stringResource(R.string.settings_lock_now_summary),
            tag = "settings-row-lock-now",
            onClick = {
                (context as? android.app.Activity)?.let { AppLockState.lockNow(it) }
            })
    }

    if (setupDialog) {
        PinSetupDialog(
            titleRes = R.string.settings_lock_setup_title,
            onDismiss = { setupDialog = false },
        ) { pin, recovery ->
            manager.setAppLockHashes(
                AppLockCrypto.hash(pin),
                AppLockCrypto.hash(AppLockCrypto.normalizeRecovery(recovery)),
            )
            AppLockState.markUnlocked()
            onToggle(PreferenceKeys.APP_LOCK_ENABLED, true)
            setupDialog = false
        }
    }
    if (changeDialog) {
        PinSetupDialog(
            titleRes = R.string.settings_lock_change,
            requireCurrent = manager,
            onDismiss = { changeDialog = false },
        ) { pin, recovery ->
            manager.setAppLockHashes(
                AppLockCrypto.hash(pin),
                AppLockCrypto.hash(AppLockCrypto.normalizeRecovery(recovery)),
            )
            changeDialog = false
            Toast.makeText(context, R.string.settings_lock_changed,
                Toast.LENGTH_SHORT).show()
        }
    }
    if (disableDialog) {
        PinVerifyDialog(
            manager = manager,
            onDismiss = { disableDialog = false },
        ) {
            onToggle(PreferenceKeys.APP_LOCK_ENABLED, false)
            manager.clearAppLockHashes()
            disableDialog = false
        }
    }
}

/**
 * Set/change PIN: current PIN first when changing, new PIN twice,
 * then a one-time recovery code is shown — the way back in if the
 * PIN is forgotten. Only hashes are stored.
 */
@Composable
private fun PinSetupDialog(
    titleRes: Int,
    requireCurrent: ExtensionManager? = null,
    onDismiss: () -> Unit,
    onDone: (pin: String, recovery: String) -> Unit,
) {
    var current by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var errorRes by remember { mutableIntStateOf(0) }
    var recovery by remember { mutableStateOf<String?>(null) }

    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { AppText(stringResource(titleRes), size = 16, line = 22) },
        text = {
            Column {
                val shownRecovery = recovery
                if (shownRecovery != null) {
                    AppText(
                        stringResource(R.string.settings_lock_recovery_show),
                        size = 14, line = 20)
                    AppText(
                        shownRecovery,
                        Modifier.padding(vertical = 12.dp),
                        size = 26, line = 32, weight = FontWeight.Bold,
                        color = DesignTokens.Link)
                    AppText(
                        stringResource(R.string.settings_lock_recovery_note),
                        size = 13, line = 18, color = DesignTokens.Secondary)
                } else {
                    if (requireCurrent != null) {
                        PinField(
                            stringResource(R.string.settings_lock_current),
                            current) { current = it }
                    }
                    PinField(stringResource(R.string.settings_lock_new), pin) {
                        pin = it
                    }
                    PinField(stringResource(R.string.settings_lock_again), again) {
                        again = it
                    }
                    if (errorRes != 0) {
                        AppText(
                            stringResource(errorRes),
                            Modifier.padding(top = 8.dp),
                            size = 13, line = 18, color = DesignTokens.Red)
                    }
                }
            }
        },
        confirmButton = {
            AppTextButton(onClick = {
                val shownRecovery = recovery
                if (shownRecovery != null) {
                    onDone(pin, shownRecovery)
                    return@AppTextButton
                }
                errorRes = when {
                    requireCurrent != null &&
                        !AppLockCrypto.verify(current, requireCurrent.appLockPinHash()) ->
                        R.string.app_lock_wrong
                    !AppLockCrypto.isValidPin(pin) ->
                        R.string.settings_lock_pin_rule
                    pin != again -> R.string.settings_lock_pin_mismatch
                    else -> 0
                }
                if (errorRes == 0) recovery = AppLockCrypto.newRecoveryCode()
            }) {
                AppText(
                    stringResource(
                        if (recovery != null) R.string.settings_lock_recovery_saved
                        else R.string.settings_lock_continue),
                    size = 14, line = 20)
            }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) {
                AppText(stringResource(R.string.cancel), size = 14, line = 20)
            }
        },
    )
}

@Composable
private fun PinVerifyDialog(
    manager: ExtensionManager,
    onDismiss: () -> Unit,
    onVerified: () -> Unit,
) {
    var pin by remember { mutableStateOf("") }
    var error by remember { mutableStateOf(false) }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { AppText(stringResource(R.string.settings_lock_disable_title),
            size = 16, line = 22) },
        text = {
            Column {
                AppText(stringResource(R.string.settings_lock_disable_hint),
                    size = 14, line = 20, color = DesignTokens.Secondary)
                PinField(stringResource(R.string.settings_lock_current), pin) {
                    pin = it; error = false
                }
                if (error) {
                    AppText(stringResource(R.string.app_lock_wrong),
                        Modifier.padding(top = 8.dp),
                        size = 13, line = 18, color = DesignTokens.Red)
                }
            }
        },
        confirmButton = {
            AppTextButton(onClick = {
                if (AppLockCrypto.verify(pin, manager.appLockPinHash())) {
                    onVerified()
                } else error = true
            }) {
                AppText(stringResource(R.string.settings_lock_disable),
                    size = 14, line = 20)
            }
        },
        dismissButton = {
            AppTextButton(onClick = onDismiss) {
                AppText(stringResource(R.string.cancel), size = 14, line = 20)
            }
        },
    )
}

@Composable
private fun PinField(label: String, value: String, onChange: (String) -> Unit) {
    AppText(label, Modifier.padding(top = 10.dp, bottom = 4.dp),
        size = 13, line = 18, color = DesignTokens.Secondary)
    BasicTextField(
        value = value,
        onValueChange = { onChange(it.filter { c -> c.isDigit() }.take(8)) },
        singleLine = true,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
        modifier = Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(DesignTokens.Surface)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        textStyle = DesignTokens.text(18, 24, FontWeight.Medium, DesignTokens.Ink),
    )
}

// --- 50 rows ---

@Composable
private fun LanSyncRows(manager: ExtensionManager) {
    val context = LocalContext.current
    var sendDialog by remember { mutableStateOf(false) }
    var receiveDialog by remember { mutableStateOf(false) }
    var incoming by remember { mutableStateOf<SyncPayload?>(null) }

    SettingsRow(
        stringResource(R.string.settings_sync_send),
        stringResource(R.string.settings_sync_send_summary),
        tag = "settings-row-sync-send",
        onClick = { sendDialog = true })
    SettingsRow(
        stringResource(R.string.settings_sync_receive),
        stringResource(R.string.settings_sync_receive_summary),
        tag = "settings-row-sync-receive",
        onClick = { receiveDialog = true })

    if (sendDialog) {
        SyncSendDialog(manager) { sendDialog = false }
    }
    if (receiveDialog) {
        SyncReceiveDialog(
            onDismiss = { receiveDialog = false },
            onPayload = { payload ->
                receiveDialog = false
                incoming = payload
            },
        )
    }
    incoming?.let { payload ->
        SyncPreviewDialog(manager, payload) { incoming = null }
    }
}

@Composable
private fun SyncSendDialog(manager: ExtensionManager, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current
    var address by remember { mutableStateOf<String?>(null) }
    var served by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    val server = remember {
        val payload = LanSyncAndroid.currentPayload(context, manager)
        LanSyncServer(LanSync.encode(payload, System.currentTimeMillis()))
    }
    DisposableEffect(server) {
        server.onServed = { scope.launch { served = true } }
        address = server.start()
        if (address == null) failed = true
        onDispose { server.stop() }
    }
    AppAlertDialog(
        onDismissRequest = onDismiss,
        title = { AppText(stringResource(R.string.settings_sync_send),
            size = 16, line = 22) },
        text = {
            Column {
                when {
                    failed -> AppText(
                        stringResource(R.string.settings_sync_no_wifi),
                        size = 14, line = 20, color = DesignTokens.Red)
                    served -> AppText(
                        stringResource(R.string.settings_sync_sent),
                        size = 14, line = 20, color = DesignTokens.Link)
                    else -> {
                        AppText(
                            stringResource(R.string.settings_sync_send_hint),
                            size = 14, line = 20, color = DesignTokens.Secondary)
                        address?.let { shown ->
                            AppText(
                                shown,
                                Modifier.padding(vertical = 12.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(DesignTokens.Surface)
                                    .clickable {
                                        clipboard.setText(AnnotatedString(shown))
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                size = 15, line = 21, weight = FontWeight.Bold)
                            AppText(
                                stringResource(R.string.settings_sync_tap_copy),
                                size = 12, line = 16, color = DesignTokens.Secondary)
                        }
                    }
                }
            }
        },
        confirmButton = {
            AppTextButton(onClick = onDismiss) {
                AppText(stringResource(R.string.settings_sync_stop),
                    size = 14, line = 20)
            }
        },
    )
}

@Composable
private fun SyncReceiveDialog(
    onDismiss: () -> Unit,
    onPayload: (SyncPayload) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var address by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }

    val picker = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = true
        scope.launch {
            val text = withContext(Dispatchers.IO) {
                runCatching {
                    context.contentResolver.openInputStream(uri)?.use { stream ->
                        val bytes = stream.readBytes()
                        if (bytes.size > LanSync.MAX_PAYLOAD_BYTES) null
                        else String(bytes, Charsets.UTF_8)
                    }
                }.getOrNull()
            }
            busy = false
            val payload = text?.let { LanSync.parse(it) }
            if (payload == null) error = true else onPayload(payload)
        }
    }

    AppAlertDialog(
        onDismissRequest = { if (!busy) onDismiss() },
        title = { AppText(stringResource(R.string.settings_sync_receive),
            size = 16, line = 22) },
        text = {
            Column {
                AppText(stringResource(R.string.settings_sync_receive_hint),
                    size = 14, line = 20, color = DesignTokens.Secondary)
                BasicTextField(
                    value = address,
                    onValueChange = { address = it; error = false },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Uri),
                    modifier = Modifier.fillMaxWidth()
                        .padding(top = 12.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(DesignTokens.Surface)
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    textStyle = DesignTokens.text(
                        15, 21, FontWeight.Medium, DesignTokens.Ink),
                )
                if (error) {
                    AppText(stringResource(R.string.settings_sync_bad),
                        Modifier.padding(top = 8.dp),
                        size = 13, line = 18, color = DesignTokens.Red)
                }
                AppText(
                    stringResource(R.string.settings_sync_pick_file),
                    Modifier.padding(top = 14.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = !busy) {
                            picker.launch(arrayOf("*/*"))
                        }
                        .padding(horizontal = 8.dp, vertical = 6.dp),
                    size = 14, line = 20, color = DesignTokens.Link)
            }
        },
        confirmButton = {
            AppTextButton(
                enabled = !busy && address.isNotBlank(),
                onClick = {
                    busy = true
                    error = false
                    scope.launch {
                        val text = withContext(Dispatchers.IO) {
                            LanSyncAndroid.fetch(address)
                        }
                        busy = false
                        val payload = text?.let { LanSync.parse(it) }
                        if (payload == null) error = true else onPayload(payload)
                    }
                },
            ) {
                AppText(
                    stringResource(
                        if (busy) R.string.settings_sync_fetching
                        else R.string.settings_sync_fetch),
                    size = 14, line = 20)
            }
        },
        dismissButton = {
            AppTextButton(enabled = !busy, onClick = onDismiss) {
                AppText(stringResource(R.string.cancel), size = 14, line = 20)
            }
        },
    )
}

@Composable
private fun SyncPreviewDialog(
    manager: ExtensionManager,
    incoming: SyncPayload,
    onDismiss: () -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val current = remember { LanSyncAndroid.currentPayload(context, manager) }
    val preview = remember { LanSync.preview(incoming, current) }
    var conflict by remember { mutableStateOf(SyncConflict.MERGE) }
    var applying by remember { mutableStateOf(false) }
    var progress by remember { mutableStateOf("") }

    AppAlertDialog(
        onDismissRequest = { if (!applying) onDismiss() },
        title = { AppText(stringResource(R.string.settings_sync_preview_title),
            size = 16, line = 22) },
        text = {
            Column {
                AppText(
                    stringResource(
                        R.string.settings_sync_preview_counts,
                        preview.incomingChannels, preview.newChannels.size,
                        preview.incomingWatched, preview.newWatched,
                        preview.incomingGroups, preview.newGroups.size),
                    size = 14, line = 20)
                if (preview.newChannels.isNotEmpty()) {
                    LazyColumn(
                        Modifier.fillMaxWidth().heightIn(max = 160.dp)
                            .padding(top = 8.dp)) {
                        items(preview.newChannels, key = { it.id }) { channel ->
                            AppText(
                                stringResource(
                                    R.string.settings_sync_new_channel,
                                    channel.name),
                                Modifier.padding(vertical = 2.dp),
                                size = 13, line = 18,
                                color = DesignTokens.Secondary, maxLines = 1)
                        }
                    }
                }
                AppText(
                    stringResource(R.string.settings_sync_conflict_title),
                    Modifier.padding(top = 14.dp, bottom = 4.dp),
                    size = 14, line = 20, weight = FontWeight.Medium)
                for (option in SyncConflict.entries) {
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = !applying) { conflict = option }
                            .padding(vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppText(
                            if (conflict == option) "●" else "○",
                            size = 16, line = 20, color = DesignTokens.Link)
                        Column(Modifier.padding(start = 10.dp)) {
                            AppText(
                                stringResource(
                                    if (option == SyncConflict.MERGE)
                                        R.string.settings_sync_merge
                                    else R.string.settings_sync_replace),
                                size = 14, line = 20)
                            AppText(
                                stringResource(
                                    if (option == SyncConflict.MERGE)
                                        R.string.settings_sync_merge_summary
                                    else R.string.settings_sync_replace_summary),
                                size = 12, line = 16,
                                color = DesignTokens.Secondary)
                        }
                    }
                }
                AppText(
                    stringResource(R.string.settings_sync_backup_note),
                    Modifier.padding(top = 10.dp),
                    size = 12, line = 16, color = DesignTokens.Secondary)
                if (progress.isNotEmpty()) {
                    AppText(progress, Modifier.padding(top = 8.dp),
                        size = 13, line = 18, color = DesignTokens.Link)
                }
            }
        },
        confirmButton = {
            AppTextButton(
                enabled = !applying,
                onClick = {
                    applying = true
                    scope.launch {
                        val downloadPrefs = org.koin.core.context.GlobalContext
                            .getOrNull()
                            ?.getOrNull<com.hhst.youtubelite.downloader.core.DownloadPrefs>()
                        val resolved = LanSync.resolve(incoming, current, conflict)
                        val applied = downloadPrefs != null &&
                            withContext(Dispatchers.IO) {
                                LanSyncAndroid.applyResolved(
                                    context, manager, downloadPrefs,
                                    resolved, current)
                            }
                        if (!applied) {
                            applying = false
                            Toast.makeText(context,
                                R.string.settings_sync_backup_failed,
                                Toast.LENGTH_LONG).show()
                            return@launch
                        }
                        // Subscribe to the genuinely new channels, the
                        // same write the channel page's button uses.
                        var subscribed = 0
                        var failed = 0
                        if (preview.newChannels.isNotEmpty() &&
                            com.hhst.youtubelite.data.media.MediaSession.signedIn()) {
                            val actions = runCatching {
                                org.koin.core.context.GlobalContext.get()
                                    .get<com.hhst.youtubelite.data.media.ContentRepositories>()
                                    .videoActions
                            }.getOrNull()
                            for (channel in preview.newChannels) {
                                progress = context.getString(
                                    R.string.settings_sync_subscribing,
                                    subscribed + failed + 1,
                                    preview.newChannels.size)
                                val ok = actions != null && runCatching {
                                    actions.subscribe(channel.id, true)
                                }.isSuccess
                                if (ok) subscribed++ else failed++
                            }
                        }
                        applying = false
                        onDismiss()
                        Toast.makeText(
                            context,
                            context.getString(
                                R.string.settings_sync_done,
                                subscribed, failed),
                            Toast.LENGTH_LONG).show()
                    }
                },
            ) {
                AppText(stringResource(R.string.settings_sync_apply),
                    size = 14, line = 20)
            }
        },
        dismissButton = {
            AppTextButton(enabled = !applying, onClick = onDismiss) {
                AppText(stringResource(R.string.cancel), size = 14, line = 20)
            }
        },
    )
}
