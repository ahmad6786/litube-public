package com.hhst.youtubelite.settings.domain

enum class SettingsPage(val argument: String) {
    Home("home"), General("general"), Playback("playback"), Notifications("notifications"),
    /** Mod additions (mod.4): its own page outside General, so the mod's
     *  options stop getting lost inside General. Opened from the Settings
     *  home list and from the Subscriptions screen shortcut. */
    ModAdditions("mod-additions");

    companion object {
        fun parse(value: String?) = entries.firstOrNull { it.argument == value } ?: Home
    }
}
