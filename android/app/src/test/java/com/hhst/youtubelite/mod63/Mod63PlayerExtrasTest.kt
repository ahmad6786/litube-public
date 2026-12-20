package com.hhst.youtubelite.mod63

import com.hhst.youtubelite.player.additions.AmbientGlow
import com.hhst.youtubelite.player.additions.CueEntry
import com.hhst.youtubelite.player.additions.CueHistory
import com.hhst.youtubelite.player.additions.FrameStep
import com.hhst.youtubelite.player.additions.PlayerButtonId
import com.hhst.youtubelite.player.additions.PlayerButtonLayout
import com.hhst.youtubelite.player.additions.SnapshotSave
import com.hhst.youtubelite.player.additions.SubtitleOffset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * mod.63, second approved batch: frame snapshot (16), subtitle
 * timing offset (17), frame-by-frame stepping (21), ambient glow
 * (22), hideable/reorderable player buttons (43). The pure logic
 * behind each one, including that the defaults change nothing:
 * original button layout, zero subtitle offset, glow strength
 * mapping, and snapshot saving to the gallery unless changed.
 */
class Mod63PlayerExtrasTest {

    // --- 43: button layout ---

    @Test
    fun defaultLayoutIsTheOriginalBar() {
        // Subtitles then More, snapshot hidden in the More sheet:
        // the chrome looks exactly as before mod.63.
        assertEquals(
            listOf(PlayerButtonId.SUBTITLES, PlayerButtonId.MORE),
            PlayerButtonLayout.visibleIds(PlayerButtonLayout.DEFAULT),
        )
        assertEquals(PlayerButtonLayout.DEFAULT, PlayerButtonLayout.parse(null))
        assertEquals(PlayerButtonLayout.DEFAULT, PlayerButtonLayout.parse(""))
        assertEquals(PlayerButtonLayout.DEFAULT, PlayerButtonLayout.parse("garbage"))
    }

    @Test
    fun layoutRoundTripsThroughStorage() {
        val custom = listOf(
            com.hhst.youtubelite.player.additions.PlayerButtonSlot(
                PlayerButtonId.SNAPSHOT, visible = true,
            ),
            com.hhst.youtubelite.player.additions.PlayerButtonSlot(
                PlayerButtonId.SUBTITLES, visible = false,
            ),
            com.hhst.youtubelite.player.additions.PlayerButtonSlot(
                PlayerButtonId.MORE, visible = true,
            ),
        )
        assertEquals(custom, PlayerButtonLayout.parse(PlayerButtonLayout.encode(custom)))
        assertEquals(
            listOf(PlayerButtonId.SNAPSHOT, PlayerButtonId.MORE),
            PlayerButtonLayout.visibleIds(custom),
        )
    }

    @Test
    fun layoutParseAppendsMissingButtonsAndDropsUnknowns() {
        val parsed = PlayerButtonLayout.parse("more,unknown,-subtitles,more")
        assertEquals(
            listOf(PlayerButtonId.MORE, PlayerButtonId.SUBTITLES, PlayerButtonId.SNAPSHOT),
            parsed.map { it.id },
        )
        assertEquals(listOf(false), parsed.filter { it.id == PlayerButtonId.SUBTITLES }.map { it.visible })
    }

    @Test
    fun layoutMoveAndHide() {
        val moved = PlayerButtonLayout.move(PlayerButtonLayout.DEFAULT, 1, -1)
        assertEquals(
            listOf(PlayerButtonId.SNAPSHOT, PlayerButtonId.SUBTITLES, PlayerButtonId.MORE),
            moved.map { it.id },
        )
        // Edges stay put instead of wrapping or crashing.
        assertEquals(moved, PlayerButtonLayout.move(moved, 0, -1))
        assertEquals(moved, PlayerButtonLayout.move(moved, 2, 1))
        val shown = PlayerButtonLayout.setVisible(moved, PlayerButtonId.SNAPSHOT, true)
        assertTrue(PlayerButtonId.SNAPSHOT in PlayerButtonLayout.visibleIds(shown))
        val hidden = PlayerButtonLayout.setVisible(shown, PlayerButtonId.SUBTITLES, false)
        assertEquals(
            listOf(PlayerButtonId.SNAPSHOT, PlayerButtonId.MORE),
            PlayerButtonLayout.visibleIds(hidden),
        )
    }

    // --- 17: subtitle offset ---

    @Test
    fun subtitleOffsetStepsAndClamps() {
        assertEquals(250L, SubtitleOffset.stepped(0L, SubtitleOffset.STEP_MS))
        assertEquals(-250L, SubtitleOffset.stepped(0L, -SubtitleOffset.STEP_MS))
        assertEquals(SubtitleOffset.MAX_MS, SubtitleOffset.stepped(4_900L, 250L))
        assertEquals(-SubtitleOffset.MAX_MS, SubtitleOffset.stepped(-4_900L, -250L))
        assertEquals("0s", SubtitleOffset.label(0L))
        assertEquals("+1.25s", SubtitleOffset.label(1_250L))
        assertEquals("-0.50s", SubtitleOffset.label(-500L))
    }

    @Test
    fun cueHistoryDelaysExactly() {
        var history = emptyList<CueEntry>()
        history = CueHistory.record(history, CueEntry(1_000, listOf("first")))
        history = CueHistory.record(history, CueEntry(3_000, listOf("second")))
        history = CueHistory.record(history, CueEntry(5_000, emptyList()))
        // No offset: the group for right now.
        assertEquals(listOf("second"), CueHistory.displayed(history, 3_500, 0))
        // Delayed by 1s: at 3.5s the 2.5s group (first) still shows,
        // and second only appears at 4s.
        assertEquals(listOf("first"), CueHistory.displayed(history, 3_500, 1_000))
        assertEquals(listOf("second"), CueHistory.displayed(history, 4_000, 1_000))
        // The empty group clears the screen, delayed too.
        assertEquals(emptyList<String>(), CueHistory.displayed(history, 6_000, 1_000))
        // Before the first cue: nothing.
        assertEquals(emptyList<String>(), CueHistory.displayed(history, 500, 0))
    }

    @Test
    fun cueHistoryAdvancesFromSeenGroupsAndClearsEarly() {
        var history = emptyList<CueEntry>()
        history = CueHistory.record(history, CueEntry(1_000, listOf("first")))
        history = CueHistory.record(history, CueEntry(3_000, listOf("second")))
        history = CueHistory.record(history, CueEntry(5_000, emptyList()))
        // Advanced by 1s over already-seen groups (seek back/replay):
        // second shows at 2s instead of 3s.
        assertEquals(listOf("second"), CueHistory.displayed(history, 2_000, -1_000))
        // The clear also lands early.
        assertEquals(emptyList<String>(), CueHistory.displayed(history, 4_500, -1_000))
    }

    @Test
    fun cueHistoryReplacesSameStartAndCaps() {
        var history = CueHistory.record(emptyList(), CueEntry(1_000, listOf("old")))
        history = CueHistory.record(history, CueEntry(1_000, listOf("new")))
        assertEquals(1, history.size)
        assertEquals(listOf("new"), CueHistory.displayed(history, 1_500, 0))
        var big = emptyList<CueEntry>()
        for (i in 0..CueHistory.MAX_ENTRIES) {
            big = CueHistory.record(big, CueEntry(i.toLong(), listOf("c$i")))
        }
        assertEquals(CueHistory.MAX_ENTRIES, big.size)
    }

    // --- 21: frame stepping ---

    @Test
    fun frameStepUsesFrameRateAndClamps() {
        assertEquals(42L, FrameStep.stepMs(24f))
        assertEquals(33L, FrameStep.stepMs(30f))
        assertEquals(FrameStep.DEFAULT_STEP_MS, FrameStep.stepMs(0f))
        assertEquals(1_042L, FrameStep.target(1_000, 1, 24f, 60_000))
        assertEquals(958L, FrameStep.target(1_000, -1, 24f, 60_000))
        assertEquals(0L, FrameStep.target(10, -1, 24f, 60_000))
        assertEquals(60_000L, FrameStep.target(59_990, 1, 24f, 60_000))
        assertEquals("1:23.456", FrameStep.formatTimeMs(83_456))
        assertEquals("0:00.000", FrameStep.formatTimeMs(0))
        assertEquals("1:02:03.004", FrameStep.formatTimeMs(3_723_004))
    }

    // --- 22: ambient glow ---

    @Test
    fun ambientAverageAndBlend() {
        val red = (0xFF shl 24) or (255 shl 16)
        val blue = (0xFF shl 24) or 255
        val average = AmbientGlow.averageColor(intArrayOf(red, blue))
        assertEquals(127, (average shr 16) and 0xFF)
        assertEquals(127, average and 0xFF)
        // Transparent pixels do not count; nothing = no glow.
        assertEquals(0, AmbientGlow.averageColor(intArrayOf(0, 0)))
        assertEquals(red, AmbientGlow.averageColor(intArrayOf(0, red)))
        // Blend eases instead of jumping; zero means "no colour yet".
        assertEquals(blue, AmbientGlow.blend(0, blue, 0.5f))
        assertEquals(red, AmbientGlow.blend(red, 0, 0.5f))
        val halfway = AmbientGlow.blend(red, blue, 0.5f)
        assertEquals(128, (halfway shr 16) and 0xFF)
        // Strength mapping is monotonic and bounded.
        assertTrue(AmbientGlow.alphaForStrength(0) < AmbientGlow.alphaForStrength(1))
        assertTrue(AmbientGlow.alphaForStrength(1) < AmbientGlow.alphaForStrength(2))
        assertEquals(AmbientGlow.alphaForStrength(2), AmbientGlow.alphaForStrength(99))
    }

    // --- 16: snapshot ---

    @Test
    fun snapshotDefaultsToGalleryWithSafeName() {
        assertEquals(SnapshotSave.GALLERY, SnapshotSave.fromStored(0))
        assertEquals(SnapshotSave.APP_FILES, SnapshotSave.fromStored(1))
        assertEquals(SnapshotSave.GALLERY, SnapshotSave.fromStored(7))
        val name = SnapshotSave.fileName(1_766_000_000_000L)
        assertTrue(name.startsWith("LiTube_"))
        assertTrue(name.endsWith(".jpg"))
        assertTrue(name.none { it in "/\\:*?\"<>|" })
    }
}
