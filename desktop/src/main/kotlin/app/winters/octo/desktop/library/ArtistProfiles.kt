package app.winters.octo.desktop.library

import app.winters.octo.catalog.groupAlbums
import app.winters.octo.catalog.searchKey
import app.winters.octo.sort.SortList
import app.winters.octo.subsonic.Album
import app.winters.octo.subsonic.Artist
import app.winters.octo.subsonic.ArtistRef
import app.winters.octo.subsonic.Song

data class ArtistLibrary(val releases: List<Album>, val appearances: List<Album>, val songs: List<Song>)

private val separator = Regex("""^(?:[,;&+/]|(?:and|x|vs|with|feat|ft|featuring)\b\.?)\s*""", RegexOption.IGNORE_CASE)
private val guest = Regex("""^(?:feat|ft|featuring)\b""", RegexOption.IGNORE_CASE)

private data class Credit(val people: List<ArtistRef>, val main: List<ArtistRef>)

// Only accept a complete match against separate, identified credits on the
// same recording. Punctuation alone says nothing about a band's name.
private fun credit(name: String, refs: List<ArtistRef>): Credit? {
    if (refs.size < 2 || refs.any { it.name.equals(name, true) }) return null
    val candidates = refs.filter { it.id.isNotBlank() && it.name.isNotBlank() }.sortedByDescending { it.name.length }
    val people = mutableListOf<ArtistRef>()
    var rest = name.trim()
    var mainCount: Int? = null
    while (rest.isNotEmpty()) {
        val person = candidates.firstOrNull { rest.startsWith(it.name, ignoreCase = true) } ?: return null
        if (people.any { it.id == person.id }) return null
        people += person
        rest = rest.drop(person.name.length).trimStart()
        if (rest.isEmpty()) break
        val join = separator.find(rest)?.value ?: return null
        if (guest.containsMatchIn(join) && mainCount == null) mainCount = people.size
        rest = rest.drop(join.length)
        if (rest.isEmpty()) return null
    }
    return if (people.size > 1) Credit(people, people.take(mainCount ?: people.size)) else null
}

// One directory per immutable library snapshot. The original entities and
// server IDs stay intact for playback, downloads, favourites and scrobbling.
class ArtistProfiles(private val index: LibraryIndex) {
    private val byId = index.artists.associateByTo(linkedMapOf()) { it.id }
    private val credits = mutableMapOf<String, Credit>()
    private val owners = mutableMapOf<String, Set<String>>()
    private val byName: Map<String, List<Artist>>
    private val joinedNames: Map<String, List<ArtistRef>>
    val artists: List<Artist>

    init {
        val albums = index.albums.associateBy { it.id }
        fun include(ref: ArtistRef) {
            if (ref.id.isNotBlank() && ref.name.isNotBlank()) byId.getOrPut(ref.id) { Artist(ref.id, ref.name) }
        }
        val jointReleases = mutableMapOf<String, Credit>()
        fun check(album: Album, people: List<ArtistRef>) {
            if (people.size < 2 || album.id in jointReleases) return
            val joined = credit(album.artist, people) ?: album.displayArtist?.let { credit(it, people) } ?: return
            jointReleases[album.id] = joined
            val id = album.artistId ?: return
            // Some albums carry a multi-person display name but the first
            // performer's own ID. Never turn that ID into a joint artist.
            val indexedName = byId[id]?.name
            if (joined.people.none { it.id == id } && (indexedName == null ||
                    indexedName.equals(album.artist, true) || indexedName.equals(album.displayArtist, true))) {
                credits[id] = joined
            }
        }
        for (album in index.albums) {
            album.artists.forEach(::include)
            check(album, album.artists)
        }
        for (song in index.songs) {
            song.artists.forEach(::include)
            val album = albums[song.albumId] ?: continue
            check(album, song.albumArtists)
            check(album, song.artists)
        }
        for (album in index.albums) {
            val joined = jointReleases[album.id] ?: credits[album.artistId]
            owners[album.id] = if (joined != null) joined.main.mapTo(hashSetOf()) { it.id }
            else buildSet {
                album.artistId?.let(::add)
                album.artists.filter { it.id.isNotBlank() }.forEach { add(it.id) }
            }
        }
        joinedNames = buildMap {
            for ((id, joined) in jointReleases) {
                val album = albums.getValue(id)
                for (name in listOfNotNull(album.artist, album.displayArtist)) {
                    if (credit(name, joined.people) != null) put(name.trim().lowercase(), joined.people)
                }
            }
        }
        artists = byId.values.filterNot { it.id in credits }
        byName = artists.groupBy { it.name.trim().lowercase() }
    }

    fun participants(id: String?, name: String = ""): List<ArtistRef> =
        credits[id]?.people ?: joinedNames[name.trim().lowercase()].orEmpty()

    // A provider's routing ID can point to the same person as a library ID.
    // Local namesakes (or two different MusicBrainz IDs) must stay separate.
    fun resolve(artist: Artist): Artist {
        byId[artist.id]?.let { return it }
        val candidates = byName[artist.name.trim().lowercase()].orEmpty()
        val mbid = artist.musicBrainzId?.takeIf { it.isNotBlank() }
        return candidates.singleOrNull { mbid == null || it.musicBrainzId.isNullOrBlank() || it.musicBrainzId == mbid } ?: artist
    }

    fun contains(id: String) = id in byId && id !in credits

    fun library(id: String): ArtistLibrary {
        val releases = sortAlbums(index.albums.filter { owners[it.id]?.contains(id) == true }.map { album ->
            val joint = participants(album.artistId, album.displayArtist ?: album.artist)
            if (joint.isEmpty()) album else album.copy(artists = joint)
        }, SortList.ArtistAlbums.default)
        val own = releases.mapTo(hashSetOf()) { it.id }
        val other = index.songs.filter { song ->
            song.albumId !in own && (song.artistId == id || song.artists.any { it.id == id } ||
                credits[song.artistId]?.people?.any { it.id == id } == true)
        }
        val appeared = other.mapNotNullTo(hashSetOf()) { it.albumId }
        val appearances = sortAlbums(index.albums.filter { it.id in appeared }, SortList.ArtistAlbums.default)
        val songs = songsAlbumByAlbum(index.songs.filter { it.albumId in own }, releases) +
            songsAlbumByAlbum(other, appearances) + other
        return ArtistLibrary(releases, appearances, songs.distinctBy { it.id })
    }
}

// A library may hold just one track from a full release. Keep its local
// tracks, but link to the complete edition if the catalogue has more.
fun profileReleases(local: List<Album>, catalog: List<Album>): List<Album> {
    val result = (local + catalog.filterNot { it.isExternal }).distinctBy { it.id }.toMutableList()
    val ids = result.mapTo(hashSetOf()) { it.id }
    val titles = result.indices.groupByTo(mutableMapOf()) { searchKey(result[it].name) }
    for (album in catalog) {
        if (!album.isExternal || !ids.add(album.id)) continue
        val title = searchKey(album.name)
        val same = titles[title]?.firstOrNull {
            val existing = result[it]
            title.isNotEmpty() && (existing.year == null || album.year == null || existing.year == album.year) &&
                (existing.musicBrainzId.isNullOrBlank() || album.musicBrainzId.isNullOrBlank() || existing.musicBrainzId == album.musicBrainzId)
        }
        if (same == null) {
            titles.getOrPut(title) { mutableListOf() }.add(result.size)
            result.add(album)
        } else if (result[same].songCount < album.songCount) {
            val owned = result[same]
            result[same] = album.copy(
                displayArtist = owned.displayArtist ?: owned.artist.takeIf { it.isNotBlank() } ?: album.displayArtist,
                artists = owned.artists.ifEmpty { album.artists },
                releaseTypes = album.releaseTypes.ifEmpty { owned.releaseTypes },
                year = album.year ?: owned.year,
            )
        }
    }
    return sortAlbums(result, SortList.ArtistAlbums.default)
}

// Ties without play counts are spread over releases, so an unranked
// preview doesn't consist solely of the first album in the library.
fun localHighlights(songs: List<Song>): List<Song> {
    val positions = mutableMapOf<String?, Int>()
    return songs.map { song ->
        val position = positions[song.albumId] ?: 0
        positions[song.albumId] = position + 1
        song to position
    }.sortedWith(
        compareByDescending<Pair<Song, Int>> { it.first.globalPlayCount ?: it.first.playCount ?: 0L }
            .thenBy { it.second },
    ).map { it.first }
}

// These albums are links, never sources for "All songs". Only the
// credited track belongs there. Require an actual album artist credit.
fun guestReleases(artist: Artist, songs: List<Song>): List<Album> {
    fun isArtist(ref: ArtistRef) = ref.id == artist.id ||
        (artist.name.isNotBlank() && ref.name.equals(artist.name, ignoreCase = true))
    return songs.mapNotNull { song ->
        val id = song.albumId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val title = song.album?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
        val owner = song.albumArtists.firstOrNull() ?: return@mapNotNull null
        if (!song.isExternal || owner.name.isBlank() || song.albumArtists.any(::isArtist) || !song.artists.any(::isArtist)) {
            return@mapNotNull null
        }
        Album(
            id, title, owner.name, owner.id, song.displayAlbumArtist, song.albumArtists,
            coverArt = song.coverArt, year = song.year, isExternal = true,
        )
    }.distinctBy { it.id }
}

fun profileShelves(releases: List<Album>, appearances: List<Album>): List<ArtistShelf> {
    val own = releases.mapTo(hashSetOf()) { it.id }
    val names = releases.groupBy { searchKey(it.name) }
    val others = appearances.distinctBy { it.id }.filterNot { appearance ->
        appearance.id in own || names[searchKey(appearance.name)].orEmpty().any { release ->
            (!appearance.musicBrainzId.isNullOrBlank() && appearance.musicBrainzId == release.musicBrainzId) ||
                (!appearance.artistId.isNullOrBlank() && (appearance.artistId == release.artistId ||
                    release.artists.any { it.id == appearance.artistId })) ||
                (appearance.isExternal && release.isExternal && appearance.year == release.year)
        }
    }
    return groupAlbums(releases + others) { it.id in own }.map { (kind, albums) ->
        ArtistShelf(kind.name, kind.title, albums)
    }
}
