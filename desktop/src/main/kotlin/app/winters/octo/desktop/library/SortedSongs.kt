package app.winters.octo.desktop.library

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import app.winters.octo.desktop.AppState
import app.winters.octo.sort.GlobalPlaysSort
import app.winters.octo.sort.SortOrder
import app.winters.octo.subsonic.Song
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

// Lists this short sort at once, as the page first draws.
private const val SORT_AT_ONCE = 5_000

// The songs in `order`, sorted off the window's thread so a big library
// never stalls it. While a new order is worked out the old one stays on
// screen. Null only the first time a long list is still being sorted.
@Composable
fun rememberSorted(
    songs: List<Song>,
    order: SortOrder?,
    globalPlays: (Song) -> Long? = { it.globalPlayCount },
    version: Int = 0,
): List<Song>? {
    val sorted by produceState(
        initialValue = when {
            order == null -> songs
            songs.size <= SORT_AT_ONCE -> sortSongs(songs, order, globalPlays)
            else -> null
        },
        songs,
        order,
        version,
    ) {
        value = if (order == null) songs else withContext(Dispatchers.Default) { sortSongs(songs, order, globalPlays) }
    }
    return sorted
}

// Same as `rememberSorted`, reading hydrated global play counts from `app`
// safely off-thread when sorting by `GlobalPlaysSort`.
@Composable
fun rememberSorted(app: AppState, songs: List<Song>, order: SortOrder?): List<Song>? {
    val revision = if (order?.by == GlobalPlaysSort) app.globalPlaysRevision else 0
    val counts = remember(order, revision) {
        if (order?.by == GlobalPlaysSort) app.globalPlaysSnapshot() else emptyMap()
    }
    return rememberSorted(songs, order, { song -> counts[song.id] ?: song.globalPlayCount }, revision)
}
