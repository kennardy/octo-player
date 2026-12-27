package app.winters.octo.desktop

import androidx.compose.runtime.*
import app.winters.octo.desktop.audio.EnginePlayer
import app.winters.octo.desktop.audio.LOCAL_PREFIX
import app.winters.octo.desktop.listening.listeningFolder
import app.winters.octo.desktop.server.Connection
import app.winters.octo.desktop.settings.key
import app.winters.octo.desktop.songfix.effectiveLibrarySongId
import app.winters.octo.desktop.system.isOpenedFile
import app.winters.octo.desktop.ui.showTrim
import app.winters.octo.playback.PersonalTrims
import app.winters.octo.playback.isRadio
import app.winters.octo.subsonic.*
import java.io.File
import kotlinx.coroutines.*

class DesktopTrims(private val app: AppState, private val root: File?) {
    internal var togglePreview: (() -> Boolean)? = null
    private var rows by mutableStateOf(emptyMap<String,TrackTrim>())
    private var sync: Job? = null
    private var account: String? = null
    private var cache: PersonalTrims? = null
    operator fun get(song: Song) = rows[app.effectiveLibrarySongId(song)]
    fun offered(song: Song) = app.connection?.supports(TRACK_TRIM) == true && !isRadio(song.id) &&
        !isOpenedFile(song.id) && !song.id.startsWith(LOCAL_PREFIX) &&
        (!song.isExternal || app.fetches?.landedId(song.id) != null)

    fun follow(connection: Connection?) {
        sync?.cancel()
        val next = connection?.takeIf { it.supports(TRACK_TRIM) }
        if (next?.server?.key != account) {
            account = next?.server?.key
            cache = next?.let { c -> PersonalTrims(root?.let { File(listeningFolder(it, c.server), "trims.json") }) }
            update(emptyMap())
        }
        val mine = cache ?: return
        if (next == null) return
        sync = app.scope.launch {
            mine.restore()
            if (mine === cache) update(mine.rows.value)
            while (isActive && mine === cache) {
                try {
                    val previous = mine.rows.value
                    val resets = mine.refresh(next.client)
                    if (mine !== cache) break
                    val replaced = previous.filter { (id, trim) ->
                        mine[id]?.let { it.fileRevision != trim.fileRevision } == true
                    }.keys + resets
                    replaced.forEach { id ->
                        if (app.offline.localFile(id) != null) app.offline.invalidateAndRefetch(id)
                    }
                    update(mine.rows.value)
                    resets.forEach { id ->
                        val song = app.library?.index?.songs?.find { it.id == id } ?: runCatching { next.client.song(id) }.getOrNull()
                        if (song != null && mine === cache) {
                            val text = "Audio updated. Your trim for “${song.title}” was reset."
                            app.passingNotice(text, NoticeAction(text, "Trim again") { showTrim(app, song) })
                        }
                    }
                } catch (e: CancellationException) { throw e }
                catch (_: SubsonicException) { /* Keep the last good account snapshot offline. */ }
                delay(60000)
            }
        }
    }

    suspend fun save(connection: Connection, trim: TrackTrim) {
        check(connection.server.key == account)
        val mine = requireNotNull(cache)
        mine.save(connection.client, trim)
        if (mine === cache) update(mine.rows.value)
    }

    private fun update(value: Map<String,TrackTrim>) {
        rows = value
        (app.player as? EnginePlayer)?.applyTrims(value)
    }
}
