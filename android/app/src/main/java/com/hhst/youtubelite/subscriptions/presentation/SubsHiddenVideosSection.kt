package com.hhst.youtubelite.subscriptions.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.dearrow.VideoArtwork
import com.hhst.youtubelite.subscriptions.additions.HiddenVideosStore
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.DesignTokens

/**
 * Hidden videos (mod.20 item 3): the videos hidden from the
 * Subscriptions feed with the long-press sheet's "Hide video" row.
 * Each row shows the video (thumbnail, title, channel) with a Restore
 * button that puts it back in the feed. The section reads its own
 * store and refreshes itself after a restore, then calls [onChanged]
 * so the host can re-read the feed state too.
 *
 * NOT wired into SettingsScreen.kt here — the integration step places
 * this section on the Mod additions page, passing the store and a
 * refresh callback.
 */
@Composable
fun SubsHiddenVideosSection(store: HiddenVideosStore, onChanged: () -> Unit, modifier: Modifier = Modifier) {
    var hidden by remember { mutableStateOf(store.hiddenVideos()) }
    Column(modifier.fillMaxWidth()) {
        AppText(stringResource(R.string.subs_hidden_videos),
            Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp),
            size = 16, line = 22, weight = FontWeight.Bold)
        if (hidden.isEmpty()) {
            AppText(stringResource(R.string.subs_hidden_videos_empty),
                Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 12.dp),
                size = 14, line = 20, color = DesignTokens.Secondary)
        } else {
            hidden.forEach { video ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    VideoArtwork(video.id, video.artwork,
                        Modifier.size(96.dp, 54.dp).clip(RoundedCornerShape(8.dp)))
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        AppText(video.title.ifBlank { video.id }, size = 14, line = 18,
                            weight = FontWeight.Medium, maxLines = 2)
                        if (video.author.isNotBlank()) {
                            AppText(video.author, Modifier.padding(top = 2.dp), size = 12, line = 16,
                                color = DesignTokens.Secondary, maxLines = 1)
                        }
                    }
                    AppText(stringResource(R.string.subs_restore),
                        Modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) {
                            store.restore(video.id)
                            hidden = store.hiddenVideos()
                            onChanged()
                        }.padding(horizontal = 12.dp, vertical = 6.dp)
                            .testTag("subs-hidden-restore-${video.id}"),
                        size = 14, line = 20, color = DesignTokens.Link)
                }
            }
        }
    }
}
