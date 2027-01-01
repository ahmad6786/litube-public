package com.hhst.youtubelite.extension

import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/**
 * mod.65, fourth (last) approved batch — the pure logic behind
 * suggestions 42 (swipe actions on video cards), 46 (app lock),
 * 47 (start screen) and 50 (manual Wi-Fi sync). Kept free of Android
 * types where possible so the unit tests can pin every rule: the PIN
 * is only ever stored as a salted PBKDF2 hash, the lock re-arms only
 * on a fresh open or after the chosen idle time, the start screen
 * defaults to Home exactly as before, and a sync payload is the same
 * shape the Windows version's own backup import already accepts.
 */

// --- 42: swipe actions on video cards ---

/** What a card swipe does. The ordinal is the stored setting value.
 *  PLAYLIST (mod.71) is appended last so every stored value from
 *  earlier versions keeps its meaning. */
enum class SwipeCardAction {
    NONE, HIDE, WATCHED, WATCH_LATER, DOWNLOAD, PLAYLIST;

    companion object {
        fun of(index: Int): SwipeCardAction =
            entries.getOrElse(index) { NONE }
    }
}

/**
 * mod.71: which swipe direction a playlist target belongs to. There
 * are four independent slots — Subscriptions right/left and Home
 * right/left — and each can save into its own playlist.
 */
enum class SwipePlaylistSlot(val key: String) {
    SUBS_RIGHT("subs_right"),
    SUBS_LEFT("subs_left"),
    HOME_RIGHT("home_right"),
    HOME_LEFT("home_left");

    val isLeft: Boolean get() = this == SUBS_LEFT || this == HOME_LEFT

    companion object {
        fun of(index: Int): SwipePlaylistSlot =
            entries.getOrElse(index) { SUBS_LEFT }
    }
}

/**
 * mod.71: where a PLAYLIST swipe saves. [DownloadLater] is the shared
 * «التحميل لاحقًا» playlist (the left-swipe default, renameable, made
 * fresh and empty the first time it is needed or from Settings).
 * [Existing] is a playlist that already exists (picked, or a new one
 * already created from Settings). [PendingNew] is a new playlist
 * named in Settings whose creation has not happened yet; the first
 * swipe creates it. The stored form is one string per slot.
 */
sealed interface SwipePlaylistTarget {
    data object DownloadLater : SwipePlaylistTarget
    data class Existing(val id: String, val title: String) : SwipePlaylistTarget
    data class PendingNew(val title: String) : SwipePlaylistTarget

    fun encode(): String = when (this) {
        DownloadLater -> ""
        is Existing -> "id:$id\t$title"
        is PendingNew -> "new:$title"
    }

    /** The name shown while dragging and in Settings. */
    fun displayTitle(downloadLaterTitle: String): String = when (this) {
        DownloadLater -> downloadLaterTitle
        is Existing -> title.ifBlank { downloadLaterTitle }
        is PendingNew -> title.ifBlank { downloadLaterTitle }
    }

    companion object {
        fun decode(stored: String): SwipePlaylistTarget = when {
            stored.startsWith("id:") -> {
                val rest = stored.removePrefix("id:")
                val id = rest.substringBefore('\t').trim()
                val title = rest.substringAfter('\t', "").trim()
                if (id.isEmpty()) DownloadLater else Existing(id, title)
            }
            stored.startsWith("new:") -> {
                val title = stored.removePrefix("new:").trim()
                if (title.isEmpty()) DownloadLater else PendingNew(title)
            }
            else -> DownloadLater
        }
    }
}

object SwipePlaylistLogic {
    /** The fresh playlist's name until Ahmad renames it. */
    const val DOWNLOAD_LATER_DEFAULT_TITLE = "التحميل لاحقًا"

    /**
     * The one-time mod.71 move: a left swipe that was set to Watch
     * Later becomes Save-to-playlist (into «التحميل لاحقًا»). Any
     * other stored choice — including an explicit Nothing — is the
     * user's and stays exactly as it was. A left swipe with nothing
     * stored at all takes the new default in ExtensionManager.
     */
    fun migratedLeftAction(stored: Int?): Int? =
        if (stored == SwipeCardAction.WATCH_LATER.ordinal) {
            SwipeCardAction.PLAYLIST.ordinal
        } else {
            stored
        }

    /** A playlist name is usable when it has visible text; capped so
     *  a pasted essay never becomes a playlist title. */
    fun cleanTitle(raw: String): String = raw.trim().take(100)
}

object SwipeCardLogic {
    /** A swipe must travel this far (dp) before it can fire, so a
     *  scrolling finger never triggers it by accident. */
    const val THRESHOLD_DP = 96f

    /** Which action a finished drag fires: null = too short / none. */
    fun actionForDrag(
        dragDp: Float,
        rightAction: SwipeCardAction,
        leftAction: SwipeCardAction,
    ): SwipeCardAction? {
        val action = when {
            dragDp >= THRESHOLD_DP -> rightAction
            dragDp <= -THRESHOLD_DP -> leftAction
            else -> return null
        }
        return action.takeIf { it != SwipeCardAction.NONE }
    }

    /** The action whose name is shown while dragging (before release). */
    fun previewAction(
        dragDp: Float,
        rightAction: SwipeCardAction,
        leftAction: SwipeCardAction,
    ): SwipeCardAction? = when {
        dragDp > 12f -> rightAction
        dragDp < -12f -> leftAction
        else -> null
    }?.takeIf { it != SwipeCardAction.NONE }
}

// --- 46: app lock ---

/**
 * PIN / recovery-code hashing. Only "salt:hash" (hex) is ever stored;
 * the secret itself never touches disk, a backup, or a log. PBKDF2
 * with a per-secret random salt makes a leaked hash expensive to
 * brute-force, and verification is constant-time.
 */
object AppLockCrypto {
    private const val ITERATIONS = 60_000
    private const val KEY_BITS = 256
    private const val SALT_BYTES = 16

    fun hash(secret: String, salt: ByteArray = ByteArray(SALT_BYTES)
        .also { SecureRandom().nextBytes(it) }): String {
        val derived = derive(secret, salt)
        return salt.toHex() + ":" + derived.toHex()
    }

    fun verify(secret: String, stored: String): Boolean {
        val parts = stored.split(":")
        if (parts.size != 2) return false
        val salt = parts[0].fromHex() ?: return false
        val expected = parts[1].fromHex() ?: return false
        if (salt.isEmpty() || expected.isEmpty()) return false
        return MessageDigest.isEqual(derive(secret, salt), expected)
    }

    /** A recovery code shown once at setup: 8 digits, grouped 4-4. */
    fun newRecoveryCode(random: SecureRandom = SecureRandom()): String {
        val digits = (1..8).joinToString("") { random.nextInt(10).toString() }
        return digits.substring(0, 4) + "-" + digits.substring(4)
    }

    /** Recovery codes are typed with or without the dash/spaces. */
    fun normalizeRecovery(code: String): String =
        code.filter { it.isDigit() }

    fun isValidPin(pin: String): Boolean =
        pin.length in 4..8 && pin.all { it.isDigit() }

    private fun derive(secret: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(secret.toCharArray(), salt, ITERATIONS, KEY_BITS)
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
            .generateSecret(spec).encoded
    }

    private fun ByteArray.toHex(): String =
        joinToString("") { "%02x".format(it) }

    private fun String.fromHex(): ByteArray? {
        if (length % 2 != 0) return null
        return runCatching {
            ByteArray(length / 2) { substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        }.getOrNull()
    }
}

object AppLockLogic {
    /** Idle index -> minutes away before re-locking; 0 = fresh open only. */
    fun idleMinutes(index: Int): Long = when (index) {
        1 -> 1L
        2 -> 5L
        3 -> 15L
        4 -> 30L
        else -> 0L
    }

    /**
     * Whether the lock must show now. A fresh process (never unlocked
     * in this run) always locks when enabled. After an unlock, it
     * re-locks only when the app was away at least the chosen idle
     * time; with idle = 0 it never re-locks until the next fresh open.
     * Background playback/downloads are services and never consult
     * this — they keep running while the lock is up.
     */
    fun shouldLock(
        enabled: Boolean,
        hasPin: Boolean,
        unlockedThisRun: Boolean,
        awaySinceMillis: Long,
        nowMillis: Long,
        idleIndex: Int,
    ): Boolean {
        if (!enabled || !hasPin) return false
        if (!unlockedThisRun) return true
        val idle = idleMinutes(idleIndex)
        if (idle <= 0L || awaySinceMillis <= 0L) return false
        return nowMillis - awaySinceMillis >= idle * 60_000L
    }
}

// --- 47: start screen ---

object StartScreenLogic {
    const val HOME = 0
    const val SUBSCRIPTIONS = 1
    const val DOWNLOADS = 2
    const val LIBRARY = 3
    const val LAST = 4

    /**
     * Which main screen a fresh launcher open redirects to, as a
     * stable key ("home"/"subs"/"downloads"/"library"), or null to
     * stay on Home exactly as before. "Last screen" with nothing
     * recorded yet also stays on Home.
     */
    fun target(choice: Int, lastScreen: String): String? = when (choice) {
        SUBSCRIPTIONS -> "subs"
        DOWNLOADS -> "downloads"
        LIBRARY -> "library"
        LAST -> lastScreen.takeIf { it in setOf("subs", "downloads", "library") }
        else -> null
    }
}

// --- 50: manual Wi-Fi sync ---

/** One subscribed channel in a sync payload, with its local marks. */
data class SyncChannel(
    val id: String,
    val name: String,
    val group: String? = null,
    val pinned: Boolean = false,
    val autoDownload: Boolean = false,
    val snoozedUntil: Long? = null,
)

/** Everything a sync carries: subscriptions + groups + watched ids. */
data class SyncPayload(
    val channels: List<SyncChannel>,
    val groups: List<String>,
    val watchedIds: Set<String>,
    val exportedAtMillis: Long? = null,
)

/** What the sync preview shows before anything is applied. */
data class SyncPreview(
    val incomingChannels: Int,
    val newChannels: List<SyncChannel>,
    val incomingWatched: Int,
    val newWatched: Int,
    val incomingGroups: Int,
    val newGroups: List<String>,
)

/** How a conflict is resolved; the user picks before applying. */
enum class SyncConflict { MERGE, REPLACE }

object LanSync {
    /** Hard cap on a sync payload, same spirit as the backup cap. */
    const val MAX_PAYLOAD_BYTES = 2 * 1024 * 1024
    const val MAX_CHANNELS = 2000
    const val MAX_WATCHED = 20000

    /**
     * Serialises [payload] in the shape the Windows version's own
     * backup import already accepts (`subs` / `subsMeta` /
     * `subsGroups` / `watchedMap`, kind "full"), so the computer can
     * import the very same file with no Windows change. Settings,
     * history and playlists are deliberately absent: a sync must
     * never overwrite them on either side.
     */
    fun encode(payload: SyncPayload, exportedAtMillis: Long): String {
        val root = buildJsonObject {
            put("app", "LiTube")
            put("kind", "full")
            putJsonArray("subs") {
                for (channel in payload.channels) add(buildJsonObject {
                    put("channel_id", channel.id)
                    put("title", channel.name)
                })
            }
            putJsonObject("subsMeta") {
                for (channel in payload.channels) {
                    if (!channel.pinned && !channel.autoDownload &&
                        channel.group.isNullOrBlank() && channel.snoozedUntil == null
                    ) continue
                    putJsonObject(channel.id) {
                        put("pinned", channel.pinned)
                        channel.snoozedUntil?.let { put("snoozedUntil", it) }
                        put("quality", "")
                        channel.group?.takeIf { it.isNotBlank() }
                            ?.let { put("group", it) }
                        put("autoDownload", channel.autoDownload)
                    }
                }
            }
            putJsonArray("subsGroups") {
                for (group in payload.groups) add(JsonPrimitive(group))
            }
            putJsonObject("watchedMap") {
                for (id in payload.watchedIds) put(id, true)
            }
            putJsonObject("litubeSync") {
                put("version", 1)
                put("exportedAtMillis", exportedAtMillis)
            }
        }
        return root.toString()
    }

    /**
     * Parses a sync payload — ours, or a Windows full-backup file
     * (same fields). Anything else, oversized, or malformed is null;
     * nothing is half-applied. Entries are trimmed, de-duplicated and
     * capped; a group assignment to an unknown group is dropped.
     */
    fun parse(text: String): SyncPayload? {
        if (text.length > MAX_PAYLOAD_BYTES) return null
        val root = runCatching { Json.parseToJsonElement(text) as? JsonObject }
            .getOrNull() ?: return null
        val subs = root["subs"] as? JsonArray ?: return null
        if (subs.size > MAX_CHANNELS) return null
        val groups = (root["subsGroups"] as? JsonArray)
            ?.mapNotNull { it.string()?.trim()?.takeIf(String::isNotEmpty) }
            ?.distinct()?.take(20).orEmpty()
        val meta = root["subsMeta"] as? JsonObject
        val channels = subs.mapNotNull { entry ->
            val obj = entry as? JsonObject ?: return@mapNotNull null
            val id = (obj["channel_id"]?.string() ?: obj["id"]?.string())
                ?.trim()?.takeIf { it.isNotEmpty() && it.length <= 128 }
                ?: return@mapNotNull null
            val name = (obj["title"]?.string() ?: obj["name"]?.string())
                ?.trim()?.takeIf { it.isNotEmpty() }?.take(200) ?: id
            val m = meta?.get(id) as? JsonObject
            SyncChannel(
                id = id,
                name = name,
                group = m?.get("group")?.string()?.trim()
                    ?.takeIf { it.isNotEmpty() && it in groups },
                pinned = m?.get("pinned")?.bool() == true,
                autoDownload = m?.get("autoDownload")?.bool() == true,
                snoozedUntil = m?.get("snoozedUntil")?.long()
                    ?.takeIf { it > 0L },
            )
        }.distinctBy { it.id }
        val watched = (root["watchedMap"] as? JsonObject)
            ?.entries
            ?.filter { it.value.bool() == true }
            ?.map { it.key.trim() }
            ?.filter { it.isNotEmpty() && it.length <= 128 }
            ?.take(MAX_WATCHED)?.toSet().orEmpty()
        val exportedAt = (root["litubeSync"] as? JsonObject)
            ?.get("exportedAtMillis")?.long()?.takeIf { it > 0L }
        if (channels.isEmpty() && watched.isEmpty()) return null
        return SyncPayload(channels, groups, watched, exportedAt)
    }

    fun preview(incoming: SyncPayload, current: SyncPayload): SyncPreview {
        val currentIds = current.channels.map { it.id }.toSet()
        return SyncPreview(
            incomingChannels = incoming.channels.size,
            newChannels = incoming.channels.filter { it.id !in currentIds },
            incomingWatched = incoming.watchedIds.size,
            newWatched = (incoming.watchedIds - current.watchedIds).size,
            incomingGroups = incoming.groups.size,
            newGroups = incoming.groups.filter { it !in current.groups },
        )
    }

    /**
     * The state after applying [incoming] over [current] under the
     * chosen conflict rule. MERGE keeps everything from both sides
     * (the incoming name/group wins where both set one, the later
     * snooze wins); REPLACE makes this device match the incoming
     * payload exactly. Pure: the caller backs up first, then writes.
     */
    fun resolve(
        incoming: SyncPayload,
        current: SyncPayload,
        conflict: SyncConflict,
    ): SyncPayload = when (conflict) {
        SyncConflict.REPLACE -> incoming
        SyncConflict.MERGE -> {
            val byId = LinkedHashMap<String, SyncChannel>()
            for (channel in current.channels) byId[channel.id] = channel
            for (channel in incoming.channels) {
                val mine = byId[channel.id]
                byId[channel.id] = if (mine == null) channel else channel.copy(
                    group = channel.group ?: mine.group,
                    pinned = channel.pinned || mine.pinned,
                    autoDownload = channel.autoDownload || mine.autoDownload,
                    snoozedUntil = listOfNotNull(
                        channel.snoozedUntil, mine.snoozedUntil).maxOrNull(),
                )
            }
            SyncPayload(
                channels = byId.values.toList(),
                groups = (current.groups + incoming.groups).distinct().take(20),
                watchedIds = current.watchedIds + incoming.watchedIds,
                exportedAtMillis = incoming.exportedAtMillis,
            )
        }
    }

    private fun kotlinx.serialization.json.JsonElement.string(): String? =
        (this as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.content

    private fun kotlinx.serialization.json.JsonElement.bool(): Boolean? =
        (this as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }
            ?.content?.takeIf { it == "true" || it == "false" }?.toBoolean()

    private fun kotlinx.serialization.json.JsonElement.long(): Long? =
        (this as? JsonPrimitive)?.takeIf { it !is JsonNull && !it.isString }
            ?.content?.toLongOrNull()
}
