package com.hhst.youtubelite.mod69

import com.hhst.youtubelite.downloader.core.CompletionKind
import com.hhst.youtubelite.downloader.core.DownloadPhase
import com.hhst.youtubelite.downloader.core.DownloadStatus
import com.hhst.youtubelite.downloader.core.FileAvailability
import com.hhst.youtubelite.downloader.ui.DownloadItemUiState
import com.hhst.youtubelite.downloader.ui.DownloadPresentation
import com.hhst.youtubelite.downloader.ui.DownloadRowAction
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** mod.69: description/comments row actions, finished downloads only. */
class Mod69DescriptionCommentsTest {
    private fun item(phase: DownloadPhase, status: DownloadStatus, videoId: String = "abcdefghijk") =
        DownloadItemUiState(
            taskId = "t", videoId = videoId, title = "T", author = "A",
            thumbnailUrl = null, phase = phase, status = status,
            fileAvailability = FileAvailability.EXISTS,
            completion = CompletionKind.NONE, fullyDownloaded = phase == DownloadPhase.COMPLETE,
        )

    @Test fun finishedDownloadOffersDescriptionAndComments() {
        val actions = DownloadPresentation.actionsFor(
            item(DownloadPhase.COMPLETE, DownloadStatus.PAUSED))
        assertTrue(DownloadRowAction.DESCRIPTION in actions)
        assertTrue(DownloadRowAction.COMMENTS in actions)
    }

    @Test fun unfinishedDownloadDoesNotOfferThem() {
        val actions = DownloadPresentation.actionsFor(
            item(DownloadPhase.TRANSFER, DownloadStatus.RUNNING))
        assertFalse(DownloadRowAction.DESCRIPTION in actions)
        assertFalse(DownloadRowAction.COMMENTS in actions)
    }

    @Test fun blankVideoIdDoesNotOfferThem() {
        val actions = DownloadPresentation.actionsFor(
            item(DownloadPhase.COMPLETE, DownloadStatus.PAUSED, videoId = ""))
        assertFalse(DownloadRowAction.DESCRIPTION in actions)
        assertFalse(DownloadRowAction.COMMENTS in actions)
    }
}
