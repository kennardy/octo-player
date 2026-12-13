package app.winters.octo.discovery

import app.winters.octo.catalog.TrackEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

// In-memory store of outside (`isExternal`) songs starred via `octoInstantHearts`.
// Never written into the local SQLite `track` library table so library counts,
// offline rules, and library sync remain clean; merged into Favorites UI and
// `LikeStore` until the track lands and is adopted into `liked_track`.
@Singleton
class ExternalStars @Inject constructor() {
    private val _tracks = MutableStateFlow<List<TrackEntity>>(emptyList())
    val tracks: StateFlow<List<TrackEntity>> = _tracks.asStateFlow()

    private val _ids = MutableStateFlow<Set<String>>(emptySet())
    val ids: StateFlow<Set<String>> = _ids.asStateFlow()

    fun replace(list: List<TrackEntity>) {
        val unique = list.distinctBy { it.id }
        _tracks.value = unique
        _ids.value = unique.mapTo(HashSet(unique.size)) { it.id }
    }

    fun add(track: TrackEntity) {
        _tracks.update { current ->
            listOf(track) + current.filterNot { it.id == track.id }
        }
        _ids.update { it + track.id }
    }

    fun remove(trackId: String): TrackEntity? {
        var removed: TrackEntity? = null
        _tracks.update { current ->
            val found = current.firstOrNull { it.id == trackId }
            removed = found
            if (found == null) current else current.filterNot { it.id == trackId }
        }
        if (removed != null) {
            _ids.update { it - trackId }
        }
        return removed
    }

    fun contains(trackId: String): Boolean = trackId in _ids.value

    fun clear() {
        _tracks.value = emptyList()
        _ids.value = emptySet()
    }
}
