package com.hhst.youtubelite.settings.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.player.additions.PlayerButtonId
import com.hhst.youtubelite.player.additions.PlayerButtonLayout
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.DesignTokens

/**
 * mod.63, second approved batch (suggestions 16, 17, 21, 22, 43):
 * settings rows under Settings ← Player. Every feature has its own
 * toggle; choice rows under a toggle only show while it is on.
 * Defaults keep the previous behaviour: ambient glow off, original
 * button layout, snapshot in the More sheet.
 */

@Composable
private fun rememberExtrasManager(): ExtensionManager? =
    remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<ExtensionManager>() }

/** Long-choice row in the same style as the order #2 rows. */
@Composable
private fun ExtrasChoiceRow(
    titleRes: Int,
    summaryRes: Int?,
    options: List<Int>,
    current: Int,
    tag: String,
    onPick: (Int) -> Unit,
) {
    var dialog by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(current) }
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
internal fun Mod63PlayerExtras(
    preferences: Map<String, Boolean>,
    onToggle: (String, Boolean) -> Unit,
) {
    val manager = rememberExtrasManager()
    SettingsGroup(stringResource(R.string.settings_player_extras))

    // 16: frame snapshot + where it is saved.
    SettingsToggle(
        stringResource(R.string.settings_player_snapshot),
        stringResource(R.string.settings_player_snapshot_summary),
        PreferenceKeys.PLAYER_SNAPSHOT_ENABLED, preferences, onToggle,
    )
    if (preferences[PreferenceKeys.PLAYER_SNAPSHOT_ENABLED] != false && manager != null) {
        ExtrasChoiceRow(
            R.string.settings_player_snapshot_location,
            R.string.settings_player_snapshot_location_summary,
            listOf(
                R.string.settings_player_snapshot_gallery,
                R.string.settings_player_snapshot_app_files,
            ),
            manager.playerSnapshotLocation(),
            "settings-row-player-snapshot-location",
        ) { manager.setPlayerSnapshotLocation(it) }
    }

    // 17: subtitle timing offset.
    SettingsToggle(
        stringResource(R.string.settings_player_subtitle_offset),
        stringResource(R.string.settings_player_subtitle_offset_summary),
        PreferenceKeys.PLAYER_SUBTITLE_OFFSET_ENABLED, preferences, onToggle,
    )

    // 21: frame-by-frame stepping while paused.
    SettingsToggle(
        stringResource(R.string.settings_player_frame_step),
        stringResource(R.string.settings_player_frame_step_summary),
        PreferenceKeys.PLAYER_FRAME_STEP_ENABLED, preferences, onToggle,
    )

    // 22: ambient glow (off by default) + strength.
    SettingsToggle(
        stringResource(R.string.settings_player_ambient),
        stringResource(R.string.settings_player_ambient_summary),
        PreferenceKeys.PLAYER_AMBIENT_GLOW_ENABLED, preferences, onToggle,
    )
    if (preferences[PreferenceKeys.PLAYER_AMBIENT_GLOW_ENABLED] == true && manager != null) {
        ExtrasChoiceRow(
            R.string.settings_player_ambient_strength,
            null,
            listOf(
                R.string.settings_player_ambient_soft,
                R.string.settings_player_ambient_medium,
                R.string.settings_player_ambient_strong,
            ),
            manager.ambientGlowStrength(),
            "settings-row-player-ambient-strength",
        ) { manager.setAmbientGlowStrength(it) }
    }

    // 43: hide/reorder the top-bar player buttons.
    SettingsToggle(
        stringResource(R.string.settings_player_buttons),
        stringResource(R.string.settings_player_buttons_summary),
        PreferenceKeys.PLAYER_BUTTON_LAYOUT_ENABLED, preferences, onToggle,
    )
    if (preferences[PreferenceKeys.PLAYER_BUTTON_LAYOUT_ENABLED] != false && manager != null) {
        PlayerButtonLayoutEditor(manager)
    }
}

@Composable
private fun buttonLabel(id: PlayerButtonId): String = stringResource(
    when (id) {
        PlayerButtonId.SUBTITLES -> R.string.subtitles
        PlayerButtonId.SNAPSHOT -> R.string.player_snapshot
        PlayerButtonId.MORE -> R.string.more_options
    },
)

/**
 * Suggestion 43 editor: every top-bar button with show/hide and
 * up/down, a live preview of the bar order, and reset to the
 * original. Hidden buttons stay in the player's More sheet; the
 * More button itself always stays in the bar (it is where the
 * hidden ones live), so its hide control is not offered.
 */
@Composable
private fun PlayerButtonLayoutEditor(manager: ExtensionManager) {
    var slots by remember {
        mutableStateOf(PlayerButtonLayout.parse(manager.playerButtonLayout()))
    }
    fun save(next: List<com.hhst.youtubelite.player.additions.PlayerButtonSlot>) {
        slots = next
        manager.setPlayerButtonLayout(PlayerButtonLayout.encode(next))
    }
    val preview = PlayerButtonLayout.visibleIds(slots)
        .map { buttonLabel(it) }
        .joinToString("  ·  ")
    SettingsRow(
        stringResource(R.string.settings_player_buttons_preview),
        preview,
        tag = "settings-row-player-buttons-preview",
    )
    slots.forEachIndexed { index, slot ->
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp)
                .testTag("settings-player-button-${slot.id.stored}")
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SettingsLabels(
                buttonLabel(slot.id),
                if (slot.visible) {
                    stringResource(R.string.settings_player_button_shown)
                } else {
                    stringResource(R.string.settings_player_button_hidden)
                },
                Modifier.weight(1f),
            )
            AppText(
                "↑",
                Modifier.clickable(role = Role.Button, enabled = index > 0) {
                    save(PlayerButtonLayout.move(slots, index, -1))
                }.padding(horizontal = 10.dp, vertical = 8.dp)
                    .testTag("settings-player-button-up-${slot.id.stored}"),
                size = 18, line = 22,
                color = if (index > 0) DesignTokens.Link else DesignTokens.Secondary,
            )
            AppText(
                "↓",
                Modifier.clickable(role = Role.Button, enabled = index < slots.lastIndex) {
                    save(PlayerButtonLayout.move(slots, index, 1))
                }.padding(horizontal = 10.dp, vertical = 8.dp)
                    .testTag("settings-player-button-down-${slot.id.stored}"),
                size = 18, line = 22,
                color = if (index < slots.lastIndex) DesignTokens.Link else DesignTokens.Secondary,
            )
            Spacer(Modifier.width(8.dp))
            if (slot.id == PlayerButtonId.MORE) {
                AppText(
                    stringResource(R.string.settings_player_button_always),
                    size = 14, line = 20, color = DesignTokens.Secondary,
                )
            } else {
                AppText(
                    stringResource(
                        if (slot.visible) {
                            R.string.settings_player_button_hide
                        } else {
                            R.string.settings_player_button_show
                        },
                    ),
                    Modifier.clickable(role = Role.Button) {
                        save(PlayerButtonLayout.setVisible(slots, slot.id, !slot.visible))
                    }.padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("settings-player-button-toggle-${slot.id.stored}"),
                    size = 14, line = 20, color = DesignTokens.Link,
                )
            }
        }
    }
    SettingsRow(
        stringResource(R.string.settings_player_buttons_reset),
        stringResource(R.string.settings_player_buttons_reset_summary),
        tag = "settings-row-player-buttons-reset",
        onClick = { save(PlayerButtonLayout.DEFAULT) },
    )
}
