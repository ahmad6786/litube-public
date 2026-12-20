package com.hhst.youtubelite.core

import android.content.Context
import com.hhst.youtubelite.downloader.io.AndroidNetworkMonitor
import com.hhst.youtubelite.downloader.io.NetworkKind

/**
 * Per-feature network policy (Atlas order #2): every network feature
 * carries its own choice instead of borrowing another feature's.
 * Stored as a Long: 0 = Wi-Fi only, 1 = Wi-Fi + mobile data, 2 = never.
 * "Wi-Fi" follows the download policy's meaning (Wi-Fi / Ethernet /
 * other unmetered-style transports count, cellular does not).
 */
object NetPolicy {
    const val WIFI_ONLY = 0
    const val WIFI_AND_DATA = 1
    const val NEVER = 2

    fun allows(policy: Int, kind: NetworkKind): Boolean = when (policy) {
        NEVER -> false
        WIFI_ONLY -> kind == NetworkKind.WIFI || kind == NetworkKind.OTHER
        else -> kind != NetworkKind.NONE
    }

    fun allows(context: Context, policy: Int): Boolean =
        allows(policy, AndroidNetworkMonitor(context.applicationContext).current())

    /** True on Wi-Fi/Ethernet/other, false on cellular or offline. */
    fun isWifiLike(context: Context): Boolean =
        AndroidNetworkMonitor(context.applicationContext).current()
            .let { it == NetworkKind.WIFI || it == NetworkKind.OTHER }

    fun isCellular(context: Context): Boolean =
        AndroidNetworkMonitor(context.applicationContext).current() == NetworkKind.CELLULAR
}
