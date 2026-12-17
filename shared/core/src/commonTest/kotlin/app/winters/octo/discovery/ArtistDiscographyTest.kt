package app.winters.octo.discovery

import org.junit.Assert.assertEquals
import org.junit.Test

class ArtistDiscographyTest {
    private data class Track(
        val id: String,
        val title: String,
        val duration: Int = 200,
        val external: Boolean = false,
        val plays: Long? = null,
    )

    private data class Rel(
        val id: String,
        val external: Boolean,
        val types: List<String> = emptyList(),
        val year: Int? = null,
    )

    @Test
    fun normalizeStripsMetadataTagsButPreservesMusicalVariants() {
        assertEquals("blinding lights", normalizeDiscographyTitle("Blinding Lights"))
        assertEquals("blinding lights", normalizeDiscographyTitle("Blinding Lights (Remastered 2023)"))
        assertEquals("blinding lights", normalizeDiscographyTitle("Blinding Lights - Radio Edit"))
        assertEquals("save your tears", normalizeDiscographyTitle("Save Your Tears (feat. Ariana Grande)"))
        assertEquals("save your tears", normalizeDiscographyTitle("Save Your Tears [Explicit]"))
        assertEquals("shoulda coulda woulda", normalizeDiscographyTitle("shoulda coulda woulda (feat. Deem Spencer & Torii Wolf)"))
        // Distinct musical variants stay distinct.
        assertEquals("blinding lights remix", normalizeDiscographyTitle("Blinding Lights (Remix)"))
        assertEquals("blinding lights live", normalizeDiscographyTitle("Blinding Lights (Live)"))
        assertEquals("blinding lights acoustic", normalizeDiscographyTitle("Blinding Lights (Acoustic)"))
    }

    @Test
    fun localTrackAlwaysBeatsExternalDuplicateAcrossReleases() {
        val songs = listOf(
            Track("ext-1", "shoulda coulda woulda (feat. Deem Spencer)", duration = 157, external = true, plays = 500_000),
            Track("loc-1", "shoulda coulda woulda", duration = 158, external = false),
            Track("ext-2", "Lean Into The Sunshine", duration = 366, external = true, plays = 1_500_000),
        )
        val deduped = deduplicateArtistSongs(songs, Track::id, Track::title, Track::duration, Track::external, Track::plays)
        assertEquals(listOf("loc-1", "ext-2"), deduped.map { it.id })
    }

    @Test
    fun externalDuplicatePrefersHigherGlobalPlaysAndKeepsDifferentDurations() {
        val songs = listOf(
            Track("ext-single", "Starboy (feat. Daft Punk)", duration = 230, external = true, plays = 100_000),
            Track("ext-album", "Starboy", duration = 231, external = true, plays = 4_200_000_000),
            Track("ext-intro", "Starboy", duration = 45, external = true, plays = 10_000),
            Track("ext-remix", "Starboy (Remix)", duration = 230, external = true, plays = 50_000),
        )
        val deduped = deduplicateArtistSongs(songs, Track::id, Track::title, Track::duration, Track::external, Track::plays)
        assertEquals(listOf("ext-album", "ext-intro", "ext-remix"), deduped.map { it.id })
    }

    @Test
    fun orderDiscographyAlbumsPutsLocalThenAlbumsEpsSinglesCompilationsNewestFirst() {
        val albums = listOf(
            Rel("comp", external = true, types = listOf("compilation"), year = 2025),
            Rel("single-new", external = true, types = listOf("single"), year = 2026),
            Rel("album-old", external = true, types = listOf("album"), year = 2021),
            Rel("local-1", external = false, types = listOf("album"), year = 2020),
            Rel("album-new", external = true, types = listOf("album"), year = 2024),
            Rel("ep-1", external = true, types = listOf("ep"), year = 2023),
        )
        val ordered = orderDiscographyAlbums(albums, Rel::external, Rel::types, Rel::year)
        assertEquals(listOf("local-1", "album-new", "album-old", "ep-1", "single-new", "comp"), ordered.map { it.id })
    }
}
