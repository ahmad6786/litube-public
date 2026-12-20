package com.hhst.youtubelite.player.additions

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.view.PixelCopy
import android.view.SurfaceView
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.hhst.youtubelite.extension.ExtensionManager
import com.hhst.youtubelite.extension.PreferenceKeys
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext

/**
 * Android half of mod.63 suggestions 16 (frame snapshot) and 22
 * (ambient glow). Both read the player's own [SurfaceView] with
 * PixelCopy, so the picture is the clean video frame — no buttons,
 * no subtitles, no chrome — and both work the same for a downloaded
 * file with no network. Nothing here touches playback itself: a
 * failed capture only reports failure, it never pauses or seeks.
 */

/** The mod.63 player preferences, read together and kept live. */
data class PlayerExtrasPrefs(
    val snapshotEnabled: Boolean = true,
    val snapshotLocation: Int = SnapshotSave.GALLERY,
    val subtitleOffsetEnabled: Boolean = true,
    val frameStepEnabled: Boolean = true,
    val ambientEnabled: Boolean = false,
    val ambientStrength: Int = 1,
    val buttonLayoutEnabled: Boolean = true,
    val buttonLayout: List<PlayerButtonSlot> = PlayerButtonLayout.DEFAULT,
)

/**
 * Current [PlayerExtrasPrefs], refreshed whenever a preference flips
 * (so coming back from Settings applies at once, no restart).
 */
@Composable
fun rememberPlayerExtrasPrefs(): PlayerExtrasPrefs {
    val manager = remember {
        org.koin.core.context.GlobalContext.getOrNull()?.getOrNull<ExtensionManager>()
    }
    var epoch by remember { mutableIntStateOf(0) }
    DisposableEffect(manager) {
        if (manager == null) {
            onDispose { }
        } else {
            val listener: (String) -> Unit = { epoch++ }
            manager.addOnChangedListener(listener)
            onDispose { manager.removeOnChangedListener(listener) }
        }
    }
    if (manager == null) return PlayerExtrasPrefs()
    return remember(manager, epoch) {
        PlayerExtrasPrefs(
            snapshotEnabled = manager.isEnabled(PreferenceKeys.PLAYER_SNAPSHOT_ENABLED),
            snapshotLocation = manager.playerSnapshotLocation(),
            subtitleOffsetEnabled = manager.isEnabled(PreferenceKeys.PLAYER_SUBTITLE_OFFSET_ENABLED),
            frameStepEnabled = manager.isEnabled(PreferenceKeys.PLAYER_FRAME_STEP_ENABLED),
            ambientEnabled = manager.isEnabled(PreferenceKeys.PLAYER_AMBIENT_GLOW_ENABLED),
            ambientStrength = manager.ambientGlowStrength(),
            buttonLayoutEnabled = manager.isEnabled(PreferenceKeys.PLAYER_BUTTON_LAYOUT_ENABLED),
            buttonLayout = PlayerButtonLayout.parse(manager.playerButtonLayout()),
        )
    }
}

/**
 * Copy the current video frame off [surface] at [width]x[height].
 * Null when the surface is gone/not ready or PixelCopy refuses
 * (some devices protect the video layer; the caller says so plainly
 * instead of saving a black picture).
 */
suspend fun captureFrame(surface: SurfaceView, width: Int, height: Int): Bitmap? {
    if (width <= 0 || height <= 0) return null
    if (!surface.holder.surface.isValid) return null
    val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    val result = suspendCancellableCoroutine<Int> { continuation ->
        runCatching {
            PixelCopy.request(surface, bitmap, { copyResult ->
                if (continuation.isActive) continuation.resume(copyResult)
            }, Handler(Looper.getMainLooper()))
        }.onFailure {
            if (continuation.isActive) continuation.resume(PixelCopy.ERROR_UNKNOWN)
        }
    }
    return if (result == PixelCopy.SUCCESS) bitmap else null
}

/**
 * Suggestion 16: save the current frame as a clean JPEG.
 * [SnapshotSave.GALLERY] puts it in Pictures/LiTube in the gallery;
 * [SnapshotSave.APP_FILES] keeps it inside the app's own files where
 * the gallery never sees it. True only when the file really landed.
 */
suspend fun saveFrameSnapshot(
    context: Context,
    surface: SurfaceView,
    location: Int,
): Boolean {
    val width = surface.width
    val height = surface.height
    val bitmap = captureFrame(surface, width, height) ?: return false
    return withContext(Dispatchers.IO) {
        runCatching {
            val name = SnapshotSave.fileName(System.currentTimeMillis())
            if (location == SnapshotSave.APP_FILES || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                // App-private folder. Pre-Android-10 gallery saving would
                // need a storage permission this app does not ask for, so
                // old phones also land here instead of failing.
                val dir = File(context.filesDir, "snapshots").apply { mkdirs() }
                FileOutputStream(File(dir, name)).use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                }
            } else {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, name)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                    put(
                        MediaStore.Images.Media.RELATIVE_PATH,
                        Environment.DIRECTORY_PICTURES + "/LiTube",
                    )
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(
                    MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY),
                    values,
                ) ?: return@runCatching false
                val written = resolver.openOutputStream(uri)?.use { out ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 92, out)
                } ?: false
                if (!written) {
                    resolver.delete(uri, null, null)
                    return@runCatching false
                }
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
            }
            true
        }.getOrDefault(false)
    }
}

/**
 * Suggestion 22 sampler: while [active], copy a tiny 48x27 frame
 * about once a second and ease the average colour toward the new
 * scene. Off by default; when off (or paused/casting/mini, which the
 * caller folds into [active]) nothing is captured at all.
 */
@Composable
fun rememberAmbientColor(surface: SurfaceView?, active: Boolean): Int {
    var color by remember { mutableIntStateOf(0) }
    LaunchedEffect(surface, active) {
        if (!active || surface == null) {
            color = 0
            return@LaunchedEffect
        }
        while (true) {
            val bitmap = captureFrame(surface, 48, 27)
            if (bitmap != null) {
                val pixels = IntArray(bitmap.width * bitmap.height)
                bitmap.getPixels(pixels, 0, bitmap.width, 0, 0, bitmap.width, bitmap.height)
                val average = AmbientGlow.averageColor(pixels)
                if (average != 0) color = AmbientGlow.blend(color, average, 0.45f)
            }
            delay(1_200L)
        }
    }
    return color
}

/**
 * The glow itself: soft colour bleeding in from the four edges of the
 * player, transparent in the middle so the picture stays untouched.
 * Drawn over the video but under the chrome and subtitles.
 */
@Composable
fun AmbientGlowOverlay(colorArgb: Int, strength: Int, modifier: Modifier = Modifier) {
    if (colorArgb == 0) return
    val alpha = AmbientGlow.alphaForStrength(strength)
    val edge = Color(colorArgb).copy(alpha = alpha)
    val clear = Color.Transparent
    Box(modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxWidth().height(72.dp).align(Alignment.TopCenter)
                .background(Brush.verticalGradient(listOf(edge, clear))),
        )
        Box(
            Modifier.fillMaxWidth().height(72.dp).align(Alignment.BottomCenter)
                .background(Brush.verticalGradient(listOf(clear, edge))),
        )
        Box(
            Modifier.fillMaxHeight().width(72.dp).align(Alignment.CenterStart)
                .background(Brush.horizontalGradient(listOf(edge, clear))),
        )
        Box(
            Modifier.fillMaxHeight().width(72.dp).align(Alignment.CenterEnd)
                .background(Brush.horizontalGradient(listOf(clear, edge))),
        )
    }
}
