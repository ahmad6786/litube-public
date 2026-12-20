package com.hhst.youtubelite.library.presentation

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.library.domain.HistoryEntry
import com.hhst.youtubelite.subscriptions.additions.parseDurationSeconds
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.DesignTokens

/**
 * Search + sort inside watch history (Atlas order #2 feature 27).
 * Works on the entries already loaded (the history page loads more
 * as you scroll; search/sort apply to what is loaded, like the
 * existing sorted-within-loaded behaviour elsewhere). Newest is the
 * server order; oldest is its reverse — history entries carry no
 * timestamp of their own, only their section and position.
 */
enum class HistorySort { Newest, Oldest, Longest, Shortest, Title }

fun filterAndSortHistory(
    entries: List<HistoryEntry>,
    query: String,
    sort: HistorySort,
): List<HistoryEntry> {
    val q = query.trim()
    val filtered = if (q.isEmpty()) entries else entries.filter {
        it.title.contains(q, ignoreCase = true) ||
            it.author.contains(q, ignoreCase = true) ||
            it.section.contains(q, ignoreCase = true)
    }
    return when (sort) {
        HistorySort.Newest -> filtered
        HistorySort.Oldest -> filtered.reversed()
        HistorySort.Longest -> filtered.sortedByDescending {
            parseDurationSeconds(it.duration) ?: -1
        }
        HistorySort.Shortest -> filtered.sortedBy {
            parseDurationSeconds(it.duration) ?: Int.MAX_VALUE
        }
        HistorySort.Title -> filtered.sortedBy { it.title.lowercase() }
    }
}

/** True while history search/sort is on (Settings toggle, default on). */
@Composable
fun rememberHistorySearchEnabled(): Boolean = remember {
    org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<ExtensionManager>()
        ?.isEnabled(PreferenceKeys.HISTORY_SEARCH_ENABLED) != false
}

@Composable
fun HistorySearchBar(
    query: String,
    onQuery: (String) -> Unit,
    sort: HistorySort,
    onSort: (HistorySort) -> Unit,
    modifier: Modifier = Modifier,
) {
    val labels = listOf(
        HistorySort.Newest to R.string.history_sort_newest,
        HistorySort.Oldest to R.string.history_sort_oldest,
        HistorySort.Longest to R.string.history_sort_longest,
        HistorySort.Shortest to R.string.history_sort_shortest,
        HistorySort.Title to R.string.history_sort_title,
    )
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        .testTag("history-search-bar")) {
        BasicTextField(query, onQuery,
            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                .background(DesignTokens.Surface)
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .testTag("history-search-input"),
            textStyle = DesignTokens.text(16, 22), singleLine = true,
            decorationBox = { field ->
                Box(Modifier.fillMaxWidth()) {
                    if (query.isEmpty()) AppText(stringResource(R.string.history_search_hint),
                        size = 16, line = 22, color = DesignTokens.Secondary)
                    field()
                }
            })
        Spacer(Modifier.height(8.dp))
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
            labels.forEach { (value, res) ->
                val selected = value == sort
                Box(Modifier.padding(end = 8.dp).clip(RoundedCornerShape(16.dp))
                    .background(if (selected) DesignTokens.Link else DesignTokens.Surface)
                    .clickable(role = Role.RadioButton) { onSort(value) }
                    .padding(horizontal = 14.dp, vertical = 8.dp)
                    .testTag("history-sort-${value.name}"),
                    contentAlignment = Alignment.Center) {
                    AppText(stringResource(res), size = 14, line = 20,
                        color = if (selected) Color.White else DesignTokens.Secondary)
                }
            }
        }
    }
}
