package com.hhst.youtubelite.player.additions

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.extractor.Chapter
import com.hhst.youtubelite.player.surface.PlayerUi
import com.hhst.youtubelite.ui.YoutubeThumb

/**
 * Seek-bar thumbnail preview (Atlas order #2 feature 11).
 *
 * Storyboard sprite sheets are not exposed by the player response
 * this app parses (no storyboard spec reaches the player state), so
 * the preview uses the best thumbnail data that IS available:
 *  1. the nearest chapter's preview image at or before the target
 *     time, when chapters carry one;
 *  2. otherwise YouTube's public per-video frames `1.jpg` / `2.jpg` /
 *     `3.jpg` (taken around 25% / 50% / 75% of the video), choosing
 *     the nearest third, with `hqdefault.jpg` as fallback.
 * It is therefore an approximate preview, not a frame-accurate
 * storyboard — stated plainly so nobody mistakes it for one.
 */
object SeekPreview {
    fun thumbnailUrl(videoId: String?, targetMs: Long, durationMs: Long, chapters: List<Chapter>): String? {
        val chapter = chapters
            .filter { !it.previewUrl.isNullOrBlank() && it.startSeconds.toLong() * 1000 <= targetMs }
            .maxByOrNull { it.startSeconds }
        if (chapter != null) return chapter.previewUrl
        val id = videoId?.takeIf { it.isNotBlank() } ?: return null
        val fraction = if (durationMs > 0) targetMs.toFloat() / durationMs else 0f
        val frame = when {
            fraction < 0.375f -> 1
            fraction < 0.625f -> 2
            else -> 3
        }
        return "https://i.ytimg.com/vi/$id/$frame.jpg"
    }

    fun fallbackUrl(videoId: String?): String? =
        videoId?.takeIf { it.isNotBlank() }?.let { "https://i.ytimg.com/vi/$it/hqdefault.jpg" }
}

/** True while the seek preview feature is on. */
@Composable
fun rememberSeekPreviewEnabled(): Boolean = remember {
    org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<ExtensionManager>()
        ?.isEnabled(PreferenceKeys.SEEK_PREVIEW_ENABLED) != false
}

/** Thumbnail + target time, shown above the seek bar while scrubbing. */
@Composable
fun SeekPreviewBubble(
    videoId: String?,
    targetMs: Long,
    durationMs: Long,
    chapters: List<Chapter>,
    modifier: Modifier = Modifier,
) {
    val url = SeekPreview.thumbnailUrl(videoId, targetMs, durationMs, chapters)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(PlayerUi.HintBg)
            .border(0.5.dp, PlayerUi.GlassStroke, RoundedCornerShape(10.dp))
            .padding(4.dp)
            .testTag("player-seek-preview"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(Modifier.size(width = 128.dp, height = 72.dp).clip(RoundedCornerShape(6.dp))) {
            YoutubeThumb(
                url = url,
                fallbackUrl = SeekPreview.fallbackUrl(videoId),
                modifier = Modifier.size(width = 128.dp, height = 72.dp),
            )
        }
        Text(
            PlayerUi.formatTime(targetMs),
            color = Color.White, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 2.dp),
        )
    }
}
