package com.hhst.youtubelite.player.additions

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.net.toUri

/**
 * "Open in external player": hands whatever the app is playing to another app
 * (VLC and friends) through the normal system chooser. A local file travels as
 * a granted content URI; a stream travels as its URL.
 */
object ExternalPlayerLauncher {

    fun open(context: Context, uriText: String?, title: String? = null): Boolean {
        if (uriText.isNullOrBlank()) return false
        val uri = uriText.toUri()
        val local = uri.scheme == "content" || uri.scheme == "file"
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "video/*")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            if (!title.isNullOrBlank()) putExtra(Intent.EXTRA_TITLE, title)
            if (local) clipData = ClipData.newRawUri(title ?: "video", uri)
        }
        return runCatching {
            context.startActivity(Intent.createChooser(intent, null))
            true
        }.getOrDefault(false)
    }

    fun isLocal(uriText: String?): Boolean {
        if (uriText.isNullOrBlank()) return false
        val uri: Uri = uriText.toUri()
        return uri.scheme == "content" || uri.scheme == "file"
    }
}
