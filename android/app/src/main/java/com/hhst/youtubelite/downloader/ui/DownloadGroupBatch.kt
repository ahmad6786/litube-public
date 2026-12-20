package com.hhst.youtubelite.downloader.ui

import com.hhst.youtubelite.downloader.core.BatchSnapshot
import com.hhst.youtubelite.downloader.core.BatchSource
import com.hhst.youtubelite.downloader.core.DownloadConfig
import com.hhst.youtubelite.downloader.core.DownloadRequest

/**
 * Group batch downloads (mod.20 item 8): one confirmation-sheet batch
 * for a whole channel group — every unwatched video of every channel
 * in the group, in one batch, through the same sheet a single
 * download uses (DownloadUi.showBatchConfirm).
 *
 * Which videos go in is decided by the Subscriptions ViewModel (it
 * owns the feed, the watched set and the filters); this only shapes
 * the batch. A group spans channels, so no per-channel download
 * quality applies — the batch uses the user's default config, and the
 * sheet lets him change quality for the whole batch, exactly like
 * the per-channel batch does when no channel quality is set. The
 * 500-item cap lives in the ViewModel's selection (the same cap as
 * the per-channel batch, and the same bound DownloadSnapshotGuard
 * enforces), not here.
 */
object DownloadGroupBatch {
    fun snapshot(groupName: String, videos: List<DownloadRequest>): BatchSnapshot =
        BatchSnapshot(
            source = BatchSource.VIDEO,
            name = groupName,
            items = videos,
            config = DownloadConfig(),
        )
}
