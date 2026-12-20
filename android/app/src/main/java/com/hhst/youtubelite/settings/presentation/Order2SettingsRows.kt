package com.hhst.youtubelite.settings.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.DesignTokens
import com.hhst.youtubelite.ui.design.Order2Theme

/**
 * Atlas order #2 settings rows (features 10/11/14/15/16/17/18/27).
 * Same pattern as the existing Mod additions rows: the manager is
 * resolved from Koin, choice rows open the shared [RadioDialog], and
 * each row keeps its own visible state because a Long/String choice
 * does not change the preferences map the activity recomposes from.
 * Appearance changes apply at once through the theme's preference
 * listener, so no recreate is needed here.
 */

@Composable
private fun rememberManager(): ExtensionManager? =
    remember { org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<ExtensionManager>() }

/** Generic Long-choice row: [options] are string resources in stored-value order. */
@Composable
private fun ChoiceRow(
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

private val NET_POLICY_OPTIONS = listOf(
    R.string.settings_subs_auto_download_wifi_only,
    R.string.settings_net_wifi_data,
    R.string.settings_net_never,
)

/** Feature 10: transcript network policy (Wi-Fi only / Wi-Fi + data / never). */
@Composable
internal fun TranscriptNetworkRow() {
    val manager = rememberManager() ?: return
    ChoiceRow(R.string.settings_transcript_network, R.string.settings_transcript_network_summary,
        NET_POLICY_OPTIONS, manager.transcriptNetwork(), "settings-row-transcript-network") {
        manager.setTranscriptNetwork(it)
    }
}

/** Feature 18: app-open auto-download network policy. */
@Composable
internal fun AppOpenAutoDownloadNetworkRow() {
    val manager = rememberManager() ?: return
    ChoiceRow(R.string.settings_app_open_autodownload_network,
        R.string.settings_app_open_autodownload_network_summary,
        NET_POLICY_OPTIONS, manager.appOpenAutoDownloadNetwork(),
        "settings-row-app-open-autodownload-network") {
        manager.setAppOpenAutoDownloadNetwork(it)
    }
}

private val PLAYBACK_QUALITY_OPTIONS = listOf(
    "", "144p", "240p", "360p", "480p", "720p", "1080p", "1440p", "2160p")

/** Feature 14: one default-quality choice row (Wi-Fi or mobile data). */
@Composable
private fun DefaultQualityRow(titleRes: Int, current: String, tag: String, onPick: (String) -> Unit) {
    var dialog by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(current) }
    val autoLabel = stringResource(R.string.player_quality_auto)
    SettingsRow(stringResource(titleRes), value = value.ifBlank { autoLabel },
        tag = tag, onClick = { dialog = true })
    if (dialog) RadioDialog(
        title = stringResource(titleRes),
        options = PLAYBACK_QUALITY_OPTIONS.map { (it.ifBlank { autoLabel }) to (it == value) },
        tag = "$tag-dialog",
        onSelect = { index ->
            val next = PLAYBACK_QUALITY_OPTIONS[index]
            onPick(next); value = next; dialog = false
        },
        onDismiss = { dialog = false })
}

@Composable
internal fun QualityWifiRow() {
    val manager = rememberManager() ?: return
    DefaultQualityRow(R.string.settings_quality_wifi, manager.qualityWifi(),
        "settings-row-quality-wifi") { manager.setQualityWifi(it) }
}

@Composable
internal fun QualityDataRow() {
    val manager = rememberManager() ?: return
    DefaultQualityRow(R.string.settings_quality_data, manager.qualityData(),
        "settings-row-quality-data") { manager.setQualityData(it) }
}

/** Feature 15: preferred codec choice (AV1 / VP9 / H.264). */
@Composable
internal fun CodecPrefRow() {
    val manager = rememberManager() ?: return
    ChoiceRow(R.string.settings_codec_pref, R.string.settings_codec_pref_summary,
        listOf(R.string.settings_codec_av1, R.string.settings_codec_vp9, R.string.settings_codec_h264),
        manager.codecPref(), "settings-row-codec-pref") {
        manager.setCodecPref(it)
    }
}

/** Feature 16: design choice (current stays the default / glass). */
@Composable
internal fun DesignRow() {
    val manager = rememberManager() ?: return
    ChoiceRow(R.string.settings_design, R.string.settings_design_summary,
        listOf(R.string.settings_design_current, R.string.settings_design_glass),
        manager.appDesign(), "settings-row-design") {
        manager.setAppDesign(it)
    }
}

private val ACCENT_LABELS = listOf(
    R.string.settings_accent_default, R.string.settings_accent_red,
    R.string.settings_accent_orange, R.string.settings_accent_green,
    R.string.settings_accent_teal, R.string.settings_accent_blue,
    R.string.settings_accent_purple, R.string.settings_accent_pink,
    R.string.settings_accent_brown,
)

/** Feature 17: accent colour, picked from swatches with names. */
@Composable
internal fun AccentRow() {
    val manager = rememberManager() ?: return
    var dialog by remember { mutableStateOf(false) }
    var value by remember { mutableStateOf(manager.accentColor()) }
    val labels = ACCENT_LABELS.map { stringResource(it) }
    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp)
        .clickable(role = Role.Button) { dialog = true }
        .testTag("settings-row-accent").padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically) {
        SettingsLabels(stringResource(R.string.settings_accent),
            stringResource(R.string.settings_accent_summary), Modifier.weight(1f))
        Spacer(Modifier.width(16.dp))
        val swatch = Order2Theme.accent(value) ?: DesignTokens.Link
        Box(Modifier.size(22.dp).clip(CircleShape).background(swatch)
            .border(1.dp, DesignTokens.Border, CircleShape))
        Spacer(Modifier.width(8.dp))
        AppText(labels[value.coerceIn(0, labels.lastIndex)], size = 14, line = 20,
            color = DesignTokens.Secondary)
    }
    if (dialog) RadioDialog(
        title = stringResource(R.string.settings_accent),
        options = labels.mapIndexed { index, label -> label to (index == value) },
        tag = "accent-dialog",
        onSelect = { index -> manager.setAccentColor(index); value = index; dialog = false },
        onDismiss = { dialog = false })
}

/**
 * Player tab (Atlas order #2): transcript (10), seek preview (11),
 * default quality by network (14), preferred codec + HDR (15), and
 * history search/sort (27). Every feature has its own toggle; the
 * choice rows under a toggle only show while it is on.
 */
@Composable
internal fun ModAdditionsPlayerTab(preferences: Map<String, Boolean>, onToggle: (String, Boolean) -> Unit) {
    SettingsGroup(stringResource(R.string.settings_group_player))
    SettingsToggle(stringResource(R.string.settings_transcript),
        stringResource(R.string.settings_transcript_summary),
        com.hhst.youtubelite.extension.PreferenceKeys.TRANSCRIPT_ENABLED, preferences, onToggle)
    if (preferences[com.hhst.youtubelite.extension.PreferenceKeys.TRANSCRIPT_ENABLED] != false) {
        TranscriptNetworkRow()
    }
    SettingsToggle(stringResource(R.string.settings_seek_preview),
        stringResource(R.string.settings_seek_preview_summary),
        com.hhst.youtubelite.extension.PreferenceKeys.SEEK_PREVIEW_ENABLED, preferences, onToggle)
    SettingsToggle(stringResource(R.string.settings_quality_split),
        stringResource(R.string.settings_quality_split_summary),
        com.hhst.youtubelite.extension.PreferenceKeys.QUALITY_SPLIT_ENABLED, preferences, onToggle)
    if (preferences[com.hhst.youtubelite.extension.PreferenceKeys.QUALITY_SPLIT_ENABLED] == true) {
        QualityWifiRow()
        QualityDataRow()
    }
    SettingsToggle(stringResource(R.string.settings_codec_pref),
        stringResource(R.string.settings_codec_pref_summary),
        com.hhst.youtubelite.extension.PreferenceKeys.CODEC_PREF_ENABLED, preferences, onToggle)
    if (preferences[com.hhst.youtubelite.extension.PreferenceKeys.CODEC_PREF_ENABLED] == true) {
        CodecPrefRow()
    }
    SettingsToggle(stringResource(R.string.settings_disable_hdr),
        stringResource(R.string.settings_disable_hdr_summary),
        com.hhst.youtubelite.extension.PreferenceKeys.DISABLE_HDR_ENABLED, preferences, onToggle)
    SettingsGroup(stringResource(R.string.download_history))
    SettingsToggle(stringResource(R.string.settings_history_search),
        stringResource(R.string.settings_history_search_summary),
        com.hhst.youtubelite.extension.PreferenceKeys.HISTORY_SEARCH_ENABLED, preferences, onToggle)
    // mod.63 second approved batch: snapshot, subtitle timing, frame
    // step, ambient glow, button layout.
    Mod63PlayerExtras(preferences, onToggle)
}
