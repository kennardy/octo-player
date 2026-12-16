package app.winters.octo.desktop.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import app.winters.octo.desktop.AppState
import app.winters.octo.subsonic.GlobalPlayCountItem
import app.winters.octo.subsonic.Song
import app.winters.octo.subsonic.SubsonicException
import kotlinx.coroutines.delay

// Lazily hydrates missing global play counts for songs shown on the current page.
// Calls `getGlobalPlayCounts` up to twice (after 1.2s, then at 3.5s if the server
// reports `pending = true`), updating `app.globalPlaysCache` and `LibraryStore`.
@Composable
fun HydrateGlobalPlays(
    app: AppState,
    songs: List<Song>,
    scope: String = "list",
    limit: Int = if (scope == "list") 50 else 100,
) {
    val connection = app.connection
    val enabled = app.globalPlays
    val cappedLimit = limit.coerceIn(1, 100)
    // Snapshot candidates from `songs` (without observing `globalPlaysCache` here)
    // so incoming results never cancel and restart an active hydration pass.
    val candidates = remember(songs, cappedLimit) {
        val seen = HashSet<String>()
        val list = ArrayList<Song>(minOf(songs.size, cappedLimit))
        for (song in songs) {
            if ((song.globalPlayCount ?: 0L) <= 0L && seen.add(song.id)) {
                list.add(song)
                if (list.size >= cappedLimit) break
            }
        }
        list
    }
    val candidateIds = remember(candidates) { candidates.map { it.id } }
    LaunchedEffect(connection, enabled, scope, candidateIds) {
        if (!enabled || connection == null || candidates.isEmpty()) return@LaunchedEffect
        val client = connection.client
        var remaining = candidates.filter { app.globalPlayCountOf(it) == null && !app.isGlobalPlaysAttempted(it.id) }
        if (remaining.isEmpty()) return@LaunchedEffect
        val delays = longArrayOf(1_200L, 2_300L)
        for ((attempt, waitMs) in delays.withIndex()) {
            delay(waitMs)
            remaining = remaining.filter { app.globalPlayCountOf(it) == null }
            if (remaining.isEmpty()) return@LaunchedEffect
            val items = remaining.map { song ->
                GlobalPlayCountItem(
                    id = song.id,
                    artist = song.artist ?: song.displayArtist,
                    title = song.title,
                    album = song.album,
                )
            }
            val result = try {
                client.getGlobalPlayCounts(items, scope = scope)
            } catch (_: SubsonicException) {
                return@LaunchedEffect
            }
            if (result.counts.isNotEmpty()) {
                app.recordGlobalPlays(result.counts)
            }
            if (!result.pending || attempt == delays.lastIndex) {
                app.markGlobalPlaysAttempted(remaining.map { it.id })
                return@LaunchedEffect
            }
        }
    }
}
