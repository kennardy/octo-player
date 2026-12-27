package app.winters.octo.desktop.server

import app.winters.octo.subsonic.ArtistInfo
import app.winters.octo.subsonic.ArtistWithAlbums
import app.winters.octo.subsonic.Song
import app.winters.octo.subsonic.SubsonicException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

internal data class ArtistCatalog(
    val releases: ArtistWithAlbums? = null,
    val popular: List<Song>? = null,
    val info: ArtistInfo? = null,
    val error: String? = null,
    val loading: Boolean = true,
)

// Owned by one sign-in. Only online views use the short-lived cache. A
// library-only view always uses the current library, including new imports.
internal class ArtistCatalogLoader(private val connection: Connection) {
    private data class Entry(val at: Long, val catalog: ArtistCatalog)
    private val cache = LinkedHashMap<String, Entry>(16, 0.75f, true)

    @Synchronized
    fun peek(id: String): ArtistCatalog? = cache[id]?.takeIf {
        System.nanoTime() - it.at < 120_000_000_000L
    }?.catalog

    @Synchronized
    private fun save(id: String, catalog: ArtistCatalog) {
        cache[id] = Entry(System.nanoTime(), catalog.copy(error = null, loading = false))
        if (cache.size > 24) cache.remove(cache.keys.first())
    }

    // Publish each answer immediately. A slow biography must never hold up
    // either playable songs or releases. Failures are retried on the next visit.
    suspend fun load(id: String, name: String, publish: (ArtistCatalog) -> Unit) = coroutineScope {
        var current = peek(id) ?: ArtistCatalog()
        val client = connection.client
        var waiting = (if (current.releases == null) 1 else 0) + (if (current.popular == null) 1 else 0)
        fun update(next: ArtistCatalog, music: Boolean = true) {
            if (music) waiting--
            current = next.copy(loading = waiting > 0)
            if (current.releases != null || current.popular != null) save(id, current)
            publish(current)
        }
        publish(current.copy(loading = waiting > 0))
        val releases = async {
            current.releases ?: try {
                client.artist(id).also { update(current.copy(releases = it)) }
            } catch (e: SubsonicException) {
                update(current.copy(error = e.userMessage()))
                null
            }
        }
        if (current.popular == null) launch {
            val label = name.ifBlank { releases.await()?.name.orEmpty() }
            try {
                val byId = id.takeIf { connection.supports("topSongsByArtistId") }
                val top = if (label.isBlank()) emptyList() else client.topSongs(label, 10, byId)
                update(current.copy(popular = top))
            } catch (e: SubsonicException) {
                update(current.copy(error = current.error ?: e.userMessage()))
            }
        }
        if (current.info == null) launch {
            try {
                val info = client.artistInfo(id, similar = 12)
                update(current.copy(info = info), music = false)
            } catch (_: SubsonicException) {
                // Optional, including when the artist has no biography.
            }
        }
    }
}
