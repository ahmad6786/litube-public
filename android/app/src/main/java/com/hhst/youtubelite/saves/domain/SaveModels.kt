package com.hhst.youtubelite.saves.domain

/** A local personal list that can receive a fixture video through a typed request. */
data class SavePlaylist(val id: String, val title: String)

/**
 * What the save sheet hands back to its host. The host decides how the request is recorded;
 * selecting a target never mutates the local fixture or shows a saved badge.
 */
sealed interface SaveDestination {
    data object WatchLater : SaveDestination
    data class Playlist(val id: String, val title: String) : SaveDestination
}

data class NewPlaylistDraft(val title: String = "", val description: String = "")

/** Server-backed playlist entry for the live save sheet; [contains] is the server's own flag. */
data class SaveChoice(val id: String, val title: String, val contains: Boolean)

/** Collection reads and confirmed writes for the current storage scope. */
interface SaveRepository {
    suspend fun choices(videoId: String): List<SaveChoice>
    suspend fun setContaining(playlistId: String, videoId: String, contains: Boolean)
    suspend fun saveWatchLater(videoId: String)
    suspend fun create(title: String, description: String, videoId: String): SaveChoice

    /** Saves a playlist itself to the signed-in library (server "like" on the playlist). */
    suspend fun savePlaylistToLibrary(playlistId: String)

    /**
     * mod.71: creates a brand-new playlist with nothing in it (the
     * «التحميل لاحقًا» playlist is made fresh and empty this way, on
     * first need or from Settings). Signed in this is a real private
     * YouTube playlist; signed out it is a list on this device, the
     * same split Watch Later already uses. Default: unsupported, so
     * fixture repositories keep compiling unchanged.
     */
    suspend fun createEmpty(title: String): SaveChoice =
        throw UnsupportedOperationException("Empty playlist creation is unavailable")

    /** mod.71: renames an existing playlist in place. */
    suspend fun rename(playlistId: String, title: String): Unit =
        throw UnsupportedOperationException("Playlist rename is unavailable")

    /**
     * mod.71: the playlists a swipe direction can be pointed at,
     * without needing a video first (Settings picker). [contains]
     * is always false here; it only means something per video.
     */
    suspend fun playlists(): List<SaveChoice> =
        throw UnsupportedOperationException("Playlist listing is unavailable")
}
