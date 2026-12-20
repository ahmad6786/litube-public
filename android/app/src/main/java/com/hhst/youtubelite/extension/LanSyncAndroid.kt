package com.hhst.youtubelite.extension

import android.content.Context
import com.hhst.youtubelite.downloader.core.DownloadPrefs
import java.io.File
import java.net.HttpURLConnection
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.net.URL
import java.security.SecureRandom
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

/**
 * mod.65 suggestion 50, Android side: a manual, one-shot Wi-Fi sync.
 *
 * Safety shape, deliberately minimal:
 * - Nothing listens until Ahmad taps "start" in Settings. The server
 *   binds ONLY to this phone's Wi-Fi (site-local) address, on a
 *   random port, behind a one-time random token in the path.
 * - It serves the sync payload once, then closes; it also closes by
 *   itself after [LanSyncServer.TIMEOUT_MILLIS], or when stopped.
 * - The receiving side fetches only the address Ahmad typed (or a
 *   file he picked), shows a preview, lets him pick how conflicts
 *   resolve, writes a backup of the current state first, and only
 *   then applies. No data leaves the local network.
 */
object LanSyncAndroid {

    /** This device's current subscriptions/groups/watched as a payload. */
    fun currentPayload(context: Context, manager: ExtensionManager): SyncPayload {
        val pinned = manager.subsPinnedChannels()
        val autoDownload = manager.subsAutoDownloadChannels()
        val snoozed = exportSnoozedChannels(context)
        return SyncPayload(
            channels = manager.subsChannelDirectory().map { (id, name) ->
                SyncChannel(
                    id = id,
                    name = name,
                    group = manager.subsGroupOf(id).takeIf { it.isNotBlank() },
                    pinned = id in pinned,
                    autoDownload = id in autoDownload,
                    snoozedUntil = snoozed[id],
                )
            },
            groups = manager.subsChannelGroups(),
            watchedIds = exportWatchedIds(context),
        )
    }

    /**
     * Applies an already-resolved payload. A backup of the current
     * state is written first, into the same folder (and with the same
     * name) as mod.64's pre-restore copies, so "restore the copy from
     * before the last restore" in the backup screen can undo a sync.
     * Returns false if the backup could not be written — then nothing
     * is changed at all.
     */
    fun applyResolved(
        context: Context,
        manager: ExtensionManager,
        downloadPrefs: DownloadPrefs,
        resolved: SyncPayload,
        current: SyncPayload,
    ): Boolean {
        if (!writePreSyncBackup(context, manager, downloadPrefs)) return false
        manager.setSubsChannelDirectory(
            resolved.channels.map { it.id to it.name })
        val groupOf = HashMap<String, String>()
        // Clear assignments the resolved state no longer has, so a
        // REPLACE really matches the other device.
        for (channel in current.channels) groupOf[channel.id] = ""
        for (channel in resolved.channels) {
            groupOf[channel.id] = channel.group.orEmpty()
        }
        manager.importSubsState(
            channelGroups = resolved.groups,
            groupOf = groupOf,
            pinnedChannels = resolved.channels
                .filter { it.pinned }.map { it.id }.toSet(),
            autoDownloadChannels = resolved.channels
                .filter { it.autoDownload }.map { it.id }.toSet(),
        )
        restoreWatchedIds(context, resolved.watchedIds)
        restoreSnoozedChannels(
            context,
            resolved.channels.mapNotNull { channel ->
                channel.snoozedUntil?.let { channel.id to it }
            }.toMap(),
        )
        return true
    }

    private fun writePreSyncBackup(
        context: Context,
        manager: ExtensionManager,
        downloadPrefs: DownloadPrefs,
    ): Boolean = runCatching {
        val dir = File(context.filesDir, "backup-snapshots")
        if (!dir.exists()) dir.mkdirs()
        val stamp = LocalDateTime.now()
            .format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss"))
        File(dir, "litube-before-restore-$stamp.json")
            .writeText(SettingsBackup.export(manager, downloadPrefs, context))
        dir.listFiles()
            ?.filter { it.isFile && it.name.startsWith("litube-before-restore-") }
            ?.sortedByDescending { it.lastModified() }
            ?.drop(3)
            ?.forEach { runCatching { it.delete() } }
        true
    }.getOrDefault(false)

    /** This phone's Wi-Fi IPv4 address, or null when not on Wi-Fi/LAN. */
    fun localAddress(): InetAddress? = runCatching {
        val candidates = NetworkInterface.getNetworkInterfaces().toList()
            .filter { it.isUp && !it.isLoopback }
            .flatMap { iface ->
                iface.inetAddresses.toList()
                    .filterIsInstance<Inet4Address>()
                    .filter { it.isSiteLocalAddress }
                    .map { iface.name to it }
            }
        // Prefer the Wi-Fi interface over mobile-data / VPN ones.
        (candidates.firstOrNull { it.first.startsWith("wlan") }
            ?: candidates.firstOrNull())?.second
    }.getOrNull()

    /**
     * Fetches a payload from the address Ahmad typed. Only plain
     * http to a site-local address is accepted — a sync must never
     * reach the internet, even if a public address is pasted.
     */
    fun fetch(addressText: String): String? {
        val trimmed = addressText.trim()
        val urlText = if (trimmed.startsWith("http://")) trimmed
            else "http://$trimmed"
        val url = runCatching { URL(urlText) }.getOrNull() ?: return null
        val host = runCatching { InetAddress.getByName(url.host) }
            .getOrNull() ?: return null
        if (!host.isSiteLocalAddress) return null
        return runCatching {
            val connection = url.openConnection() as HttpURLConnection
            connection.connectTimeout = 8_000
            connection.readTimeout = 8_000
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            try {
                if (connection.responseCode != 200) return@runCatching null
                val bytes = connection.inputStream.use { input ->
                    val buffer = ByteArray(LanSync.MAX_PAYLOAD_BYTES + 1)
                    var total = 0
                    while (total < buffer.size) {
                        val read = input.read(buffer, total, buffer.size - total)
                        if (read < 0) break
                        total += read
                    }
                    if (total > LanSync.MAX_PAYLOAD_BYTES) null
                    else buffer.copyOf(total)
                } ?: return@runCatching null
                String(bytes, Charsets.UTF_8)
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }
}

/**
 * The one-shot sync server. [start] binds the Wi-Fi address on a
 * random port; the payload is served only at /sync/<token>, only
 * once, and the socket closes right after (or on timeout/stop).
 * Every other path gets a plain 404 with no data.
 */
class LanSyncServer(private val payloadText: String) {
    @Volatile private var socket: ServerSocket? = null
    @Volatile private var thread: Thread? = null

    /** "192.168.1.5:54321/sync/<token>" once started, else null. */
    @Volatile var address: String? = null
        private set

    /** Called (on the server thread) after the one successful serve. */
    @Volatile var onServed: (() -> Unit)? = null

    fun start(): String? {
        val local = LanSyncAndroid.localAddress() ?: return null
        val token = ByteArray(12).also { SecureRandom().nextBytes(it) }
            .joinToString("") { "%02x".format(it) }
        val server = runCatching {
            ServerSocket(0, 1, local).apply { soTimeout = TIMEOUT_MILLIS }
        }.getOrNull() ?: return null
        socket = server
        val shown = "${local.hostAddress}:${server.localPort}/sync/$token"
        address = shown
        thread = Thread({
            try {
                val deadline = System.currentTimeMillis() + TIMEOUT_MILLIS
                while (System.currentTimeMillis() < deadline) {
                    val client = try {
                        server.accept()
                    } catch (e: Exception) {
                        break
                    }
                    if (serve(client, token)) {
                        onServed?.invoke()
                        break
                    }
                }
            } finally {
                stop()
            }
        }, "litube-lan-sync").apply { isDaemon = true; start() }
        return shown
    }

    /** True when the payload was served (the one allowed fetch). */
    private fun serve(client: Socket, token: String): Boolean {
        client.use { socket ->
            socket.soTimeout = 5_000
            val requestLine = runCatching {
                socket.getInputStream().bufferedReader().readLine()
            }.getOrNull().orEmpty()
            val path = requestLine.split(" ").getOrNull(1).orEmpty()
            val output = socket.getOutputStream()
            if (path != "/sync/$token") {
                output.write(
                    ("HTTP/1.1 404 Not Found\r\nContent-Length: 0\r\n" +
                        "Connection: close\r\n\r\n").toByteArray())
                output.flush()
                return false
            }
            val body = payloadText.toByteArray(Charsets.UTF_8)
            output.write(
                ("HTTP/1.1 200 OK\r\nContent-Type: application/json\r\n" +
                    "Content-Disposition: attachment; " +
                    "filename=\"litube-sync.json\"\r\n" +
                    "Content-Length: ${body.size}\r\n" +
                    "Connection: close\r\n\r\n").toByteArray())
            output.write(body)
            output.flush()
            return true
        }
    }

    fun stop() {
        runCatching { socket?.close() }
        socket = null
        address = null
    }

    companion object {
        /** The port stays open at most this long, then closes itself. */
        const val TIMEOUT_MILLIS = 180_000
    }
}
