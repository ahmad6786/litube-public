package com.hhst.youtubelite.extension

import com.hhst.youtubelite.saves.domain.SaveRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * mod.71: running a PLAYLIST card swipe.
 *
 * The shared «التحميل لاحقًا» playlist (and any slot's pending new
 * playlist) is created fresh and empty the first time it is needed —
 * never matched by name against an existing playlist, so old videos
 * from some earlier list can never leak in. Its id is remembered, so
 * later swipes go straight to adding. Creating it ahead of time, and
 * renaming it, live here too so Settings and both swipe screens
 * share one path.
 *
 * Signed in, the playlist is a real private YouTube playlist through
 * the same SaveRepository the save sheet uses. Signed out, the same
 * repository keeps it as a list on this device — exactly how Watch
 * Later already behaves. A remembered id from the other source
 * (signed in vs on-device) is not reused: a fresh playlist is made
 * in the current source instead of writing across sources.
 *
 * One mutex for every slot: two fast swipes can never create the
 * same fresh playlist twice.
 */
object SwipePlaylistRunner {
    private val lock = Mutex()

    /** Saves [videoId] into [slot]'s playlist; returns its title. */
    suspend fun save(
        manager: ExtensionManager,
        repository: SaveRepository,
        slot: SwipePlaylistSlot,
        videoId: String,
    ): String = lock.withLock {
        when (val target = manager.swipePlaylistTarget(slot)) {
            SwipePlaylistTarget.DownloadLater -> {
                val title = manager.downloadLaterTitle()
                val id = usableId(manager.downloadLaterPlaylistId())
                if (id != null) {
                    repository.setContaining(id, videoId, contains = true)
                } else {
                    val createdId = createAndAdd(repository, title, videoId)
                    manager.setDownloadLaterPlaylistId(createdId)
                }
                title
            }
            is SwipePlaylistTarget.Existing -> {
                val id = usableId(target.id)
                    ?: throw CancellationException("Playlist source changed")
                repository.setContaining(id, videoId, contains = true)
                target.title.ifBlank { manager.downloadLaterTitle() }
            }
            is SwipePlaylistTarget.PendingNew -> {
                val title = target.title
                val createdId = createAndAdd(repository, title, videoId)
                manager.setSwipePlaylistTarget(slot,
                    SwipePlaylistTarget.Existing(createdId, title))
                title
            }
        }
    }

    /** Undo: takes [videoId] back out of [slot]'s playlist. */
    suspend fun undo(
        manager: ExtensionManager,
        repository: SaveRepository,
        slot: SwipePlaylistSlot,
        videoId: String,
    ) {
        val id = when (val target = manager.swipePlaylistTarget(slot)) {
            SwipePlaylistTarget.DownloadLater ->
                usableId(manager.downloadLaterPlaylistId())
            is SwipePlaylistTarget.Existing -> usableId(target.id)
            is SwipePlaylistTarget.PendingNew -> null
        } ?: return
        repository.setContaining(id, videoId, contains = false)
    }

    /**
     * Creates «التحميل لاحقًا» now, empty, from Settings. Returns its
     * title; if it already exists this does nothing and still
     * returns the title, so the button is safe to tap twice.
     */
    suspend fun createDownloadLaterNow(
        manager: ExtensionManager,
        repository: SaveRepository,
    ): String = lock.withLock {
        val title = manager.downloadLaterTitle()
        if (usableId(manager.downloadLaterPlaylistId()) == null) {
            val created = repository.createEmpty(title)
            manager.setDownloadLaterPlaylistId(created.id)
        }
        title
    }

    /**
     * Renames «التحميل لاحقًا». Before it exists this only changes
     * the name it will be created with; afterwards the playlist
     * itself is renamed and the new name is remembered only once
     * that succeeds.
     */
    suspend fun renameDownloadLater(
        manager: ExtensionManager,
        repository: SaveRepository,
        rawTitle: String,
    ): String = lock.withLock {
        val title = SwipePlaylistLogic.cleanTitle(rawTitle)
        require(title.isNotEmpty()) { "Playlist name is empty" }
        val id = usableId(manager.downloadLaterPlaylistId())
        if (id != null) repository.rename(id, title)
        manager.setDownloadLaterTitle(title)
        title
    }

    /**
     * Creates a slot's new playlist now, empty, from Settings, and
     * points the slot at it. Returns the title.
     */
    suspend fun createSlotPlaylistNow(
        manager: ExtensionManager,
        repository: SaveRepository,
        slot: SwipePlaylistSlot,
        rawTitle: String,
    ): String = lock.withLock {
        val title = SwipePlaylistLogic.cleanTitle(rawTitle)
        require(title.isNotEmpty()) { "Playlist name is empty" }
        val created = repository.createEmpty(title)
        manager.setSwipePlaylistTarget(slot,
            SwipePlaylistTarget.Existing(created.id, title))
        title
    }

    /**
     * First need: make the playlist fresh and empty, then add the
     * swiped video. If empty creation itself is refused, fall back
     * to creating it with this video inside (the save sheet's own
     * create) so the swipe still lands somewhere fresh — never in
     * an existing playlist that shares the name.
     */
    private suspend fun createAndAdd(
        repository: SaveRepository,
        title: String,
        videoId: String,
    ): String {
        val created = try {
            repository.createEmpty(title)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            return repository.create(title, "", videoId).id
        }
        repository.setContaining(created.id, videoId, contains = true)
        return created.id
    }

    /**
     * A remembered id only counts in the source it was made in:
     * on-device ids start with "local:", YouTube ids do not. An id
     * from the other source is treated as not created yet.
     */
    private fun usableId(id: String): String? {
        if (id.isBlank()) return null
        val signedIn = com.hhst.youtubelite.data.media.MediaSession.signedIn()
        return id.takeIf { it.startsWith("local:") != signedIn }
    }
}
