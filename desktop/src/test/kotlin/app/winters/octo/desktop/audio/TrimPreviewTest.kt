package app.winters.octo.desktop.audio

import app.winters.octo.audio.EngineEvent
import app.winters.octo.audio.ErrorKind
import app.winters.octo.audio.PlaybackState
import app.winters.octo.desktop.player.QueueEntry
import app.winters.octo.subsonic.Song
import org.junit.Assert.*
import org.junit.Test

class TrimPreviewTest {
    private val engine = FakeEngine()
    private var now = 0L
    private val preview = TrimPreview(
        open = { engine },
        source = { queueItem(QueueEntry(0, Song("s", "Song")), SongAddress("song.flac")) },
        clock = { now },
    )

    @Test
    fun pauseResumeAndSeekKeepTheStreamAndOriginalClock() {
        preview.play(8000, 15000)
        val item = engine.queue.single()
        assertEquals(15000uL, item.trimEndMs)
        assertTrue(preview.loading)
        engine.heard = Heard(item.id, 8300.0, 15000)
        assertEquals(8300L, preview.position())
        assertFalse(preview.loading)
        preview.pause()
        now += 30000
        assertEquals(8300L, preview.position())
        preview.play(8300, 15000)
        preview.play(3000, 15000)
        assertEquals(3000L, preview.position())
        engine.heard = Heard(item.id, 3100.0, 15000)
        assertEquals(3100L, preview.position())
        assertEquals(listOf("load 1 at 0 from 8000 playing", "pause", "play", "seek 3000"), engine.calls)
    }

    @Test
    fun aStallRetriesOnceFromTheLastHeardPositionThenAllowsManualRetry() {
        preview.play(0, 15000)
        engine.heard = Heard(engine.ids.single(), 1050.0, 15000)
        assertEquals(1050L, preview.position())
        now += 6000
        assertEquals(1050L, preview.position())
        assertTrue(preview.loading)
        assertEquals("load 1 at 0 from 1050 playing", engine.calls.last())
        now += 12000
        assertNull(preview.position())
        assertNotNull(preview.error)
        assertFalse(preview.loading)
        assertEquals("stop", engine.calls.last())
        preview.play(1050, 15000)
        assertNull(preview.error)
        assertTrue(preview.loading)
    }

    @Test
    fun aFailureForTheOldRangeCannotInterruptTheNewOne() {
        preview.play(0, 15000)
        val old = engine.ids.single()
        preview.play(2000, 14000)
        engine.emit(EngineEvent.Error(ErrorKind.HTTP, "403", old))
        assertEquals(2000L, preview.position())
        engine.emit(EngineEvent.Error(ErrorKind.NETWORK, "timeout", engine.ids.single()))
        engine.engineState = PlaybackState.ENDED
        assertNull(preview.position())
        assertEquals(plainWords(ErrorKind.NETWORK), preview.error)
    }
}
