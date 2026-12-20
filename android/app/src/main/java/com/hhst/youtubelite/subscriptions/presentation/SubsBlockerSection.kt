package com.hhst.youtubelite.subscriptions.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.subscriptions.additions.SubsBlockerStore
import com.hhst.youtubelite.ui.design.AppIcon
import com.hhst.youtubelite.ui.design.AppIconButton
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.DesignTokens

/**
 * Video blocker management (mod.20 item 9): the blocked channels with
 * an Unblock action each, the auto-block keyword list (add / remove),
 * the minimum-views threshold and the title-language rule. The
 * section reads its own store and refreshes itself after every
 * change, then calls [onChanged] so the host can re-read the feed
 * state too. While the blocker toggle is off the feed ignores all of
 * this (the ViewModel reads the rules as empty), so the list is only
 * a record until the toggle is back on.
 *
 * NOT wired into SettingsScreen.kt here — the integration step places
 * this section on the Mod additions page, passing the store and a
 * refresh callback.
 */
@Composable
fun SubsBlockerSettingsSection(store: SubsBlockerStore, onChanged: () -> Unit, modifier: Modifier = Modifier) {
    var blocked by remember { mutableStateOf(store.blockedChannels()) }
    var keywords by remember { mutableStateOf(store.keywords()) }
    var minViews by remember { mutableIntStateOf(store.minViews()) }
    var language by remember { mutableStateOf(store.language()) }
    var keywordDraft by remember { mutableStateOf("") }
    // Mod.15 lesson: resolve every string as a plain statement in the
    // composable body first — never inside a lambda.
    val addLabel = stringResource(R.string.subs_blocker_add_keyword)
    val keywordHint = stringResource(R.string.subs_blocker_keyword_hint)
    val minViewsOffLabel = stringResource(R.string.subs_blocker_off)
    val languageOffLabel = stringResource(R.string.subs_blocker_off)
    val languageArabicLabel = stringResource(R.string.subs_blocker_language_arabic)
    val languageOtherLabel = stringResource(R.string.subs_blocker_language_other)

    fun refresh() {
        blocked = store.blockedChannels()
        keywords = store.keywords()
        minViews = store.minViews()
        language = store.language()
        onChanged()
    }

    fun addKeyword() {
        val keyword = keywordDraft.trim()
        if (keyword.isBlank()) return
        store.addKeyword(keyword)
        keywordDraft = ""
        refresh()
    }

    Column(modifier.fillMaxWidth()) {
        AppText(stringResource(R.string.subs_blocker_title),
            Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
            size = 16, line = 22, weight = FontWeight.Bold)
        // Blocked channels, each with an Unblock action.
        AppText(stringResource(R.string.subs_blocked_channels),
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            size = 14, line = 20, weight = FontWeight.Medium)
        if (blocked.isEmpty()) {
            AppText(stringResource(R.string.subs_blocker_no_blocked),
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                size = 14, line = 20, color = DesignTokens.Secondary)
        } else {
            blocked.forEach { (channelId, name) ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    AppText(name.ifBlank { channelId }, Modifier.weight(1f), size = 14, line = 20, maxLines = 1)
                    AppText(stringResource(R.string.subs_unblock),
                        Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                            store.unblockChannel(channelId)
                            refresh()
                        }.padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("subs-blocker-unblock-$channelId"),
                        size = 14, line = 20, color = DesignTokens.Link)
                }
            }
        }
        // Auto-block keywords: add one, remove one.
        AppText(stringResource(R.string.subs_blocker_keywords),
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            size = 14, line = 20, weight = FontWeight.Medium)
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.weight(1f).background(DesignTokens.Surface, RoundedCornerShape(12.dp))
                .padding(horizontal = 12.dp, vertical = 10.dp)) {
                BasicTextField(
                    value = keywordDraft,
                    onValueChange = { keywordDraft = it },
                    singleLine = true,
                    textStyle = DesignTokens.text(14, 20),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addKeyword() }),
                    decorationBox = { innerTextField ->
                        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
                            if (keywordDraft.isEmpty()) AppText(keywordHint, color = DesignTokens.Secondary)
                            innerTextField()
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("subs-blocker-keyword-input"),
                )
            }
            AppText(addLabel,
                Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { addKeyword() }
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                size = 14, line = 20, weight = FontWeight.Medium, color = DesignTokens.Link)
        }
        if (keywords.isEmpty()) {
            AppText(stringResource(R.string.subs_blocker_no_keywords),
                Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp),
                size = 14, line = 20, color = DesignTokens.Secondary)
        } else {
            keywords.forEach { keyword ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    AppText(keyword, Modifier.weight(1f), size = 14, line = 20, maxLines = 1)
                    AppIconButton(AppIcon.Close, stringResource(R.string.subs_blocker_remove_keyword, keyword),
                        diameter = 40.dp) {
                        store.removeKeyword(keyword)
                        refresh()
                    }
                }
            }
        }
        // Minimum views: videos with fewer views than this vanish.
        AppText(stringResource(R.string.subs_blocker_min_views),
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            size = 14, line = 20, weight = FontWeight.Medium)
        val minViewsUnder1000 = stringResource(R.string.subs_blocker_min_views_under, 1000)
        val minViewsUnder10000 = stringResource(R.string.subs_blocker_min_views_under, 10000)
        val minViewsUnder100000 = stringResource(R.string.subs_blocker_min_views_under, 100000)
        listOf(0 to minViewsOffLabel, 1000 to minViewsUnder1000, 10000 to minViewsUnder10000, 100000 to minViewsUnder100000)
            .forEach { (views, label) ->
                SubsBlockerOptionRow(label, selected = minViews == views) {
                    store.setMinViews(views)
                    refresh()
                }
            }
        // Title language: Arabic-script titles, or non-Arabic ones.
        AppText(stringResource(R.string.subs_blocker_language),
            Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
            size = 14, line = 20, weight = FontWeight.Medium)
        listOf("" to languageOffLabel, "ar" to languageArabicLabel, "other" to languageOtherLabel)
            .forEach { (value, label) ->
                SubsBlockerOptionRow(label, selected = language == value) {
                    store.setLanguage(value)
                    refresh()
                }
            }
    }
}

/** One selectable row in the blocker section: label + a check when selected. */
@Composable
private fun SubsBlockerOptionRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).clickable(role = Role.Button, onClick = onClick)
        .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically) {
        AppText(label, Modifier.weight(1f), size = 14, line = 20,
            weight = if (selected) FontWeight.Medium else FontWeight.Normal)
        if (selected) AppIcon(AppIcon.Check, Modifier.size(20.dp), color = DesignTokens.Link)
    }
}
