package com.hhst.youtubelite.extension

/**
 * mod.64, third approved batch — the pure logic behind suggestions
 * 36 (scheduled backup into a chosen folder), 37 (preview before
 * restore), 38 (OPML import) and 40 (icon shortcuts). Kept free of
 * Android types so the unit tests can pin every rule: rotation never
 * deletes anything but our own dated copies, the preview counts are
 * computed from the two backups alone, OPML duplicates are marked
 * and never re-added, and the shortcut selection defaults to all.
 */

// --- 36: scheduled external backup ---

object ExternalBackup {
    /** File name prefix of our copies in the chosen folder. Rotation
     *  only ever touches files with this prefix and a .json suffix. */
    const val FILE_PREFIX = "litube-backup-"

    /** Period index -> days between copies. Unknown index = daily. */
    fun periodDays(index: Int): Long = when (index) {
        1 -> 3L
        2 -> 7L
        else -> 1L
    }

    fun fileName(stamp: String): String = "$FILE_PREFIX$stamp.json"

    /**
     * Which existing files rotation deletes: our dated copies sorted
     * newest first (the stamp in the name sorts chronologically),
     * everything past [keep]. Foreign files are never returned.
     */
    fun rotationVictims(names: List<String>, keep: Int): List<String> {
        val ours = names
            .filter { it.startsWith(FILE_PREFIX) && it.endsWith(".json") }
            .sortedDescending()
        return ours.drop(keep.coerceAtLeast(1))
    }

    /** "epochMillis|ok" / "epochMillis|failed" -> (millis, ok), or null. */
    fun parseLast(value: String): Pair<Long, Boolean>? {
        val parts = value.split("|")
        if (parts.size != 2) return null
        val millis = parts[0].toLongOrNull() ?: return null
        if (millis <= 0L) return null
        return millis to (parts[1] == "ok")
    }
}

// --- 37: preview before restore ---

/** What the restore preview shows, computed from backup vs current. */
data class BackupPreview(
    /** When the backup was written (epoch millis), null for old backups. */
    val exportedAt: Long?,
    /** Subscriptions in the backup (directory, else channel order). */
    val channelCount: Int,
    /** Channel groups in the backup. */
    val groupCount: Int,
    /** Watched videos recorded in the backup. */
    val watchedCount: Int,
    /** Auto-download channels in the backup. */
    val autoDownloadCount: Int,
    /** Settings whose value would actually change. */
    val changedSettings: Int,
    /** Settings carried by the backup in total. */
    val totalSettings: Int,
    /** Download settings (Wi-Fi/quality/connections) that would change. */
    val changedDownloadSettings: Int,
    val hasSettings: Boolean,
    val hasSubscriptions: Boolean,
    val hasDownloads: Boolean,
)

object BackupPreviewLogic {
    fun preview(backup: SettingsBackupData, current: SettingsBackupData): BackupPreview {
        val backupPrefs = backup.preferences.orEmpty()
        val currentPrefs = current.preferences.orEmpty()
        val changed = backupPrefs.count { (key, value) -> currentPrefs[key] != value }
        val subs = backup.subscriptions
        val channels = subs?.channelDirectory?.size
            ?: subs?.channelOrder?.size ?: 0
        var downloadChanged = 0
        backup.download?.let { d ->
            val c = current.download
            if (d.wifiOnly != null && d.wifiOnly != c?.wifiOnly) downloadChanged++
            if (d.maxConnections != null && d.maxConnections != c?.maxConnections) downloadChanged++
            if (d.defaultQuality != null && d.defaultQuality != c?.defaultQuality) downloadChanged++
        }
        return BackupPreview(
            exportedAt = backup.exportedAt,
            channelCount = channels,
            groupCount = subs?.channelGroups?.size ?: 0,
            watchedCount = subs?.watchedVideoIds?.size ?: 0,
            autoDownloadCount = subs?.autoDownloadChannels?.size ?: 0,
            changedSettings = changed,
            totalSettings = backupPrefs.size,
            changedDownloadSettings = downloadChanged,
            hasSettings = backup.preferences != null || backup.hapticStrength != null,
            hasSubscriptions = subs != null,
            hasDownloads = backup.download != null,
        )
    }
}

// --- 38: OPML import ---

data class OpmlChannel(
    val channelId: String,
    val name: String,
    /** Already in the subscribed-channel directory: shown marked and
     *  never re-added. */
    val alreadySubscribed: Boolean,
)

object OpmlImport {
    const val MAX_CHANNELS = 500

    private val outlineTag = Regex("""<outline\b[^>]*>""", RegexOption.IGNORE_CASE)
    private val channelIdInUrl = Regex("""(?:channel_id=|/channel/)(UC[A-Za-z0-9_-]{10,})""")

    private fun attr(tag: String, name: String): String? {
        val match = Regex("""\b$name\s*=\s*"([^"]*)"|\b$name\s*=\s*'([^']*)'""",
            RegexOption.IGNORE_CASE).find(tag) ?: return null
        return (match.groupValues[1].ifEmpty { match.groupValues[2] })
            .let { decodeEntities(it) }.trim().takeIf { it.isNotEmpty() }
    }

    private fun decodeEntities(text: String): String = text
        .replace("&quot;", "\"").replace("&#39;", "'").replace("&apos;", "'")
        .replace("&lt;", "<").replace("&gt;", ">")
        .replace(Regex("""&#(\d+);""")) { m ->
            m.groupValues[1].toIntOrNull()?.let { code ->
                runCatching { String(Character.toChars(code)) }.getOrNull()
            } ?: m.value
        }
        .replace("&amp;", "&")

    /**
     * Channels in an OPML file (YouTube / NewPipe / FreeTube export
     * shape: outline elements whose xmlUrl carries channel_id=UC…
     * or whose htmlUrl is a /channel/UC… link). Category outlines
     * (no channel id) are skipped, duplicates inside the file keep
     * the first name, and anything already subscribed is marked.
     * Nothing is ever removed by an import — this only reads.
     */
    fun parse(text: String, subscribedIds: Set<String>): List<OpmlChannel> {
        val seen = mutableSetOf<String>()
        val channels = mutableListOf<OpmlChannel>()
        for (match in outlineTag.findAll(text)) {
            if (channels.size >= MAX_CHANNELS) break
            val tag = match.value
            val xmlUrl = attr(tag, "xmlUrl").orEmpty()
            val htmlUrl = attr(tag, "htmlUrl").orEmpty()
            val id = channelIdInUrl.find(xmlUrl)?.groupValues?.get(1)
                ?: channelIdInUrl.find(htmlUrl)?.groupValues?.get(1)
                ?: continue
            if (!seen.add(id)) continue
            val name = attr(tag, "title") ?: attr(tag, "text") ?: id
            channels += OpmlChannel(id, name.take(120), id in subscribedIds)
        }
        return channels
    }

    /** The channels an import would actually add from a selection. */
    fun toAdd(channels: List<OpmlChannel>, selectedIds: Set<String>): List<OpmlChannel> =
        channels.filter { it.channelId in selectedIds && !it.alreadySubscribed }
}

// --- 40: icon shortcuts ---

enum class ShortcutId(val key: String) {
    SUBSCRIPTIONS("subs"),
    DOWNLOADS("downloads"),
    SEARCH("search"),
    CONTINUE("continue"),
}

object ShortcutSelection {
    /** All four, the default when nothing was ever chosen. */
    val ALL: List<ShortcutId> = ShortcutId.entries.toList()

    /** Stored comma list -> chosen shortcuts, in the fixed display
     *  order. "" (never chosen) means all; an explicit empty choice
     *  is stored as "none" so it does not fall back to all. */
    fun parse(stored: String?): List<ShortcutId> {
        val value = stored?.trim().orEmpty()
        if (value.isEmpty()) return ALL
        if (value == "none") return emptyList()
        val chosen = value.split(",").map { it.trim() }.toSet()
        return ALL.filter { it.key in chosen }
    }

    fun encode(chosen: List<ShortcutId>): String =
        if (chosen.isEmpty()) "none" else ALL.filter { it in chosen }.joinToString(",") { it.key }

    /** Toggle one shortcut in the selection, keeping display order. */
    fun toggled(current: List<ShortcutId>, id: ShortcutId): List<ShortcutId> =
        if (id in current) current - id else ALL.filter { it in current || it == id }
}
