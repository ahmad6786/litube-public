package com.hhst.youtubelite.player.additions

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.hhst.youtubelite.R
import com.hhst.youtubelite.core.NetPolicy
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.PreferenceKeys
import com.hhst.youtubelite.player.surface.PlayerUi
import com.hhst.youtubelite.ui.design.AppText
import com.hhst.youtubelite.ui.design.DesignTokens
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Searchable transcript (Atlas order #2 feature 10).
 *
 * Captions are fetched from YouTube's timedtext endpoint for the
 * current video: first the track list, then the chosen track as
 * WebVTT. The app language wins, then English, manual captions before
 * auto-generated. This is a plain unauthenticated fetch (the same
 * caption data the subtitle sidecar carries); when YouTube refuses
 * or the video has no captions, the sheet says so instead of showing
 * an empty list. Fetching is gated by the feature's own network
 * policy (Settings → Mod additions → Player) before any request.
 */
data class TranscriptLine(val startMs: Long, val text: String)

sealed interface TranscriptState {
    data object Loading : TranscriptState
    data object BlockedByNetwork : TranscriptState
    data object NoCaptions : TranscriptState
    data object Failed : TranscriptState
    data class Ready(val lines: List<TranscriptLine>) : TranscriptState
}

object TranscriptFetcher {
    private data class Track(val lang: String, val auto: Boolean, val name: String)

    suspend fun fetch(videoId: String, preferredLangs: List<String>): TranscriptState =
        withContext(Dispatchers.IO) {
            runCatching {
                val tracks = fetchTracks(videoId)
                val ordered = orderTracks(tracks, preferredLangs)
                for (track in ordered) {
                    val lines = fetchVtt(videoId, track)
                    if (lines.isNotEmpty()) return@runCatching TranscriptState.Ready(lines)
                }
                // Track list unavailable/empty: try the preferred
                // languages directly (manual, then auto-generated).
                if (ordered.isEmpty()) {
                    for (lang in (preferredLangs + "en").distinct()) {
                        for (auto in listOf(false, true)) {
                            val lines = fetchVtt(videoId, Track(lang, auto, ""))
                            if (lines.isNotEmpty()) return@runCatching TranscriptState.Ready(lines)
                        }
                    }
                }
                TranscriptState.NoCaptions
            }.getOrElse { TranscriptState.Failed }
        }

    private fun orderTracks(tracks: List<Track>, preferredLangs: List<String>): List<Track> {
        if (tracks.isEmpty()) return emptyList()
        val rank = { track: Track ->
            val langIndex = preferredLangs.indexOfFirst {
                track.lang.equals(it, ignoreCase = true) ||
                    track.lang.startsWith("$it-", ignoreCase = true)
            }
            val langRank = when {
                langIndex >= 0 -> langIndex
                track.lang.startsWith("en", ignoreCase = true) -> preferredLangs.size
                else -> preferredLangs.size + 1
            }
            langRank * 2 + if (track.auto) 1 else 0
        }
        return tracks.sortedBy(rank)
    }

    private fun fetchTracks(videoId: String): List<Track> {
        val xml = get("https://www.youtube.com/api/timedtext?type=list&v=${enc(videoId)}")
            ?: return emptyList()
        return Regex("<track\\b[^>]*>").findAll(xml).mapNotNull { match ->
            val tag = match.value
            val lang = attr(tag, "lang_code") ?: return@mapNotNull null
            Track(lang, attr(tag, "kind") == "asr", attr(tag, "name").orEmpty())
        }.toList()
    }

    private fun fetchVtt(videoId: String, track: Track): List<TranscriptLine> {
        val url = buildString {
            append("https://www.youtube.com/api/timedtext?v=").append(enc(videoId))
            append("&lang=").append(enc(track.lang))
            if (track.auto) append("&kind=asr")
            if (track.name.isNotBlank()) append("&name=").append(enc(track.name))
            append("&fmt=vtt")
        }
        val body = get(url) ?: return emptyList()
        return parseVtt(body)
    }

    /** WebVTT cues -> lines; tags stripped, exact consecutive duplicates dropped. */
    internal fun parseVtt(body: String): List<TranscriptLine> {
        val lines = mutableListOf<TranscriptLine>()
        val blocks = body.replace("\r\n", "\n").split("\n\n")
        for (block in blocks) {
            val rows = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val timingIndex = rows.indexOfFirst { it.contains("-->") }
            if (timingIndex < 0) continue
            val startMs = parseVttTime(rows[timingIndex].substringBefore("-->").trim()) ?: continue
            val text = rows.drop(timingIndex + 1)
                .joinToString(" ") { it.replace(Regex("<[^>]+>"), "") }
                .replace(Regex("\\s+"), " ").trim()
            if (text.isEmpty()) continue
            if (lines.lastOrNull()?.text == text) continue
            lines += TranscriptLine(startMs, text)
        }
        return lines
    }

    private fun parseVttTime(value: String): Long? {
        val parts = value.split(":")
        if (parts.size !in 2..3) return null
        val secondsParts = parts.last().split(".")
        if (secondsParts.size != 2) return null
        val hours = if (parts.size == 3) parts[0].toLongOrNull() ?: return null else 0L
        val minutes = parts[parts.size - 2].toLongOrNull() ?: return null
        val seconds = secondsParts[0].toLongOrNull() ?: return null
        val millis = secondsParts[1].padEnd(3, '0').take(3).toLongOrNull() ?: return null
        return ((hours * 60 + minutes) * 60 + seconds) * 1000 + millis
    }

    private fun attr(tag: String, name: String): String? =
        Regex("""$name="([^"]*)"""").find(tag)?.groupValues?.get(1)
            ?.replace("&amp;", "&")?.replace("&quot;", "\"")

    private fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")

    /** Bounded GET; null on any non-200 or oversized body. */
    private fun get(url: String): String? {
        var connection: HttpURLConnection? = null
        return try {
            connection = (URL(url).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) LiTube")
                setRequestProperty("Accept-Language", "ar,en;q=0.8")
            }
            if (connection.responseCode != HttpURLConnection.HTTP_OK) return null
            val bytes = connection.inputStream.use { it.readBytes() }
            if (bytes.size > MAX_BYTES) null else String(bytes, Charsets.UTF_8)
        } catch (_: Exception) {
            null
        } finally {
            connection?.disconnect()
        }
    }

    private const val MAX_BYTES = 4 * 1024 * 1024
}

/**
 * Transcript sheet content: search box over the caption lines; tap a
 * line to seek to it. The caller (player More sheet) only offers it
 * while the toggle is on; the network policy is checked here, before
 * any fetch.
 */
@Composable
fun TranscriptSheet(videoId: String?, onSeek: (Long) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var state by remember(videoId) { mutableStateOf<TranscriptState>(TranscriptState.Loading) }
    var query by remember { mutableStateOf("") }
    LaunchedEffect(videoId) {
        val id = videoId
        if (id.isNullOrBlank()) {
            state = TranscriptState.NoCaptions
            return@LaunchedEffect
        }
        val manager = org.koin.core.context.GlobalContext.getOrNull()
            ?.getOrNull<ExtensionManager>()
        val policy = manager?.transcriptNetwork() ?: NetPolicy.WIFI_AND_DATA
        if (!NetPolicy.allows(context, policy)) {
            state = TranscriptState.BlockedByNetwork
            return@LaunchedEffect
        }
        val preferred = listOf(
            com.hhst.youtubelite.core.AppLocale.tag(context),
            java.util.Locale.getDefault().language,
        ).filter { it.isNotBlank() }.distinct()
        state = TranscriptFetcher.fetch(id, preferred)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
        .testTag("transcript-sheet")) {
        AppText(stringResource(R.string.transcript_title), size = 18, line = 24,
            weight = FontWeight.Medium)
        Spacer(Modifier.height(12.dp))
        when (val current = state) {
            TranscriptState.Loading -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.width(20.dp).height(20.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(12.dp))
                AppText(stringResource(R.string.transcript_loading), color = DesignTokens.Secondary)
            }
            TranscriptState.BlockedByNetwork ->
                AppText(stringResource(R.string.transcript_blocked_network), color = DesignTokens.Secondary)
            TranscriptState.NoCaptions ->
                AppText(stringResource(R.string.transcript_none), color = DesignTokens.Secondary)
            TranscriptState.Failed ->
                AppText(stringResource(R.string.transcript_failed), color = DesignTokens.Secondary)
            is TranscriptState.Ready -> {
                BasicTextField(query, { query = it },
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                        .background(DesignTokens.Surface)
                        .padding(horizontal = 12.dp, vertical = 10.dp)
                        .testTag("transcript-search"),
                    textStyle = DesignTokens.text(16, 22), singleLine = true,
                    decorationBox = { field ->
                        Box(Modifier.fillMaxWidth()) {
                            if (query.isEmpty()) AppText(
                                stringResource(R.string.transcript_search_hint),
                                size = 16, line = 22, color = DesignTokens.Secondary)
                            field()
                        }
                    })
                Spacer(Modifier.height(8.dp))
                val shown = remember(current.lines, query) {
                    val q = query.trim()
                    if (q.isEmpty()) current.lines
                    else current.lines.filter { it.text.contains(q, ignoreCase = true) }
                }
                if (shown.isEmpty()) {
                    AppText(stringResource(R.string.transcript_no_results),
                        color = DesignTokens.Secondary)
                } else {
                    LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp)
                        .testTag("transcript-list")) {
                        items(shown, key = { "${it.startMs}-${it.text.hashCode()}" }) { line ->
                            Row(Modifier.fillMaxWidth()
                                .clickable(role = Role.Button) {
                                    onSeek(line.startMs)
                                    onDismiss()
                                }
                                .padding(vertical = 8.dp)
                                .testTag("transcript-line-${line.startMs}")) {
                                AppText(PlayerUi.formatTime(line.startMs),
                                    Modifier.width(64.dp), size = 13, line = 18,
                                    color = DesignTokens.Link, weight = FontWeight.Medium)
                                AppText(line.text, Modifier.weight(1f), size = 15, line = 21)
                            }
                        }
                    }
                }
            }
        }
        Spacer(Modifier.height(16.dp))
    }
}

/** True while the transcript feature is on (player More row visibility). */
@Composable
fun rememberTranscriptEnabled(): Boolean = remember {
    org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<ExtensionManager>()
        ?.isEnabled(PreferenceKeys.TRANSCRIPT_ENABLED) != false
}
