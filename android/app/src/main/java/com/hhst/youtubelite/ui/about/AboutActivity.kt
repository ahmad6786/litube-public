package com.hhst.youtubelite.ui.about

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.webkit.WebView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.content.FileProvider
import com.hhst.youtubelite.R
import com.hhst.youtubelite.core.UpdateTokenStore
import com.hhst.youtubelite.diagnostics.AppLog
import com.hhst.youtubelite.diagnostics.DiagnosticOutcome
import com.hhst.youtubelite.extractor.Extractor
import com.hhst.youtubelite.extractor.MemCache
import com.hhst.youtubelite.ui.theme.AppTheme
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.koin.java.KoinJavaComponent.get

class AboutActivity : ComponentActivity() {
    /** A GitHub API answer that is not 2xx (401/403 = token rejected, 404 = repo or asset missing). */
    private class UpdateHttpException(val code: Int) : Exception("HTTP $code")
    /** The latest release has neither the arm64 nor the universal APK. */
    private class UpdateAssetMissing : Exception("no apk asset")

    /** What the latest-release read hands to the downloader. */
    private class Release(val tag: String, val assetUrl: String, val size: Long, val apiAsset: Boolean)

    /** The mod number this build carries, read from versionName ("4.0.0-mod.28" -> 28). */
    private fun currentModNumber(): Int = runCatching {
        val name = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
        MOD_NUMBER.find(name)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 0
    }.getOrDefault(0)

    /** Mod (mod.12): apply the persisted app language below API 33 (NativeActivity does this for the rest). */
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(com.hhst.youtubelite.core.AppLocale.wrap(newBase))
    }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState); enableEdgeToEdge()
        setContent { AppTheme {
            val scope = rememberCoroutineScope()
            var status by rememberSaveable { mutableStateOf("") }
            var busy by remember { mutableStateOf(false) }
            // Mod.28: the update check needs a GitHub token. It lives in
            // UpdateTokenStore (encrypted, phone only) and is edited here.
            var tokenDialog by remember { mutableStateOf(false) }
            var tokenStored by remember { mutableStateOf(UpdateTokenStore.has(this@AboutActivity)) }
            val baseVersion = packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()
            // Mod (mod.14, fixed in mod.28): the line now shows the real
            // versionName, which carries the mod number itself
            // ("4.0.0-mod.28"). The old hardcoded CURRENT_MOD was left at
            // 21, so every build since mod.22 claimed to be mod.21.
            val version = baseVersion.ifEmpty { "mod.?" }
            fun action(name: String, work: suspend () -> String) {
                if (busy) return
                busy = true; status = getString(R.string.about_working)
                scope.launch {
                    val operation = AppLog.operation(AppLog.Category.APP, name)
                    status = runCatching { work().also { operation.finish(DiagnosticOutcome.SUCCESS) } }.getOrElse {
                        operation.finish(if (it is CancellationException) DiagnosticOutcome.CANCELLED else DiagnosticOutcome.FAILURE, "operation_failed", it)
                        getString(R.string.about_operation_failed)
                    }
                    busy = false
                }
            }
            AboutScreen(applicationInfo.loadLabel(packageManager).toString(), version, { finish() }, busy, status,
                onSource = { openUrl(SOURCE) },
                onToken = { tokenDialog = true },
                tokenStored = tokenStored,
                onUpdate = {
                    // Mod updater (mod.3): checks the mod repo, not the
                    // upstream one. Needs live progress updates while the
                    // APK downloads, so it does not use the action()
                    // helper, which only reports a status at the end.
                    if (busy) return@AboutScreen
                    busy = true; status = getString(R.string.about_working)
                    scope.launch {
                        val operation = AppLog.operation(AppLog.Category.APP, "check_mod_update")
                        try {
                            status = checkModUpdate { progress -> status = progress }
                            operation.finish(DiagnosticOutcome.SUCCESS)
                        } catch (e: CancellationException) {
                            operation.finish(DiagnosticOutcome.CANCELLED, "operation_failed", e)
                            status = getString(R.string.about_operation_failed)
                        } catch (e: UpdateHttpException) {
                            // Mod.28: one message per failure, so a rejected
                            // token reads differently from a missing repo.
                            operation.finish(DiagnosticOutcome.FAILURE, "update_http", e)
                            status = when (e.code) {
                                401, 403 -> getString(R.string.mod_update_bad_token)
                                404 -> getString(R.string.mod_update_not_found)
                                else -> getString(R.string.mod_update_failed)
                            }
                        } catch (e: UpdateAssetMissing) {
                            operation.finish(DiagnosticOutcome.FAILURE, "update_asset", e)
                            status = getString(R.string.mod_update_no_asset)
                        } catch (e: IOException) {
                            operation.finish(DiagnosticOutcome.FAILURE, "update_network", e)
                            status = getString(R.string.mod_update_network)
                        } catch (e: Exception) {
                            operation.finish(DiagnosticOutcome.FAILURE, "operation_failed", e)
                            status = getString(R.string.mod_update_failed)
                        } finally {
                            busy = false
                        }
                    }
                },
                onClear = { action("clear_cache") {
                    // mod.38: measure what the clear actually frees, and say it.
                    // "Cache cleared" with nothing to compare against was the
                    // reason he could not tell the button did anything.
                    // mod.54: artwork lives in app data (filesDir) and
                    // clear-cache keeps it, logos and thumbnails alike.
                    // Only the pre-mod.54 cacheDir copy is cleared.
                    val clearedRoots = listOf(
                        File(cacheDir, "yt-thumbs"),
                        File(cacheDir, "gallery"),
                        File(cacheDir, "thumbnails"),
                    )
                    val keptRoots = listOf(
                        File(filesDir, "channel-logos"),
                        File(filesDir, "yt-thumbs-pinned"),
                        File(filesDir, "artwork"),
                    )
                    val clearedBefore = com.hhst.youtubelite.core.CacheClearReport.sizeOf(*clearedRoots.toTypedArray())
                    var clearedAfter = clearedBefore
                    // clearCache removes HTTP cache only; cookies and WebStorage keep the account.
                    WebView(this@AboutActivity).let { it.clearCache(true); it.destroy() }
                    withContext(Dispatchers.IO) {
                        val repositories = get<com.hhst.youtubelite.data.media.ContentRepositories>(
                            com.hhst.youtubelite.data.media.ContentRepositories::class.java)
                        // Cache owners cleared individually; playback SimpleCache, downloads,
                        // local library, account and queue data are deliberately not
                        // touched: SimpleCache may be in use and the rest is user data.
                        com.hhst.youtubelite.core.YoutubeThumbnail.clearMemory()
                        get<com.hhst.youtubelite.dearrow.DeArrowService>(com.hhst.youtubelite.dearrow.DeArrowService::class.java).clear()
                        // mod.56: do NOT clear the avatar directory.
                        // It is the channelId -> logo URL index the
                        // logo pass resolves from; wiping it here made
                        // clear-cache hide logos a few at a time.
                        // Pinned logos/thumbnails in filesDir and
                        // their index are user data, not cache.
                        repositories.watch.clearMemory()
                        repositories.snapshots?.clear()
                        get<MemCache>(MemCache::class.java).clear()
                        val kv = get<com.hhst.youtubelite.core.PreferenceStore>(com.hhst.youtubelite.core.PreferenceStore::class.java)
                        kv.keys().filter { it.startsWith("extractor:metadata:") || it.startsWith("extractor:stream:") || it.startsWith("extractor:segment:") }.forEach(kv::remove)
                        listOf("gallery", "thumbnails").forEach { File(cacheDir, it).deleteRecursively() }
                        clearedAfter = com.hhst.youtubelite.core.CacheClearReport.sizeOf(*clearedRoots.toTypedArray())
                        AppLog.event(AppLog.Category.STORAGE, "cache_cleared", mapOf(
                            "owners" to "image_memory,thumbnail_disk,display_decoration,avatar_directory,page_snapshots,mem_cache,watch_cache,gallery_files",
                            "freed_bytes" to com.hhst.youtubelite.core.CacheClearReport.freed(clearedBefore, clearedAfter),
                            "kept_bytes" to com.hhst.youtubelite.core.CacheClearReport.sizeOf(*keptRoots.toTypedArray())))
                    }
                    getString(
                        R.string.about_cache_cleared_detail,
                        com.hhst.youtubelite.core.CacheClearReport.formatBytes(
                            com.hhst.youtubelite.core.CacheClearReport.freed(clearedBefore, clearedAfter)),
                        com.hhst.youtubelite.core.CacheClearReport.formatBytes(
                            com.hhst.youtubelite.core.CacheClearReport.sizeOf(*keptRoots.toTypedArray())),
                    )
                } },
                onExport = { action("export_share") {
                    val archive = withContext(Dispatchers.IO) {
                        AppLog.export(this@AboutActivity)
                    }
                    val uri = FileProvider.getUriForFile(this@AboutActivity, "$packageName.download.fileprovider", archive)
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri)
                        clipData = ClipData.newRawUri("diagnostics", uri)
                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }, getString(R.string.about_export_logs)))
                    getString(R.string.about_export_ready)
                } })
            if (tokenDialog) UpdateTokenDialog(
                stored = tokenStored,
                onOpenPage = { openUrl(TOKEN_PAGE) },
                onSave = { value ->
                    if (value.isBlank()) {
                        status = getString(R.string.mod_update_token_empty)
                    } else {
                        UpdateTokenStore.save(this@AboutActivity, value)
                        tokenStored = true
                        tokenDialog = false
                        status = getString(R.string.mod_update_token_saved)
                    }
                },
                onClear = {
                    UpdateTokenStore.clear(this@AboutActivity)
                    tokenStored = false
                    tokenDialog = false
                    status = getString(R.string.mod_update_token_cleared)
                },
                onDismiss = { tokenDialog = false })
        } }
    }
    /**
     * Mod updater (mod.3, reworked in mod.28): checks ahmad6786/litube's
     * latest release with the GitHub token Ahmad pasted in About (kept
     * encrypted on the phone only), and when that release is a newer mod
     * than this build, downloads its arm64 APK (the universal one when a
     * release has no arm64 file) with live progress (percent + MB
     * downloaded / total MB, reported through onProgress on the main
     * thread) and then opens the install prompt.
     *
     * The mod number comes from this build's versionName
     * ("4.0.0-mod.28"), so it can never go stale the way the old
     * hardcoded CURRENT_MOD did. Manual only: nothing here runs on app
     * start.
     */
    private suspend fun checkModUpdate(onProgress: (String) -> Unit): String {
        val token = UpdateTokenStore.token(this)
        if (token.isNullOrBlank()) return getString(R.string.mod_update_no_token)
        val currentMod = currentModNumber()
        val release = withContext(Dispatchers.IO) { fetchLatestRelease(token) }
        val latestMod = MOD_NUMBER.find(release.tag)?.groupValues?.getOrNull(1)?.toIntOrNull()
            ?: error("update_check_payload")
        if (latestMod <= currentMod) return getString(R.string.mod_update_up_to_date, release.tag)
        withContext(Dispatchers.Main) { onProgress(getString(R.string.mod_update_available, release.tag)) }
        val apkFile = withContext(Dispatchers.IO) { downloadApk(token, release, onProgress) }
        val uri = FileProvider.getUriForFile(this, "$packageName.download.fileprovider", apkFile)
        startActivity(Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        })
        return getString(R.string.mod_update_downloaded, release.tag)
    }

    /** Reads the latest release with the token; the asset URL is the API one when present. */
    private fun fetchLatestRelease(token: String): Release {
        val request = Request.Builder().url(MOD_RELEASES_API)
            .header("Authorization", "Bearer $token")
            .header("Accept", "application/vnd.github+json").build()
        return get<OkHttpClient>(OkHttpClient::class.java).newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw UpdateHttpException(response.code)
            val body = response.body?.string() ?: error("Empty release response")
            val json = kotlinx.serialization.json.Json.parseToJsonElement(body)
                as kotlinx.serialization.json.JsonObject
            fun flag(key: String): Boolean = (json[key] as? kotlinx.serialization.json.JsonPrimitive)
                ?.takeUnless { it is kotlinx.serialization.json.JsonNull }?.content?.toBoolean() == true
            fun text(key: String): String = (json[key] as? kotlinx.serialization.json.JsonPrimitive)
                ?.takeUnless { it is kotlinx.serialization.json.JsonNull }?.content
                ?: error("update_check_payload")
            check(!flag("prerelease") && !flag("draft"))
            val assets = (json["assets"] as? kotlinx.serialization.json.JsonArray)
                ?.mapNotNull { it as? kotlinx.serialization.json.JsonObject }
                ?: error("update_check_payload")
            fun asset(name: String): kotlinx.serialization.json.JsonObject? = assets.firstOrNull {
                (it["name"] as? kotlinx.serialization.json.JsonPrimitive)?.content == name
            }
            // Mod.28: arm64 is what his phone installs; universal is the
            // fallback when a release has no arm64 file. No literal
            // "litube-mod.apk" any more - that name never existed here.
            val chosen = asset(ASSET_ARM64) ?: asset(ASSET_UNIVERSAL) ?: throw UpdateAssetMissing()
            val apiUrl = (chosen["url"] as? kotlinx.serialization.json.JsonPrimitive)
                ?.content?.takeIf { it.isNotBlank() }
            val browserUrl = (chosen["browser_download_url"] as? kotlinx.serialization.json.JsonPrimitive)
                ?.content?.takeIf { it.isNotBlank() }
            val url = apiUrl ?: browserUrl ?: throw UpdateAssetMissing()
            val size = (chosen["size"] as? kotlinx.serialization.json.JsonPrimitive)
                ?.content?.toLongOrNull() ?: -1L
            Release(text("tag_name"), url, size, apiUrl != null)
        }
    }

    /**
     * Downloads the release APK with the token. The API asset URL answers
     * with a redirect to a signed CDN URL, which needs no auth; the file
     * is only kept when it matches the size the release advertised.
     */
    private suspend fun downloadApk(token: String, release: Release, onProgress: (String) -> Unit): File {
        val dir = File(cacheDir, "download").apply { mkdirs() }
        val file = File(dir, "litube-mod.apk")
        val request = Request.Builder().url(release.assetUrl)
            .header("Authorization", "Bearer $token")
            .header("Accept", if (release.apiAsset) "application/octet-stream" else "*/*")
            .build()
        get<OkHttpClient>(OkHttpClient::class.java).newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw UpdateHttpException(response.code)
            val total = response.body?.contentLength() ?: -1L
            val source = response.body?.byteStream() ?: error("Empty download response")
            file.outputStream().use { out ->
                val buffer = ByteArray(64 * 1024)
                var downloaded = 0L
                var lastPercent = -1
                while (true) {
                    val read = source.read(buffer)
                    if (read == -1) break
                    out.write(buffer, 0, read)
                    downloaded += read
                    if (total > 0) {
                        val percent = ((downloaded * 100) / total).toInt()
                        if (percent != lastPercent) {
                            lastPercent = percent
                            val mbDone = downloaded / 1024.0 / 1024.0
                            val mbTotal = total / 1024.0 / 1024.0
                            withContext(Dispatchers.Main) {
                                onProgress(getString(R.string.mod_update_downloading, percent,
                                    String.format(java.util.Locale.US, "%.1f", mbDone),
                                    String.format(java.util.Locale.US, "%.1f", mbTotal)))
                            }
                        }
                    }
                }
            }
            if (release.size > 0 && file.length() != release.size) {
                file.delete()
                error("update_size_mismatch")
            }
        }
        return file
    }
    private fun openUrl(url: String) {
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
            .onFailure { Toast.makeText(this, R.string.application_not_found, Toast.LENGTH_SHORT).show() }
    }
    companion object {
        private const val SOURCE = "https://github.com/HydeYYHH/litube"
        // Mod.28: the repo the releases actually live in. The old value
        // (ahmaddergham17-pixel/litube-mod) answered 404 to every check.
        private const val MOD_REPO = "ahmad6786/litube"
        private const val MOD_RELEASES_API = "https://api.github.com/repos/$MOD_REPO/releases/latest"
        /** Release assets the updater accepts, arm64 first. */
        private const val ASSET_ARM64 = "litube-arm64.apk"
        private const val ASSET_UNIVERSAL = "litube-universal.apk"
        /** Fine-grained token page opened from the token dialog. */
        private const val TOKEN_PAGE = "https://github.com/settings/personal-access-tokens/new"
        /** The mod number inside a version name or a release tag. */
        private val MOD_NUMBER = Regex("mod\\.(\\d+)")
    }
}
