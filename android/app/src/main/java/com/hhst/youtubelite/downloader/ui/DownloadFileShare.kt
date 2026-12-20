package com.hhst.youtubelite.downloader.ui

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import com.hhst.youtubelite.downloader.additions.DownloadExtrasLogic
import com.hhst.youtubelite.downloader.io.DownloadPublishedUris

/** Builds a share Intent that actually grants FileProvider read to the chosen app. */
object DownloadFileShare {

    fun parseOpenable(raw: String?): Uri? {
        if (!DownloadPublishedUris.isOpenable(raw)) return null
        return runCatching { Uri.parse(raw) }.getOrNull()
    }

    fun viewIntent(uri: Uri, mime: String = "*/*"): Intent =
        Intent(Intent.ACTION_VIEW)
            .setDataAndType(uri, mime)
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)

    fun sendIntent(uri: Uri, title: String): Intent {
        return Intent(Intent.ACTION_SEND).apply {
            type = "*/*"
            clipData = ClipData.newRawUri(title, uri)
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TITLE, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /**
     * mod.62, suggestion 35: share the downloaded file itself — every
     * published file of the download (video/audio plus its subtitle or
     * cover when present), with the real mime type so the right apps
     * offer themselves, and the size in the title so a huge file is
     * never sent by surprise. The originals stay exactly where they are.
     */
    fun sendFilesIntent(uris: List<Uri>, title: String, audioOnly: Boolean): Intent {
        val mime = DownloadExtrasLogic.shareMime(uris.firstOrNull()?.toString(), audioOnly)
        if (uris.size <= 1) {
            val uri = uris.first()
            return Intent(Intent.ACTION_SEND).apply {
                type = mime
                clipData = ClipData.newRawUri(title, uri)
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_TITLE, title)
                putExtra(Intent.EXTRA_TEXT, title)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }
        return Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = mime
            val clip = ClipData.newRawUri(title, uris.first())
            uris.drop(1).forEach { clip.addItem(ClipData.Item(it)) }
            clipData = clip
            putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(uris))
            putExtra(Intent.EXTRA_TITLE, title)
            putExtra(Intent.EXTRA_TEXT, title)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun grantsRead(flags: Int, hasClipData: Boolean): Boolean {
        val granted = flags and Intent.FLAG_GRANT_READ_URI_PERMISSION
        return granted == Intent.FLAG_GRANT_READ_URI_PERMISSION && hasClipData
    }
}
