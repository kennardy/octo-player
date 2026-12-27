package app.winters.octo.playback

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.MediaItem
import app.winters.octo.OctoApp
import app.winters.octo.catalog.SourceDao
import app.winters.octo.data.Session
import app.winters.octo.data.SessionRepository
import app.winters.octo.data.SessionState
import app.winters.octo.offline.OfflineDownloads
import app.winters.octo.subsonic.TRACK_TRIM
import app.winters.octo.subsonic.TrackTrim
import app.winters.octo.ui.common.Feedback
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*

@Singleton
class AndroidTrims @Inject constructor(
    @ApplicationContext private val context: Context,
    private val sessions: SessionRepository,
    private val sources: SourceDao,
    private val feedback: Feedback,
    private val offline: OfflineDownloads,
    private val drops: VersionDrops,
) {
    private var cache: PersonalTrims? = null
    var session by mutableStateOf<Session?>(null)
        private set
    private val current = MutableStateFlow<Map<String, TrackTrim>>(emptyMap())
    val rows = current.asStateFlow()
    var edit by mutableStateOf<Pair<String, String>?>(null)
    private var job: Job? = null

    fun start(scope: CoroutineScope) {
        if (job != null) return
        job = scope.launch {
            sessions.state.map { (it as? SessionState.SignedIn)?.session?.takeIf { s ->
                "$TRACK_TRIM:1" in s.extensions
            } }.distinctUntilChanged().collectLatest { s ->
                edit = null
                current.value = emptyMap()
                session = s
                cache = null
                if (s == null) return@collectLatest
                val key = UUID.nameUUIDFromBytes("${s.sourceId}\u0000${s.client.username}".toByteArray())
                val mine = PersonalTrims(File(context.filesDir, "trims/$key.json"))
                cache = mine
                mine.restore()
                publish(s, mine)
                while (isActive) {
                    try {
                        val previous = mine.rows.value
                        val resets = mine.refresh(s.client)
                        val replaced = previous.filter { (id, trim) ->
                            mine[id]?.let { it.fileRevision != trim.fileRevision } == true
                        }.keys + resets
                        if (replaced.isNotEmpty()) {
                            replaced.forEach { offline.invalidateAndRefetch(s.sourceId, it) }
                            drops.drop(s.sourceId, replaced)
                        }
                        publish(s, mine)
                        for (id in resets) {
                            val song = s.client.song(id)
                            feedback.show("Audio updated. Your trim for “${song.title}” was reset.", "Trim again", {
                                if (session === s) edit = id to song.title
                            })
                        }
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { /* Keep the last good snapshot while offline. */ }
                    delay(60000)
                }
            }
        }
    }

    suspend fun save(s: Session, trim: TrackTrim) {
        check(session === s)
        val mine = requireNotNull(cache)
        mine.save(s.client, trim)
        publish(s, mine)
    }

    private suspend fun publish(s: Session, mine: PersonalTrims) {
        val rows = mine.rows.value
        val links = rows.keys.chunked(400).flatMap { sources.libraryLinks(s.sourceId, it) }
        if (session === s && mine.rows.value === rows) {
            current.value = rows + links.associate { it.trackId to rows.getValue(it.serverId) }
        }
    }

    fun forItem(item: MediaItem): TrackTrim? {
        val s = session ?: return null
        val stream = item.localConfiguration?.uri?.toString()?.let(::parseStreamUri)
        val source = stream?.sourceId ?: item.mediaMetadata.extras?.getString(EXTRA_DOWNLOAD_SOURCE_ID)
        val id = stream?.serverId ?: item.mediaMetadata.extras?.getString(EXTRA_DOWNLOAD_SERVER_ID)
        if (source != s.sourceId || id == null || stream?.find == true) return null
        return rows.value[id]
    }
}

@Composable
fun personalTrim(id: String): TrackTrim? {
    val app = LocalContext.current.applicationContext as? OctoApp ?: return null
    return app.trims.rows.collectAsState().value[id]
}

private const val PERSONAL_TRIM = "app.winters.octo.personalTrim"

internal fun MediaItem.personalRange(trim: TrackTrim?): MediaItem {
    val extras = mediaMetadata.extras
    val applied = extras?.getBoolean(PERSONAL_TRIM) == true
    if (!applied && (trim == null || clippingConfiguration != MediaItem.ClippingConfiguration.UNSET)) return this
    val range = if (trim == null) MediaItem.ClippingConfiguration.UNSET
        else MediaItem.ClippingConfiguration.Builder().setStartPositionMs(trim.startMs).setEndPositionMs(trim.endMs).build()
    if (range == clippingConfiguration) return this
    val updated = android.os.Bundle(extras ?: android.os.Bundle.EMPTY)
    if (trim == null) updated.remove(PERSONAL_TRIM) else updated.putBoolean(PERSONAL_TRIM, true)
    return buildUpon().setMediaMetadata(mediaMetadata.buildUpon().setExtras(updated).build()).setClippingConfiguration(range).build()
}

internal val MediaItem.personalLength: Long?
    get() = if (mediaMetadata.extras?.getBoolean(PERSONAL_TRIM) == true) {
        clippingConfiguration.run { if (endPositionMs > startPositionMs) endPositionMs - startPositionMs else null }
    } else null
