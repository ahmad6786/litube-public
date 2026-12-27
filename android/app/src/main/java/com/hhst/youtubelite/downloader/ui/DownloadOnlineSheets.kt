package com.hhst.youtubelite.downloader.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.hhst.youtubelite.R
import com.hhst.youtubelite.comments.openCommentLink
import com.hhst.youtubelite.comments.presentation.CommentsPanel
import com.hhst.youtubelite.comments.presentation.CommentsViewModel
import com.hhst.youtubelite.comments.presentation.bindCommentNotices
import com.hhst.youtubelite.data.media.ContentRepositories
import com.hhst.youtubelite.navigation.ContentLink
import com.hhst.youtubelite.navigation.openContentLink
import com.hhst.youtubelite.player.additions.DownloadedVideoOpener
import com.hhst.youtubelite.player.surface.PlayerModalSheet
import com.hhst.youtubelite.ui.components.AppTextButton
import com.hhst.youtubelite.watch.presentation.WatchDescription
import kotlinx.coroutines.launch
import org.koin.compose.koinInject

/**
 * mod.69: description and comments for a downloaded video, fetched on
 * the tap while online and never saved on the device (Ahmad's explicit
 * correction: he does not want the description downloaded). Both read
 * by video id only, the same sources the watch page uses; nothing here
 * touches the download path, its records, or artwork.
 */

private sealed interface DescriptionState {
    data object Loading : DescriptionState
    data class Ready(val text: String) : DescriptionState
    data object Failed : DescriptionState
}

@Composable
fun DownloadDescriptionSheet(item: DownloadItemUiState, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val repositories: ContentRepositories = koinInject()
    var attempt by remember(item.videoId) { mutableIntStateOf(0) }
    var state by remember(item.videoId) { mutableStateOf<DescriptionState>(DescriptionState.Loading) }
    LaunchedEffect(item.videoId, attempt) {
        state = DescriptionState.Loading
        state = try {
            // Fresh read, bypassing the watch cache: the description is
            // shown once and kept nowhere on the device.
            val page = repositories.watch.watchFresh(item.videoId)
            DescriptionState.Ready(page.video.description)
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            DescriptionState.Failed
        }
    }
    PlayerModalSheet(onDismiss = onDismiss) {
        Column(
            Modifier.fillMaxWidth().heightIn(max = 560.dp)
                .verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
        ) {
            Text(
                item.shownTitle,
                fontSize = 16.sp, lineHeight = 22.sp, fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            item.author?.takeIf { it.isNotBlank() }?.let {
                Text(
                    it, Modifier.padding(top = 4.dp),
                    fontSize = 13.sp, lineHeight = 18.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Spacer(Modifier.height(12.dp))
            when (val current = state) {
                DescriptionState.Loading -> Box(
                    Modifier.fillMaxWidth().padding(vertical = 24.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }
                DescriptionState.Failed -> {
                    Text(
                        stringResource(R.string.download_description_failed),
                        fontSize = 14.sp, lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    AppTextButton(onClick = { attempt++ }) {
                        Text(stringResource(R.string.retry))
                    }
                }
                is DescriptionState.Ready -> if (current.text.isBlank()) {
                    Text(
                        stringResource(R.string.download_description_empty),
                        fontSize = 14.sp, lineHeight = 20.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    val copied = stringResource(R.string.download_description_copied)
                    WatchDescription(
                        text = current.text,
                        onTimestamp = { seconds ->
                            // A chapter mark opens the downloaded file
                            // itself at that second, offline.
                            val opened = DownloadedVideoOpener.open(
                                context, item.videoId, item.shownTitle, item.author,
                                item.publishedUris, startMs = seconds * 1000,
                            )
                            if (opened) onDismiss()
                        },
                        onLink = { url -> openDescriptionLink(context, url) },
                    )
                    AppTextButton(onClick = {
                        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE)
                            as? ClipboardManager
                        clipboard?.setPrimaryClip(
                            ClipData.newPlainText(item.shownTitle, current.text))
                        Toast.makeText(context, copied, Toast.LENGTH_SHORT).show()
                    }) {
                        Text(stringResource(R.string.download_description_copy))
                    }
                }
            }
        }
    }
}

/** Same routing as the watch page: YouTube links stay in the app,
 *  anything else opens in the browser. */
private fun openDescriptionLink(context: Context, url: String) {
    val link = ContentLink.parse(url)
    if (link != null && context.openContentLink(url)) return
    if (link == null && android.net.Uri.parse(url).scheme?.lowercase() in setOf("http", "https")) {
        runCatching {
            context.startActivity(
                Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url))
                    .addCategory(Intent.CATEGORY_BROWSABLE))
        }
    }
}

/**
 * The watch page's own comments panel for this video id. Loading starts
 * when the panel opens (the tap), nothing is prefetched or stored, and
 * offline the panel shows its own failure and retry state.
 */
@Composable
fun DownloadCommentsHost(item: DownloadItemUiState, onClose: () -> Unit) {
    val context = LocalContext.current
    val repositories: ContentRepositories = koinInject()
    val model = remember(item.videoId) {
        CommentsViewModel(repositories.comments(), SavedStateHandle(), item.videoId)
    }
    DisposableEffect(model) {
        val activity = context as? androidx.activity.ComponentActivity
        val job = activity?.bindCommentNotices(model)
        val navJob = activity?.let {
            // Comment links route exactly as on the watch page.
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Main).launch {
                model.navigationRequests.collect { request ->
                    if (request is com.hhst.youtubelite.comments.domain.CommentNavigationRequest.OpenLink) {
                        it.openCommentLink(request.link)
                    }
                }
            }
        }
        onDispose {
            job?.cancel()
            navJob?.cancel()
            model.dispose()
        }
    }
    val state by model.uiState.collectAsStateWithLifecycle()
    Box(
        Modifier.fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout)),
    ) {
        CommentsPanel(
            state = state,
            commentCount = state.total,
            onAction = model::onAction,
            onClose = onClose,
        )
    }
}
