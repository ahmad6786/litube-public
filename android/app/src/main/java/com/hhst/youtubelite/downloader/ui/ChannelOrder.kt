package com.hhst.youtubelite.downloader.ui

import android.content.Context

/**
 * The order the user put the channels in, kept between opens. Channels are
 * identified by name — the download record stores the channel name as text —
 * so a channel that is renamed starts again at the end, and one that is
 * removed simply drops out of the saved list.
 */
object ChannelOrder {

    private const val PREFS = "litube_channel_order"
    private const val KEY = "order"

    fun saved(context: Context): List<String> =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .getString(KEY, null)
            ?.split('\n')
            ?.filter { it.isNotBlank() }
            ?: emptyList()

    /** Saved order first, then any channel that has no place yet, as it came. */
    fun apply(context: Context, groups: List<DownloadChannelGroup>): List<DownloadChannelGroup> {
        val saved = saved(context)
        if (saved.isEmpty()) return groups
        val byName = groups.associateBy { it.channelName }
        val ordered = saved.mapNotNull { byName[it] }.toMutableList()
        ordered += groups.filterNot { it.channelName in saved }
        return ordered
    }

    /** Moves one channel up (-1) or down (+1) and keeps the new order. */
    fun move(
        context: Context,
        groups: List<DownloadChannelGroup>,
        channelName: String,
        delta: Int,
    ): List<DownloadChannelGroup> {
        val index = groups.indexOfFirst { it.channelName == channelName }
        if (index < 0) return groups
        val target = index + delta
        if (target !in groups.indices) return groups
        val moved = groups.toMutableList()
        val item = moved.removeAt(index)
        moved.add(target, item)
        save(context, moved)
        return moved
    }

    fun save(context: Context, groups: List<DownloadChannelGroup>) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY, groups.joinToString("\n") { it.channelName })
            .apply()
    }
}
