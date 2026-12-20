package com.hhst.youtubelite.player.local

import android.content.Context
import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import com.hhst.youtubelite.player.PlaybackActivity
import com.hhst.youtubelite.player.additions.LocalPlaybackRequest
import com.hhst.youtubelite.player.additions.LocalSubtitles
import com.hhst.youtubelite.watch.presentation.WatchPlayer

/**
 * The app's own player, opened on a downloaded file. Same surface, same menus,
 * same gestures as the streaming player: a downloaded video is not a special
 * case any more, it just plays here instead of leaving for another app.
 */
class LocalPlayerActivity : PlaybackActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val request = requestFrom(intent)
        if (request == null) {
            finish()
            return
        }
        // mod.62: a local playlist queue, when one was handed over.
        val queue = com.hhst.youtubelite.player.additions.LocalPlaylistSession.take()
        if (queue != null && queue.size > 1) {
            playerViewModel.openLocalPlaylist(queue)
        } else {
            playerViewModel.openLocalFile(request)
        }
        setContent {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                WatchPlayer(
                    Modifier.fillMaxSize(),
                    {
                        // Leaving the player stops the video here; it must not keep
                        // playing in the background after the screen is gone.
                        playerViewModel.closeLocalPlayer()
                        finish()
                    },
                )
            }
        }
    }

    override fun onDestroy() {
        playerViewModel.closeLocalPlayer()
        super.onDestroy()
    }

    private fun requestFrom(intent: Intent?): LocalPlaybackRequest? {
        if (intent == null) return null
        val uri = intent.getStringExtra(EXTRA_URI) ?: return null
        val path = intent.getStringExtra(EXTRA_PATH)
        val videoId = intent.getStringExtra(EXTRA_VIDEO_ID)
            ?: path?.hashCode()?.toString() ?: uri.hashCode().toString()
        return LocalSubtitles.request(
            uri = uri,
            path = path,
            videoId = videoId,
            title = intent.getStringExtra(EXTRA_TITLE).orEmpty(),
            author = intent.getStringExtra(EXTRA_AUTHOR),
            durationMs = intent.getLongExtra(EXTRA_DURATION, 0L),
            startPositionMs = intent.getLongExtra(EXTRA_START, -1L).takeIf { it >= 0L },
        )
    }

    companion object {
        private const val EXTRA_URI = "local_uri"
        private const val EXTRA_PATH = "local_path"
        private const val EXTRA_VIDEO_ID = "local_video_id"
        private const val EXTRA_TITLE = "local_title"
        private const val EXTRA_AUTHOR = "local_author"
        private const val EXTRA_DURATION = "local_duration"
        private const val EXTRA_START = "local_start"

        fun launch(context: Context, request: LocalPlaybackRequest) {
            val intent = Intent(context, LocalPlayerActivity::class.java).apply {
                putExtra(EXTRA_URI, request.uri)
                putExtra(EXTRA_PATH, request.path)
                putExtra(EXTRA_VIDEO_ID, request.videoId)
                putExtra(EXTRA_TITLE, request.title)
                putExtra(EXTRA_AUTHOR, request.author)
                putExtra(EXTRA_DURATION, request.durationMs)
                putExtra(EXTRA_START, request.startPositionMs ?: -1L)
            }
            context.startActivity(intent)
        }
    }
}
