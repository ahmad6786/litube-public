package com.hhst.youtubelite.core

import java.io.File

/**
 * mod.38: "clear cache" reported success without saying what it did, so he had
 * no way to tell whether it worked. These are the arithmetic pieces: how big a
 * set of directories is, and how to write that size for the status line.
 */
object CacheClearReport {

    /** Total bytes of the given files and directories (recursive). Missing paths count as zero. */
    fun sizeOf(vararg roots: File?): Long = roots.sumOf { root -> sizeOf(root) }

    fun sizeOf(root: File?): Long {
        if (root == null || !root.exists()) return 0L
        if (root.isFile) return root.length().coerceAtLeast(0L)
        val files = root.listFiles() ?: return 0L
        return files.sumOf { sizeOf(it) }
    }

    /** Bytes cleared, never negative when a path grew while the clear ran. */
    fun freed(before: Long, after: Long): Long = (before - after).coerceAtLeast(0L)

    /** "0 B", "812 KB", "42.3 MB", "1.4 GB" - short enough for the status line. */
    fun formatBytes(bytes: Long): String {
        val value = bytes.coerceAtLeast(0L)
        if (value < 1024L) return "$value B"
        val units = listOf("KB", "MB", "GB", "TB")
        var size = value.toDouble() / 1024.0
        var unit = 0
        while (size >= 1024.0 && unit < units.lastIndex) {
            size /= 1024.0
            unit++
        }
        val rounded = Math.round(size * 10.0) / 10.0
        val text = if (rounded >= 100.0 || rounded == rounded.toLong().toDouble()) {
            rounded.toLong().toString()
        } else {
            String.format(java.util.Locale.US, "%.1f", rounded)
        }
        return "$text ${units[unit]}"
    }
}
