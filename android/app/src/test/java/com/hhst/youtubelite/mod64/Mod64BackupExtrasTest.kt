package com.hhst.youtubelite.mod64

import com.hhst.youtubelite.extension.BackupPreviewLogic
import com.hhst.youtubelite.extension.DownloadBackupData
import com.hhst.youtubelite.extension.ExternalBackup
import com.hhst.youtubelite.extension.OpmlImport
import com.hhst.youtubelite.extension.SettingsBackupData
import com.hhst.youtubelite.extension.ShortcutId
import com.hhst.youtubelite.extension.ShortcutSelection
import com.hhst.youtubelite.extension.SubsBackupData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mod.64, third approved batch: scheduled backup into a chosen
 * folder (36), preview before restore (37), OPML import (38),
 * home-screen widget (39, snapshot logic is Android-side; its
 * network default is pinned in PreferenceKeys), icon shortcuts
 * (40). The pure rules: rotation only deletes our own dated
 * copies, preview counts come from the two backups alone, OPML
 * duplicates are marked and never re-added, nothing is removed,
 * and the shortcut selection defaults to all four.
 */
class Mod64BackupExtrasTest {

    // --- 36: rotation + period ---

    @Test
    fun rotationKeepsNewestAndNeverTouchesForeignFiles() {
        val names = listOf(
            "litube-backup-20261220-100000.json",
            "litube-backup-20261219-100000.json",
            "litube-backup-20261218-100000.json",
            "litube-backup-20261217-100000.json",
            "my-own-file.json",
            "litube-backup-notes.txt",
            "photo.jpg",
        )
        assertEquals(
            listOf("litube-backup-20261217-100000.json"),
            ExternalBackup.rotationVictims(names, keep = 3),
        )
        assertEquals(emptyList<String>(), ExternalBackup.rotationVictims(names, keep = 10))
        // keep is clamped: never delete everything.
        assertEquals(3, ExternalBackup.rotationVictims(names, keep = 0).size)
    }

    @Test
    fun periodIndexMapsToDaysWithDailyDefault() {
        assertEquals(1L, ExternalBackup.periodDays(0))
        assertEquals(3L, ExternalBackup.periodDays(1))
        assertEquals(7L, ExternalBackup.periodDays(2))
        assertEquals(1L, ExternalBackup.periodDays(99))
    }

    @Test
    fun lastRunRecordParses() {
        assertEquals(123L to true, ExternalBackup.parseLast("123|ok"))
        assertEquals(123L to false, ExternalBackup.parseLast("123|failed"))
        assertNull(ExternalBackup.parseLast(""))
        assertNull(ExternalBackup.parseLast("garbage"))
        assertNull(ExternalBackup.parseLast("-5|ok"))
    }

    // --- 37: preview ---

    private fun backup(
        prefs: Map<String, Boolean>,
        exportedAt: Long? = 1_700_000_000_000L,
    ) = SettingsBackupData(
        schema = "litube-settings",
        version = 1,
        exportedAt = exportedAt,
        preferences = prefs,
        download = DownloadBackupData(wifiOnly = true, maxConnections = 4, defaultQuality = "720p"),
        subscriptions = SubsBackupData(
            channelOrder = listOf("UCa", "UCb"),
            autoDownloadChannels = listOf("UCa"),
            channelGroups = listOf("مجموعة"),
            watchedVideoIds = listOf("v1", "v2", "v3"),
            channelDirectory = listOf("UCa\u001fChannel A", "UCb\u001fChannel B", "UCc\u001fChannel C"),
        ),
    )

    @Test
    fun previewCountsWhatWouldChange() {
        val incoming = backup(mapOf("a" to true, "b" to false, "c" to true))
        val current = backup(mapOf("a" to true, "b" to true, "c" to true))
            .copy(download = DownloadBackupData(
                wifiOnly = false, maxConnections = 4, defaultQuality = "720p"))
        val preview = BackupPreviewLogic.preview(incoming, current)
        assertEquals(1_700_000_000_000L, preview.exportedAt)
        assertEquals(3, preview.channelCount) // directory wins over order
        assertEquals(1, preview.groupCount)
        assertEquals(3, preview.watchedCount)
        assertEquals(1, preview.autoDownloadCount)
        assertEquals(1, preview.changedSettings)
        assertEquals(3, preview.totalSettings)
        assertEquals(1, preview.changedDownloadSettings)
        assertTrue(preview.hasSettings && preview.hasSubscriptions && preview.hasDownloads)
    }

    @Test
    fun previewOfOldBackupWithoutDateOrDirectory() {
        val old = SettingsBackupData(
            schema = "litube-settings", version = 1,
            subscriptions = SubsBackupData(channelOrder = listOf("UCa")),
        )
        val preview = BackupPreviewLogic.preview(old, backup(emptyMap()))
        assertNull(preview.exportedAt)
        assertEquals(1, preview.channelCount)
        assertFalse(preview.hasSettings)
        assertFalse(preview.hasDownloads)
        assertTrue(preview.hasSubscriptions)
    }

    // --- 38: OPML ---

    private val opml = """
        <?xml version="1.0" encoding="UTF-8"?>
        <opml version="1.1"><body>
          <outline text="YouTube Subscriptions" title="YouTube Subscriptions">
            <outline text="Channel A" title="Channel A" type="rss"
              xmlUrl="https://www.youtube.com/feeds/videos.xml?channel_id=UCaaaaaaaaaaaaaaaaaaaaaa"
              htmlUrl="https://www.youtube.com/channel/UCaaaaaaaaaaaaaaaaaaaaaa"/>
            <outline text="قناة &amp; ب" title="قناة &amp; ب" type="rss"
              xmlUrl="https://www.youtube.com/feeds/videos.xml?channel_id=UCbbbbbbbbbbbbbbbbbbbbbb"/>
            <outline text="Channel A again" title="Channel A again" type="rss"
              xmlUrl="https://www.youtube.com/feeds/videos.xml?channel_id=UCaaaaaaaaaaaaaaaaaaaaaa"/>
            <outline text="By html only" title="By html only"
              htmlUrl="https://www.youtube.com/channel/UCcccccccccccccccccccccc"/>
            <outline text="Not a channel" title="Not a channel"
              xmlUrl="https://example.com/feed.xml"/>
          </outline>
        </body></opml>
    """.trimIndent()

    @Test
    fun opmlParsesChannelsAndMarksDuplicates() {
        val channels = OpmlImport.parse(
            opml, subscribedIds = setOf("UCbbbbbbbbbbbbbbbbbbbbbb"))
        assertEquals(3, channels.size)
        assertEquals("Channel A", channels[0].name)
        assertFalse(channels[0].alreadySubscribed)
        assertEquals("قناة & ب", channels[1].name)
        assertTrue(channels[1].alreadySubscribed)
        assertEquals("UCcccccccccccccccccccccc", channels[2].channelId)
    }

    @Test
    fun opmlImportNeverReAddsDuplicates() {
        val channels = OpmlImport.parse(
            opml, subscribedIds = setOf("UCbbbbbbbbbbbbbbbbbbbbbb"))
        val all = channels.map { it.channelId }.toSet()
        val toAdd = OpmlImport.toAdd(channels, all)
        assertEquals(
            listOf("UCaaaaaaaaaaaaaaaaaaaaaa", "UCcccccccccccccccccccccc"),
            toAdd.map { it.channelId },
        )
        assertEquals(emptyList<Any>(), OpmlImport.toAdd(channels, emptySet()))
    }

    @Test
    fun opmlGarbageYieldsNothing() {
        assertTrue(OpmlImport.parse("not xml at all", emptySet()).isEmpty())
        assertTrue(OpmlImport.parse("", emptySet()).isEmpty())
    }

    // --- 40: shortcuts ---

    @Test
    fun shortcutSelectionDefaultsToAllFour() {
        assertEquals(ShortcutSelection.ALL, ShortcutSelection.parse(null))
        assertEquals(ShortcutSelection.ALL, ShortcutSelection.parse(""))
        assertEquals(ShortcutSelection.ALL, ShortcutSelection.parse("  "))
        assertEquals(emptyList<ShortcutId>(), ShortcutSelection.parse("none"))
    }

    @Test
    fun shortcutSelectionRoundTripsInDisplayOrder() {
        val chosen = listOf(ShortcutId.SEARCH, ShortcutId.SUBSCRIPTIONS)
        val encoded = ShortcutSelection.encode(chosen)
        assertEquals("subs,search", encoded)
        assertEquals(
            listOf(ShortcutId.SUBSCRIPTIONS, ShortcutId.SEARCH),
            ShortcutSelection.parse(encoded),
        )
        assertEquals("none", ShortcutSelection.encode(emptyList()))
        // Unknown keys are ignored, never crash.
        assertEquals(
            listOf(ShortcutId.DOWNLOADS),
            ShortcutSelection.parse("downloads,whatever"),
        )
    }

    @Test
    fun shortcutToggleKeepsOrder() {
        var selection = ShortcutSelection.ALL
        selection = ShortcutSelection.toggled(selection, ShortcutId.SEARCH)
        assertEquals(
            listOf(ShortcutId.SUBSCRIPTIONS, ShortcutId.DOWNLOADS, ShortcutId.CONTINUE),
            selection,
        )
        selection = ShortcutSelection.toggled(selection, ShortcutId.SEARCH)
        assertEquals(ShortcutSelection.ALL, selection)
    }
}
