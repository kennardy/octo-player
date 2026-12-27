package app.winters.octo.desktop.audio

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.winters.octo.audio.EngineEvent
import app.winters.octo.audio.PlaybackState
import app.winters.octo.audio.QueueItem
import app.winters.octo.player.TrimControls
import java.util.concurrent.atomic.AtomicReference

/** Separate from the listening queue. The preview clock uses original file time. */
internal class TrimPreview(
    open: () -> AudioEngine,
    private val source: () -> QueueItem,
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) : TrimControls, AutoCloseable {
    private val engine = lazy {
        open().also { audio ->
            audio.setListener { event ->
                if (event is EngineEvent.Error && (event.itemId == null || event.itemId == currentId)) {
                    failure.set(event)
                }
            }
        }
    }
    private val failure = AtomicReference<EngineEvent.Error?>()
    @Volatile private var currentId: String? = null
    private var sequence = 0L
    private var end = 0L
    private var cursor = 0L
    private var lastProgress = 0L
    private var retried = false
    private var paused = false
    private var seeking = false

    override var toggle: (() -> Unit)? = null
    override var loading by mutableStateOf(false)
        private set
    override var error by mutableStateOf<String?>(null)
        private set

    fun play(from: Long, to: Long) {
        val audio = engine.value
        error = null
        retried = false
        if (currentId == null || end != to || failure.get() != null || audio.state() == PlaybackState.ENDED) {
            load(from, to)
        } else {
            if (from != cursor) {
                audio.seek(from)
                seeking = true
            }
            if (paused) audio.play()
        }
        paused = false
        cursor = from
        lastProgress = clock()
        loading = true
    }

    private fun load(from: Long, to: Long) {
        val id = "preview:${++sequence}"
        val item = source().copy(id = id, trimStartMs = 0uL, trimEndMs = to.toULong(), durationMs = to.toULong())
        currentId = id
        failure.set(null)
        end = to
        seeking = false
        engine.value.load(listOf(item), 0, from, true)
    }

    override fun pause() {
        if (currentId != null) engine.value.pause()
        paused = true
        loading = false
    }

    fun stop() {
        currentId = null
        loading = false
        error = null
        if (engine.isInitialized()) engine.value.stop()
    }

    private fun fail(message: String): Long? {
        stop()
        error = message
        return null
    }

    fun position(): Long? {
        val id = currentId ?: return null
        val audio = engine.value
        val now = clock()
        val heard = audio.heard()
        val state = audio.state()
        failure.get()?.takeIf { it.itemId == null || it.itemId == id }?.let { return fail(plainWords(it.kind)) }
        if (paused) return cursor
        if (heard.itemId == id) {
            val ms = heard.positionMs.toLong().coerceIn(0, end)
            // A seek is queued asynchronously. Ignore the previous position until the jump lands.
            if (seeking && kotlin.math.abs(ms - cursor) < 500) seeking = false
            if (!seeking && ms > cursor) {
                cursor = ms
                lastProgress = now
                loading = false
            }
        }
        val idle = now - lastProgress
        if (state == PlaybackState.ENDED && (heard.itemId == id || idle > 300)) {
            currentId = null
            loading = false
            return null
        }
        if (idle >= 350) loading = true
        if (!retried && idle >= 6000) {
            retried = true
            lastProgress = now
            load(cursor, end)
        } else if (retried && idle >= 12000) {
            return fail("Preview stalled. Check your connection or audio output, then press Play.")
        }
        return cursor
    }

    override fun close() {
        currentId = null
        if (engine.isInitialized()) engine.value.close()
    }
}
