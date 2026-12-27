package app.winters.octo.desktop.search

import app.winters.octo.catalog.searchKey
import app.winters.octo.desktop.library.LibraryIndex
import app.winters.octo.subsonic.Artist

// This loose comparison only suggests a known full name in search. Never
// use it to identify an artist or merge credits, albums or tracks.
private fun phoneticKey(value: String): String = buildString {
    for (letter in value.replace("oo", "u")) {
        append(when (letter) {
            'а' -> "a"
            'б' -> "b"
            'в' -> "v"
            'г' -> "g"
            'д' -> "d"
            'е', 'э', 'и', 'i' -> "e"
            'ж' -> "zh"
            'з' -> "z"
            'й', 'ы' -> "y"
            'к' -> "k"
            'л' -> "l"
            'м' -> "m"
            'н' -> "n"
            'о' -> "o"
            'п' -> "p"
            'р' -> "r"
            'с' -> "s"
            'т' -> "t"
            'у' -> "u"
            'ф' -> "f"
            'х' -> "h"
            'ц' -> "ts"
            'ч' -> "ch"
            'ш', 'щ' -> "sh"
            'ь', 'ъ' -> ""
            'ю' -> "yu"
            'я' -> "ya"
            else -> letter.toString()
        })
    }
}

private class ArtistQuery(query: String) {
    private val key = searchKey(query)
    private val words = key.split(' ').filter(String::isNotEmpty)
    private val phonetic = if (key.length >= 5 && key.any { it in 'а'..'я' }) phoneticKey(key) else null

    fun rank(name: String): Int {
        val candidate = searchKey(name)
        return when {
            candidate == key -> 0
            phonetic != null && candidate.any { it in 'a'..'z' } && phoneticKey(candidate) == phonetic -> 1
            candidate.startsWith(key) -> 2
            words.all(candidate::contains) -> 3
            else -> 4
        }
    }
}

internal fun artistRank(query: String, name: String) = ArtistQuery(query).rank(name)

internal fun profileMatches(index: LibraryIndex, query: String): List<Artist> {
    val term = ArtistQuery(query)
    return index.profiles.artists.mapNotNull { artist ->
        val rank = term.rank(artist.name)
        if (rank == 4) null else rank to artist
    }.sortedBy { it.first }.map { it.second }
}
