package app.winters.octo.discovery

import kotlin.math.abs

const val ARTIST_DISCOGRAPHY_BATCH_SIZE = 5
const val ARTIST_DISCOGRAPHY_INITIAL_ONLINE_ALBUMS = 40
const val ARTIST_DISCOGRAPHY_DURATION_TOLERANCE_SEC = 12

private val BRACKET_TAG = Regex("""[\(\[]([^\)\]]+)[\)\]]""")
private val TRAILING_DASH_META = Regex(
    """\s*[-–—]\s*(?:remaster(?:ed)?(?:\s+\d{4})?|\d{4}\s+remaster(?:ed)?|single\s+version|album\s+version|radio\s+edit|explicit|clean|original\s+mix|bonus\s+track|deluxe(?:\s+edition)?)\s*$""",
    RegexOption.IGNORE_CASE,
)
private val FEAT_SUFFIX = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.+$""", RegexOption.IGNORE_CASE)
private val NON_ALNUM = Regex("""[^\p{L}\p{N}\s]+""")
private val WHITESPACE = Regex("""\s+""")

// Parenthetical/bracket annotations that do not represent a distinct recording
// when deduplicating the same song across a single, album, and deluxe release.
private val STRIPPABLE_TAG = Regex(
    """^(?:(?:feat\.?|ft\.?|featuring|with)\b.*|remaster(?:ed)?(?:\s+\d{4})?|\d{4}\s+remaster(?:ed)?|explicit(?:\s+version)?|clean(?:\s+version)?|radio\s+edit|album\s+version|single\s+version|original\s+mix|original\s+version|bonus\s+track|deluxe(?:\s+edition|\s+version)?|explicit\s+edit)$""",
    RegexOption.IGNORE_CASE,
)

/**
 * Normalizes a track title for cross-release artist discography deduplication.
 *
 * Keeps distinct musical versions (remix, live, acoustic, instrumental, slowed,
 * sped up, demo, etc.) while folding featuring/remaster/explicit/single tags
 * that differ between a single, studio album, and deluxe edition.
 */
fun normalizeDiscographyTitle(raw: String): String {
    var s = raw.trim()
    if (s.isEmpty()) return ""
    // Remove ignorable parenthetical/bracket tags while keeping musical variants.
    s = BRACKET_TAG.replace(s) { m ->
        val inner = m.groupValues[1].trim()
        if (STRIPPABLE_TAG.matches(inner)) " " else " (${inner.lowercase()}) "
    }
    // Strip trailing " - Remastered 2023" / " - Radio Edit" etc.
    while (true) {
        val next = TRAILING_DASH_META.replace(s, "").trim()
        if (next == s) break
        s = next
    }
    // Strip bare "feat. ..." suffix outside brackets.
    s = FEAT_SUFFIX.replace(s, "")
    s = s.lowercase()
    s = NON_ALNUM.replace(s, " ")
    return WHITESPACE.replace(s, " ").trim()
}

private fun durationsCompatible(aSec: Int, bSec: Int): Boolean {
    if (aSec <= 0 || bSec <= 0) return true
    return abs(aSec - bSec) <= ARTIST_DISCOGRAPHY_DURATION_TOLERANCE_SEC
}

/**
 * Deduplicates songs across an artist's local library and online releases.
 *
 * - Exact IDs are never duplicated.
 * - Cross-release matches (same normalized title + duration within 12s):
 *   1. Local library tracks always beat external tracks.
 *   2. Between two external tracks, a higher positive global play count wins.
 *   3. Otherwise the earlier entry (from the higher-priority album) is kept.
 */
fun <T> deduplicateArtistSongs(
    songs: List<T>,
    idOf: (T) -> String,
    titleOf: (T) -> String,
    durationSecOf: (T) -> Int,
    isExternalOf: (T) -> Boolean,
    globalPlaysOf: (T) -> Long? = { null },
): List<T> {
    if (songs.size <= 1) return songs

    val result = ArrayList<T>(songs.size)
    val seenIds = HashSet<String>(songs.size * 2)
    // Normalized title -> list of indices currently in `result`.
    val byTitle = HashMap<String, MutableList<Int>>(songs.size)

    for (song in songs) {
        val id = idOf(song)
        if (id.isNotEmpty() && !seenIds.add(id)) continue

        val key = normalizeDiscographyTitle(titleOf(song))
        if (key.isEmpty()) {
            result.add(song)
            continue
        }

        val dur = durationSecOf(song)
        val ext = isExternalOf(song)
        val bucket = byTitle[key]
        var matchIndex = -1
        if (bucket != null) {
            for (idx in bucket) {
                if (durationsCompatible(durationSecOf(result[idx]), dur)) {
                    matchIndex = idx
                    break
                }
            }
        }

        if (matchIndex < 0) {
            val newIdx = result.size
            result.add(song)
            byTitle.getOrPut(key) { mutableListOf() }.add(newIdx)
        } else {
            val existing = result[matchIndex]
            val existingExt = isExternalOf(existing)
            when {
                // Local always replaces external.
                existingExt && !ext -> result[matchIndex] = song
                // Never replace a local track with an external track.
                !existingExt && ext -> Unit
                // Both external: prefer the one with higher known global plays.
                existingExt && ext -> {
                    val newPlays = globalPlaysOf(song)?.takeIf { it > 0L } ?: 0L
                    val oldPlays = globalPlaysOf(existing)?.takeIf { it > 0L } ?: 0L
                    if (newPlays > oldPlays) result[matchIndex] = song
                }
                // Both local: keep both only if distinct local IDs? No, fold exact same song across local duplicates?
                // Keep distinct local library tracks so the user sees everything they own in their library.
                else -> {
                    val newIdx = result.size
                    result.add(song)
                    byTitle.getOrPut(key) { mutableListOf() }.add(newIdx)
                }
            }
        }
    }
    return result
}

/**
 * Release-type priority for batch-loading online albums: studio albums first,
 * then EPs, then singles, then compilations/live/remixes.
 */
fun discographyAlbumPriority(releaseTypes: List<String>): Int {
    if (releaseTypes.isEmpty()) return 0
    val lower = releaseTypes.map { it.trim().lowercase() }
    return when {
        lower.any { it == "compilation" || it == "live" || it == "remix" || it == "dj-mix" || it == "mixtape/street" } -> 4
        lower.any { it == "soundtrack" || it == "broadcast" || it == "spokenword" || it == "interview" } -> 3
        lower.any { it == "single" } -> 2
        lower.any { it == "ep" } -> 1
        else -> 0
    }
}

/**
 * Orders an artist's albums for discography loading: library albums first,
 * followed by online releases prioritized by studio albums -> EPs -> singles -> compilations,
 * newest first within each group.
 */
fun <A> orderDiscographyAlbums(
    albums: List<A>,
    isExternalOf: (A) -> Boolean,
    releaseTypesOf: (A) -> List<String>,
    yearOf: (A) -> Int?,
): List<A> {
    val local = albums.filterNot(isExternalOf)
    val external = albums.filter(isExternalOf).sortedWith(
        compareBy<A> { discographyAlbumPriority(releaseTypesOf(it)) }
            .thenByDescending { yearOf(it) ?: Int.MIN_VALUE },
    )
    return local + external
}
