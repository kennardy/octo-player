package app.winters.octo.discovery

import app.winters.octo.catalog.TrackEntity
import org.junit.Assert.assertEquals
import org.junit.Test

class GlobalPlaysStoreTest {
    private fun track(id: String, nativeId: String, title: String) = TrackEntity(
        id = id,
        sourceId = "server:1",
        nativeId = nativeId,
        title = title,
        searchKey = title.lowercase(),
        sortKey = title.lowercase(),
        artist = "Radiohead",
        artistId = "ar1",
        album = "OK Computer",
        albumId = "al1",
        trackNo = 1,
        discNo = 1,
        year = 1997,
        durationMs = 240_000L,
        addedAt = 0L,
        mimeType = "audio/flac",
        sizeBytes = 30_000_000L,
        artwork = null,
        uri = null,
    )

    @Test
    fun sortTracksByGlobalPlaysPlacesUnknownLastInBothDirections() {
        val tracks = listOf(
            track("m1", "s1", "Unknown Track"),
            track("m2", "s2", "Creep"),
            track("m3", "s3", "Airbag"),
            track("m4", "s4", "Electioneering"),
        )
        val counts = mapOf(
            "s2" to 2_400_000_000L,
            "s3" to 42_000_000L,
            "s4" to 363_000L,
        )
        assertEquals(
            listOf("m2", "m3", "m4", "m1"),
            sortTracksByGlobalPlays(tracks, counts, descending = true).map { it.id },
        )
        assertEquals(
            listOf("m4", "m3", "m2", "m1"),
            sortTracksByGlobalPlays(tracks, counts, descending = false).map { it.id },
        )
    }
}
