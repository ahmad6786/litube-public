package com.hhst.youtubelite.library.presentation

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.home.presentation.PillButton
import com.hhst.youtubelite.library.FollowedPlaylist
import com.hhst.youtubelite.library.FollowedPlaylistStore
import com.hhst.youtubelite.ui.design.AppIcon
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.DesignTokens

/**
 * Followed playlists UI (mod.20 item 10). The store lives in
 * [FollowedPlaylistStore]; these composables are the entry point
 * (the Follow button) and the Library appearance (the section).
 *
 * The Follow button is deliberately NOT wired into the playlist
 * screen here — the integration step places [FollowPlaylistButton]
 * on the playlist screen (hero area or the playlist menu), passing
 * the loaded page's summary: id, title, owner as the channel name,
 * and the channel id when the screen knows it ("" otherwise — the
 * store and the auto-download worker both tolerate a blank channel
 * id). The Library section is already wired into YouScreen.kt.
 */

/** Follow / Following toggle for one playlist. Tapping it follows or unfollows at once. */
@Composable
fun FollowPlaylistButton(
    playlistId: String,
    title: String,
    channelName: String,
    channelId: String = "",
) {
    val context = LocalContext.current
    val store = remember { FollowedPlaylistStore(context) }
    var followed by remember(playlistId) { mutableStateOf(store.isFollowed(playlistId)) }
    val followLabel = stringResource(R.string.subs_follow_playlist)
    val followingLabel = stringResource(R.string.subs_following_playlist)
    PillButton(if (followed) followingLabel else followLabel) {
        if (followed) store.unfollow(playlistId)
        else store.follow(FollowedPlaylist(playlistId, title, channelName, channelId))
        followed = store.isFollowed(playlistId)
    }
}

/**
 * "Followed playlists" section for the Library: a header plus one row
 * per followed playlist (playlist icon, title, channel name, Unfollow
 * button). Most recently followed first. Tapping a row opens the
 * playlist through the existing playlist-loading path, so its videos
 * refresh on open. Renders nothing when the list is empty.
 */
@Composable
fun FollowedPlaylistsSection(
    followed: List<FollowedPlaylist>,
    onOpenPlaylist: (String) -> Unit,
    onUnfollow: (String) -> Unit,
) {
    val headerLabel = stringResource(R.string.subs_followed_playlists)
    val unfollowLabel = stringResource(R.string.subs_unfollow_playlist)
    if (followed.isEmpty()) return
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AppText(headerLabel, Modifier.weight(1f), size = 16, line = 22, weight = FontWeight.Medium)
        }
        for (playlist in followed.asReversed()) {
            Row(
                Modifier.fillMaxWidth()
                    .clickable(role = Role.Button) { onOpenPlaylist(playlist.id) }
                    .testTag("library-followed-playlist-${playlist.id}")
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                AppIcon(AppIcon.Playlist)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    AppText(playlist.title, size = 14, line = 20, weight = FontWeight.Medium, maxLines = 1)
                    if (playlist.channelName.isNotBlank()) {
                        AppText(playlist.channelName, size = 12, line = 18, color = DesignTokens.Secondary, maxLines = 1)
                    }
                }
                Box(
                    Modifier.clip(RoundedCornerShape(8.dp))
                        .clickable(role = Role.Button) { onUnfollow(playlist.id) }
                        .padding(horizontal = 12.dp, vertical = 6.dp),
                ) {
                    AppText(unfollowLabel, size = 14, line = 20, weight = FontWeight.Medium)
                }
            }
        }
    }
}
