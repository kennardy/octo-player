package app.winters.octo.discovery

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.winters.octo.catalog.TrackEntity
import app.winters.octo.data.Session
import app.winters.octo.data.SessionRepository
import app.winters.octo.data.SessionState
import app.winters.octo.subsonic.GlobalPlayCountItem
import app.winters.octo.subsonic.OCTO_GLOBAL_PLAYS
import app.winters.octo.subsonic.Song
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Collections
import javax.inject.Inject
import javax.inject.Singleton

val Session.globalPlays: Boolean get() = "$OCTO_GLOBAL_PLAYS:1" in extensions

private class GlobalPlaysDb(context: Context) : SQLiteOpenHelper(context, "global_plays_cache.db", null, 1) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS global_plays (" +
                "key TEXT PRIMARY KEY NOT NULL, " +
                "plays INTEGER NOT NULL, " +
                "updatedAt INTEGER NOT NULL)",
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
}

// Persistent local cache + reactive overlay of YouTube Music global play counts
// (`octoGlobalPlays:1`). Keyed by both server `nativeId` and merged `trackId` so
// every SongRow (library, merged, or online find) resolves in O(1) without touching
// the core Room catalog schema.
@Singleton
class GlobalPlaysStore @Inject constructor(
    @ApplicationContext context: Context,
    private val sessions: SessionRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val db = GlobalPlaysDb(context)

    private val _counts = MutableStateFlow<Map<String, Long>>(emptyMap())
    val counts: StateFlow<Map<String, Long>> = _counts.asStateFlow()

    val enabled: StateFlow<Boolean> = sessions.state
        .map { state -> (state as? SessionState.SignedIn)?.session?.globalPlays == true }
        .stateIn(scope, SharingStarted.Eagerly, false)

    private val inFlight = Collections.synchronizedSet(HashSet<String>())

    init {
        scope.launch {
            val loaded = runCatching { readAll() }.getOrDefault(emptyMap())
            if (loaded.isNotEmpty()) {
                _counts.update { current -> loaded + current }
            }
        }
    }

    fun countOf(track: TrackEntity): Long? {
        val map = _counts.value
        return map[track.nativeId] ?: map[track.id]
    }

    fun recordSongs(songs: List<Song>) {
        if (songs.isEmpty()) return
        val fresh = LinkedHashMap<String, Long>()
        for (song in songs) {
            val gp = song.globalPlayCount?.takeIf { it > 0L } ?: continue
            if (song.id.isNotEmpty()) fresh[song.id] = gp
        }
        if (fresh.isEmpty()) return
        mergeAndPersist(fresh)
    }

    fun hydrate(
        tracks: List<TrackEntity>,
        scopeName: String = "list",
        artist: String? = null,
        album: String? = null,
        maxItems: Int = 100,
    ) {
        val session = (sessions.state.value as? SessionState.SignedIn)?.session ?: return
        if (!session.globalPlays || tracks.isEmpty()) return
        val known = _counts.value
        val missing = tracks
            .asSequence()
            .filter { it.artist.isNotBlank() && it.title.isNotBlank() }
            .filter { known[it.nativeId] == null && known[it.id] == null }
            .distinctBy { it.nativeId.ifEmpty { it.id } }
            .take(maxItems)
            .toList()
        if (missing.isEmpty()) return

        val batchKey = "$scopeName:${artist.orEmpty()}:${album.orEmpty()}:${missing.take(5).joinToString(",") { it.nativeId.ifEmpty { it.id } }}"
        if (!inFlight.add(batchKey)) return

        scope.launch {
            try {
                var attempt = 0
                var remaining = missing
                while (attempt < 2 && remaining.isNotEmpty()) {
                    val items = remaining.map { t ->
                        GlobalPlayCountItem(
                            id = t.nativeId.ifEmpty { t.id },
                            artist = t.artist,
                            title = t.title,
                            album = t.album.takeIf(String::isNotBlank),
                        )
                    }
                    val result = runCatching {
                        session.client.getGlobalPlayCounts(items, scope = scopeName)
                    }.getOrNull() ?: break
                    if (result.counts.isNotEmpty()) {
                        val merged = LinkedHashMap<String, Long>(result.counts.size * 2)
                        for (t in remaining) {
                            val key = t.nativeId.ifEmpty { t.id }
                            val plays = result.counts[key] ?: continue
                            merged[key] = plays
                            if (t.id != key) merged[t.id] = plays
                        }
                        mergeAndPersist(merged)
                    }
                    if (!result.pending) break
                    remaining = remaining.filter { t ->
                        val key = t.nativeId.ifEmpty { t.id }
                        key !in result.counts
                    }
                    attempt++
                    if (attempt < 2 && remaining.isNotEmpty()) delay(2_000L)
                }
            } finally {
                inFlight.remove(batchKey)
            }
        }
    }

    private fun mergeAndPersist(entries: Map<String, Long>) {
        if (entries.isEmpty()) return
        _counts.update { current -> current + entries }
        scope.launch {
            runCatching { writeBatch(entries) }
        }
    }

    private fun readAll(): Map<String, Long> {
        val out = HashMap<String, Long>()
        db.readableDatabase.rawQuery("SELECT key, plays FROM global_plays", null).use { c ->
            while (c.moveToNext()) {
                val plays = c.getLong(1)
                if (plays > 0L) out[c.getString(0)] = plays
            }
        }
        return out
    }

    private fun writeBatch(entries: Map<String, Long>) {
        val now = System.currentTimeMillis()
        val w = db.writableDatabase
        w.beginTransaction()
        try {
            for ((key, plays) in entries) {
                if (plays <= 0L) continue
                val cv = ContentValues(3).apply {
                    put("key", key)
                    put("plays", plays)
                    put("updatedAt", now)
                }
                w.insertWithOnConflict("global_plays", null, cv, SQLiteDatabase.CONFLICT_REPLACE)
            }
            w.setTransactionSuccessful()
        } finally {
            w.endTransaction()
        }
    }
}

fun sortTracksByGlobalPlays(
    tracks: List<TrackEntity>,
    counts: Map<String, Long>,
    descending: Boolean = true,
): List<TrackEntity> = tracks.sortedWith { a, b ->
    val pa = (counts[a.nativeId] ?: counts[a.id])?.takeIf { it > 0L }
    val pb = (counts[b.nativeId] ?: counts[b.id])?.takeIf { it > 0L }
    when {
        pa == null && pb == null -> a.title.compareTo(b.title, ignoreCase = true)
        pa == null -> 1
        pb == null -> -1
        pa == pb -> a.title.compareTo(b.title, ignoreCase = true)
        descending -> pb.compareTo(pa)
        else -> pa.compareTo(pb)
    }
}
