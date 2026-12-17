package app.winters.octo.desktop.pages

import app.winters.octo.design.LocalReduceMotion
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import app.winters.octo.design.ControlHeight
import app.winters.octo.design.DesktopType
import app.winters.octo.design.FrameSize
import app.winters.octo.design.GlazeCapsule
import app.winters.octo.design.OctoColors
import app.winters.octo.design.OctoIcons
import app.winters.octo.design.PageSize
import app.winters.octo.design.PageType
import app.winters.octo.design.Space
import app.winters.octo.design.TextAction
import app.winters.octo.design.TitleAndActions
import app.winters.octo.design.Txt
import app.winters.octo.design.WholeTxt
import app.winters.octo.design.artworkRim
import app.winters.octo.desktop.AppState
import app.winters.octo.desktop.artistSongs
import app.winters.octo.desktop.library.LocalCovers
import app.winters.octo.desktop.library.SongColumn
import app.winters.octo.desktop.library.appearsOn
import app.winters.octo.covers.coverBucket
import app.winters.octo.desktop.library.coverRequest
import app.winters.octo.desktop.library.librarySongs
import app.winters.octo.desktop.library.monogramOf
import app.winters.octo.desktop.library.artistPlayAlbums
import app.winters.octo.desktop.library.artistShelves
import app.winters.octo.desktop.library.librarySongsOfArtist
import app.winters.octo.desktop.library.rememberSorted
import app.winters.octo.desktop.library.shelfAlbumsOf
import app.winters.octo.desktop.library.sortAlbums
import app.winters.octo.desktop.nav.Page
import app.winters.octo.desktop.nav.Visit
import app.winters.octo.desktop.server.Connection
import app.winters.octo.desktop.server.userMessage
import app.winters.octo.desktop.startArtistRadio
import app.winters.octo.radio.discoveryQuickStartPercent
import app.winters.octo.desktop.ui.ArtistMenu
import app.winters.octo.desktop.ui.HydrateGlobalPlays
import app.winters.octo.desktop.ui.Load
import app.winters.octo.desktop.ui.LoadingLine
import app.winters.octo.desktop.ui.PageSide
import app.winters.octo.desktop.ui.SongTable
import app.winters.octo.desktop.ui.rememberListState
import app.winters.octo.desktop.ui.rememberLoad
import app.winters.octo.desktop.ui.rememberOutside
import app.winters.octo.desktop.ui.rowHeightFor
import app.winters.octo.desktop.ui.show
import app.winters.octo.discovery.ARTIST_DISCOGRAPHY_BATCH_SIZE
import app.winters.octo.discovery.ARTIST_DISCOGRAPHY_INITIAL_ONLINE_ALBUMS
import app.winters.octo.discovery.cleanBiography
import app.winters.octo.discovery.deduplicateArtistSongs
import app.winters.octo.discovery.orderDiscographyAlbums
import app.winters.octo.sort.SortList
import app.winters.octo.sort.SortOrder
import app.winters.octo.subsonic.Album
import app.winters.octo.subsonic.Artist
import app.winters.octo.subsonic.Song
import app.winters.octo.subsonic.SubsonicException
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// What an artist page shows, as the server answers for them: their own
// albums newest first, their most played songs, artists like them, their
// picture (the server's own, or one it found online) and biography.
class ArtistView(
    val name: String,
    val coverArt: String?,
    val albums: List<Album>,
    val top: List<Song>,
    val similar: List<Artist>,
    val picture: String?,
    val about: String?,
)

// How many top songs show before "Show all".
private const val TOP_SHOWN = 5

// An artist: their picture (or their first letter), Play (every song, album
// by album), Shuffle, the heart, Start radio and More; their biography; top
// songs; their releases on shelves by kind (Albums, Singles and EPs,
// Compilations, Live, Appears on) when the server says, else one Albums
// shelf; artists like them; and every song as a table at the foot, read
// once it is scrolled to.
@Composable
fun ArtistPage(app: AppState, visit: Visit, id: String, name: String) {
    val connection = app.connection ?: return
    val loaded = rememberLoad(connection, id) { loadArtist(connection, id) }
    val list = rememberListState(app.navigator, visit)
    loaded.show(Modifier.padding(horizontal = PageSide)) { artist -> ArtistBody(app, id, name, artist, list) }
}

private suspend fun loadArtist(connection: Connection, id: String): ArtistView = coroutineScope {
    val artist = connection.client.artist(id)
    val info = async { runCatching { connection.client.artistInfo(id, similar = 12) }.getOrNull() }
    val byId = connection.supports("topSongsByArtistId")
    val top = async {
        try {
            connection.client.topSongs(artist.name, 10, if (byId) id else null)
        } catch (e: SubsonicException) {
            emptyList()
        }
    }
    val found = info.await()
    ArtistView(
        artist.name,
        artist.coverArt,
        sortAlbums(artist.album, SortList.ArtistAlbums.default),
        top.await(),
        found?.similarArtist.orEmpty().filter { it.id.isNotEmpty() },
        found?.largeImageUrl?.takeIf(String::isNotBlank),
        found?.biography?.let(::cleanBiography),
    )
}

@Composable
private fun ArtistBody(app: AppState, id: String, fallbackName: String, artist: ArtistView, list: androidx.compose.foundation.lazy.LazyListState) {
    val name = artist.name.ifEmpty { fallbackName }
    val index = rememberIndex(app)
    // Top songs found online are left out with "Library songs only" on.
    val settings by app.settings.state.collectAsState()
    val libraryOnly = settings.libraryOnly(app.outsideMusic)
    val topOutside = rememberOutside(app, artist.top)
    val top = remember(artist, topOutside, libraryOnly) { librarySongs(artist.top, topOutside, libraryOnly) }
    val own = remember(artist) { artist.albums.mapTo(HashSet()) { it.id } }
    // What the page counts and plays (the library's albums, or an online
    // artist's), and what its shelves show (outside albums marked).
    // The library decides whether it knows the artist, not the albums' marks.
    val known = index?.hasArtist(id) == true
    val playAlbums = remember(artist, libraryOnly, known) { artistPlayAlbums(artist.albums, libraryOnly, known) }
    val shelfAlbums = remember(artist, libraryOnly) { shelfAlbumsOf(artist.albums, libraryOnly) }
    val orderedAlbums = remember(artist) {
        orderDiscographyAlbums(artist.albums, Album::isExternal, Album::releaseTypes, Album::year)
    }
    val libraryAlbums = remember(orderedAlbums) { orderedAlbums.filterNot { it.isExternal } }
    val onlineAlbums = remember(orderedAlbums) { orderedAlbums.filter { it.isExternal } }
    val hasLocal = known || libraryAlbums.isNotEmpty()
    val hasOnline = !libraryOnly && onlineAlbums.isNotEmpty()
    val hasBothScopes = hasLocal && hasOnline
    var showLibraryOnly by remember(id, libraryOnly) { mutableStateOf(libraryOnly) }
    val effectiveLibraryOnly = libraryOnly || showLibraryOnly
    val hasPlayableDiscography = playAlbums.isNotEmpty() || (!effectiveLibraryOnly && onlineAlbums.isNotEmpty())
    // Albums by others they are on, from the library's songs, worked out
    // away from the window's thread.
    val appears by produceState(emptyList<Album>(), index, id) {
        value = index?.let { withContext(Dispatchers.Default) { appearsOn(it, id, own) } }.orEmpty()
    }
    val groups = remember(shelfAlbums, appears, known) { artistShelves(shelfAlbums, appears, own, known) }
    val scope = rememberCoroutineScope()
    // Local library songs, read once the foot of the page is reached or Play is pressed.
    var localState by remember(id, libraryOnly) { mutableStateOf<Load<List<Song>>?>(null) }
    // Online discography songs streamed in batches of albums.
    var onlineSongs by remember(id) { mutableStateOf<List<Song>>(emptyList()) }
    var onlineLoadedCount by remember(id) { mutableStateOf(0) }
    var onlineTargetCount by remember(id) { mutableStateOf(ARTIST_DISCOGRAPHY_INITIAL_ONLINE_ALBUMS) }
    var onlineLoading by remember(id) { mutableStateOf(false) }
    var onlineTriggered by remember(id) { mutableStateOf(false) }
    var onlineFailed by remember(id) { mutableStateOf<String?>(null) }

    suspend fun loadLocalSongs(): List<Song> {
        val ready = localState as? Load.Ready
        if (ready != null) return ready.data
        val loaded = when {
            !hasLocal -> emptyList()
            index != null -> withContext(Dispatchers.Default) { librarySongsOfArtist(index, id, playAlbums) }
                .takeIf { it.isNotEmpty() } ?: app.artistSongs(id)
            else -> app.artistSongs(id)
        }
        localState = Load.Ready(loaded)
        return loaded
    }

    suspend fun loadOnlineUpTo(target: Int): List<Song> {
        val client = app.connection?.client ?: return onlineSongs
        val goal = minOf(target, onlineAlbums.size)
        if (onlineLoadedCount >= goal) return onlineSongs
        onlineLoading = true
        onlineFailed = null
        var acc = onlineSongs
        var cursor = onlineLoadedCount
        try {
            while (cursor < goal) {
                val end = minOf(cursor + ARTIST_DISCOGRAPHY_BATCH_SIZE, goal)
                val slice = onlineAlbums.subList(cursor, end)
                val fetched = coroutineScope {
                    slice.map { album ->
                        async { runCatching { client.album(album.id).song }.getOrDefault(emptyList()) }
                    }.awaitAll().flatten()
                }
                acc = acc + fetched
                cursor = end
                onlineSongs = acc
                onlineLoadedCount = cursor
            }
        } catch (e: SubsonicException) {
            onlineFailed = e.userMessage()
        } finally {
            onlineLoading = false
        }
        return acc
    }

    fun readAll() {
        if (localState !is Load.Loading && localState !is Load.Ready) {
            localState = Load.Loading
            scope.launch {
                localState = try {
                    Load.Ready(loadLocalSongs())
                } catch (e: SubsonicException) {
                    Load.Failed(e.userMessage())
                }
            }
        }
        if (!effectiveLibraryOnly && onlineAlbums.isNotEmpty()) {
            onlineTriggered = true
        }
    }

    LaunchedEffect(id, onlineTriggered, onlineTargetCount, effectiveLibraryOnly) {
        if (onlineTriggered && !effectiveLibraryOnly && onlineAlbums.isNotEmpty() && onlineLoadedCount < minOf(onlineTargetCount, onlineAlbums.size)) {
            loadOnlineUpTo(onlineTargetCount)
        }
    }

    var topAll by remember(id) { mutableStateOf(false) }
    var topOrder by remember(id) { mutableStateOf<SortOrder?>(null) }
    var allOrder by remember(id) { mutableStateOf<SortOrder?>(null) }
    var similarAll by remember(id) { mutableStateOf(false) }
    val spots = remember(id) { HashMap<String, Int>() }
    val still = LocalReduceMotion.current
    fun jump(key: String) {
        spots[key]?.let { at -> scope.launch { if (still) list.scrollToItem(at) else list.animateScrollToItem(at) } }
    }
    val localSongs = (localState as? Load.Ready)?.data.orEmpty()
    val playsRev = app.globalPlaysRevision
    val rawSongs = remember(localSongs, onlineSongs, effectiveLibraryOnly, playsRev) {
        if (effectiveLibraryOnly) {
            localSongs
        } else {
            deduplicateArtistSongs(
                localSongs + onlineSongs,
                idOf = Song::id,
                titleOf = Song::title,
                durationSecOf = Song::duration,
                isExternalOf = Song::isExternal,
                globalPlaysOf = app::globalPlayCountOf,
            )
        }
    }
    val songs = rememberSorted(app, rawSongs, allOrder) ?: rawSongs
    val sortedTop = rememberSorted(app, top, topOrder) ?: top
    HydrateGlobalPlays(app, top, scope = "artist")
    HydrateGlobalPlays(app, rawSongs, scope = "artist")

    fun playAll(shuffle: Boolean) {
        scope.launch {
            val loaded = try {
                val loc = loadLocalSongs()
                if (effectiveLibraryOnly || onlineAlbums.isEmpty()) {
                    loc
                } else {
                    val ext = loadOnlineUpTo(onlineTargetCount)
                    deduplicateArtistSongs(
                        loc + ext,
                        idOf = Song::id,
                        titleOf = Song::title,
                        durationSecOf = Song::duration,
                        isExternalOf = Song::isExternal,
                        globalPlaysOf = app::globalPlayCountOf,
                    )
                }
            } catch (e: SubsonicException) {
                emptyList()
            }
            if (loaded.isEmpty()) app.notice = "Couldn't find songs by $name" else app.play(loaded, shuffle = shuffle)
        }
    }

    val songCount = playAlbums.sumOf { it.songCount }
    val allColumns = remember(app.globalPlays) {
        if (app.globalPlays) listOf(SongColumn.Number, SongColumn.Title, SongColumn.Album, SongColumn.Year, SongColumn.GlobalPlays, SongColumn.Favourite, SongColumn.Length)
        else listOf(SongColumn.Number, SongColumn.Title, SongColumn.Album, SongColumn.Year, SongColumn.Plays, SongColumn.Favourite, SongColumn.Length)
    }
    BoxWithConstraints {
        val columns = cardColumns(maxWidth)
        val artistColumns = cardColumns(maxWidth, PageSize.ArtistCard)
        // On a wide page the biography sits beside the name; else under the header.
        val besideName = maxWidth >= PageSize.AsideFrom
        SongTable(
            app,
            songs,
            allColumns,
            list,
            id = "artist-all",
            order = allOrder,
            onSort = { allOrder = it },
            onResetSort = { allOrder = null },
            marksAlways = !effectiveLibraryOnly && onlineAlbums.isNotEmpty(),
            empty = {
                if (hasPlayableDiscography) when {
                    localState is Load.Failed && onlineSongs.isEmpty() -> NextStep("Couldn't read their songs", (localState as Load.Failed).message, "Try again" to { localState = null; readAll() })
                    onlineFailed != null && songs.isEmpty() -> NextStep("Couldn't read their songs", onlineFailed, "Try again" to { onlineFailed = null; onlineTriggered = false; onlineTriggered = true })
                    localState is Load.Ready && !onlineLoading && (effectiveLibraryOnly || onlineLoadedCount >= minOf(onlineTargetCount, onlineAlbums.size)) -> NextStep("No songs by $name", "The server lists no songs on their albums.")
                    else -> {
                        LaunchedEffect(Unit) { readAll() }
                        LoadingLine("Reading their songs")
                    }
                }
            },
            footer = {
                if (!effectiveLibraryOnly && onlineAlbums.isNotEmpty()) {
                    val remaining = onlineAlbums.size - onlineLoadedCount
                    if (onlineLoading && songs.isNotEmpty()) {
                        item(key = "all-loading-more") {
                            LoadingLine("Loading releases ($onlineLoadedCount/${minOf(onlineTargetCount, onlineAlbums.size)})")
                        }
                    } else if (!onlineLoading && remaining > 0) {
                        item(key = "all-load-more") {
                            Box(Modifier.padding(vertical = Space.L)) {
                                GlazeCapsule(
                                    null,
                                    "Load more releases ($remaining left)",
                                    {
                                        onlineTargetCount += ARTIST_DISCOGRAPHY_INITIAL_ONLINE_ALBUMS
                                        onlineTriggered = true
                                    },
                                    height = ControlHeight.M,
                                )
                            }
                        }
                    }
                }
            },
        ) {
            val page = PageItems(this, spots)
            page.item("head") {
                EntityHeader(
                    name,
                    picture = { ArtistPicture(name, artist.coverArt, artist.picture, it) },
                    facts = artistFacts(artist.albums, libraryOnly, known),
                    control = {
                        JumpLinks(
                            app,
                            buildList {
                                if (top.isNotEmpty()) add("Top songs" to { jump("top-title") })
                                // The shelves found online share one link, to the first of them.
                                groups.filterNot { it.outside }.forEach { shelf -> add(shelf.title to { jump("group-${shelf.key}") }) }
                                groups.firstOrNull { it.outside }?.let { first -> add("Not in your library" to { jump("group-${first.key}") }) }
                                if (artist.similar.isNotEmpty()) add("Similar artists" to { jump("similar-title") })
                                if (hasPlayableDiscography) add("All songs" to { jump("all-title") })
                            },
                        )
                    },
                    aside = artist.about?.takeIf { besideName }?.let { about -> { Biography(about, beside = true) } },
                ) {
                    PlayAndShuffle({ playAll(false) }, { playAll(true) }, enabled = hasPlayableDiscography)
                    val starred = app.isArtistStarred(id, index?.artists?.firstOrNull { it.id == id }?.starred)
                    HeaderIcon(if (starred) OctoIcons.Liked else OctoIcons.Like, if (starred) "Remove from favorites" else "Add to favorites", { app.setArtistStarred(id, !starred) })
                    HeaderIcon(OctoIcons.Radio, "Start radio", { app.startArtistRadio(id, name) })
                    if (!libraryOnly && app.connection != null && besideName) {
                        TextAction(
                            "Discovery radio",
                            {
                                app.startArtistRadio(
                                    id,
                                    name,
                                    overridePercent = discoveryQuickStartPercent(settings.playback.radioDiscoveryPercent),
                                )
                            },
                            tint = OctoColors.TextSecondary,
                        )
                    }
                    MoreButton(app, "More for this artist") { close -> ArtistMenu(app, id, name, index?.artists?.firstOrNull { it.id == id }?.starred, close) }
                }
            }
            artist.about?.takeIf { !besideName }?.let { about -> page.item("about") { Biography(about) } }
            if (top.isNotEmpty()) {
                page.item("top-title") {
                    GroupTitle(
                        "Top songs",
                        action = when {
                            top.size <= TOP_SHOWN -> null
                            topAll -> "Show fewer"
                            else -> "Show all ${top.size}"
                        },
                    ) { topAll = !topAll }
                }
                page.item("top") {
                    TopSongs(
                        app,
                        if (topAll) sortedTop else sortedTop.take(TOP_SHOWN),
                        order = topOrder,
                        onSort = { topOrder = it },
                        onResetSort = { topOrder = null },
                    )
                }
            }
            if (groups.isEmpty()) {
                page.item("no-albums") {
                    NextStep(
                        "No albums by $name on this server",
                        "Their songs may be on albums filed under another artist.",
                        "Search for $name" to {
                            app.navigator.go(Page.Search)
                            app.search?.type(name)
                        },
                    )
                }
            }
            groups.forEach { shelf ->
                page.item("group-${shelf.key}") { GroupTitle(shelf.title, shelf.albums.size) }
                page.cards("group-${shelf.key}-cards", shelf.albums, columns) { AlbumCard(app, it, outside = it.isExternal) }
            }
            if (artist.similar.isNotEmpty()) {
                page.item("similar-title") {
                    GroupTitle(
                        "Similar artists",
                        action = when {
                            artist.similar.size <= artistColumns -> null
                            similarAll -> "Show fewer"
                            else -> "Show all ${artist.similar.size}"
                        },
                    ) { similarAll = !similarAll }
                }
                page.cards("similar", if (similarAll) artist.similar else artist.similar.take(artistColumns), artistColumns) { ArtistCard(app, it) }
            }
            if (hasPlayableDiscography) {
                page.item("all-title") {
                    LaunchedEffect(id, effectiveLibraryOnly) { readAll() }
                    val shownCount = songs.size.takeIf { it > 0 } ?: if (effectiveLibraryOnly) songCount.takeIf { it > 0 } else null
                    val heading = @Composable {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            WholeTxt("All songs", DesktopType.section, modifier = Modifier.weight(1f, fill = false))
                            if (shownCount != null) Txt("$shownCount", DesktopType.meta, OctoColors.TextMuted, Modifier.padding(start = Space.M))
                            if (!effectiveLibraryOnly && onlineLoading) {
                                Txt(
                                    "Loading $onlineLoadedCount/${minOf(onlineTargetCount, onlineAlbums.size)}…",
                                    DesktopType.meta,
                                    OctoColors.TextMuted,
                                    Modifier.padding(start = Space.M),
                                )
                            }
                        }
                    }
                    val spaced = Modifier.fillMaxWidth().padding(top = Space.Page, bottom = Space.S)
                    if (!hasBothScopes) {
                        Box(spaced) { heading() }
                    } else {
                        TitleAndActions(
                            if (shownCount != null) "All songs   $shownCount" else "All songs",
                            DesktopType.section,
                            spaced,
                            Space.M,
                            heading,
                        ) {
                            Row(horizontalArrangement = Arrangement.spacedBy(Space.Xs), verticalAlignment = Alignment.CenterVertically) {
                                GlazeCapsule(
                                    null,
                                    "All",
                                    {
                                        showLibraryOnly = false
                                        onlineTriggered = true
                                    },
                                    lit = !showLibraryOnly,
                                    height = ControlHeight.S,
                                )
                                GlazeCapsule(
                                    null,
                                    "In library",
                                    { showLibraryOnly = true },
                                    lit = showLibraryOnly,
                                    height = ControlHeight.S,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

// An artist page's header facts: how many albums it counts and plays, and
// their songs and time (see [artistPlayAlbums]). An artist with no album of
// their own counted says nothing of albums.
internal fun artistFacts(albums: List<Album>, libraryOnly: Boolean, known: Boolean = false): List<Fact> {
    val counted = artistPlayAlbums(albums, libraryOnly, known)
    val songCount = counted.sumOf { it.songCount }
    return listOfNotNull(
        counted.size.takeIf { it > 0 }?.let { Fact(if (it == 1) "1 album" else "$it albums") },
        songCount.takeIf { it > 0 }?.let { Fact(songsLine(it, counted.sumOf { album -> album.duration })) },
    )
}

// Their most played songs as a small table of their own, as tall as its
// rows, so the page scrolls past it.
@Composable
private fun TopSongs(
    app: AppState,
    songs: List<Song>,
    order: SortOrder?,
    onSort: (SortOrder) -> Unit,
    onResetSort: () -> Unit,
) {
    val settings by app.settings.state.collectAsState()
    val height = ControlHeight.M + FrameSize.Hairline + rowHeightFor(settings.density) * songs.size
    val topColumns = remember(app.globalPlays) {
        if (app.globalPlays) listOf(SongColumn.Number, SongColumn.Title, SongColumn.Album, SongColumn.GlobalPlays, SongColumn.Favourite, SongColumn.Length)
        else listOf(SongColumn.Number, SongColumn.Title, SongColumn.Album, SongColumn.Plays, SongColumn.Favourite, SongColumn.Length)
    }
    SongTable(
        app,
        songs,
        topColumns,
        rememberLazyListState(),
        Modifier.height(height),
        id = "artist",
        order = order,
        onSort = onSort,
        onResetSort = onResetSort,
        padding = androidx.compose.foundation.layout.PaddingValues(),
    )
}

// The biography, a few lines at first; "Read more" shows the rest. Beside
// the name it is set in the header's quiet type and needs no room under it.
@Composable
private fun Biography(text: String, beside: Boolean = false) {
    var open by remember(text) { mutableStateOf(false) }
    var clipped by remember(text) { mutableStateOf(false) }
    Column(Modifier.widthIn(max = PageSize.Reading).padding(bottom = if (beside) Space.None else Space.S)) {
        androidx.compose.foundation.text.BasicText(
            text,
            style = (if (beside) DesktopType.meta else DesktopType.body).copy(color = OctoColors.TextSecondary),
            maxLines = if (open) Int.MAX_VALUE else 3,
            overflow = TextOverflow.Ellipsis,
            onTextLayout = { if (!open) clipped = it.hasVisualOverflow },
        )
        if (clipped || open) {
            // Pulled back by the action's own padding, so its words line up
            // with the text's.
            TextAction(if (open) "Read less" else "Read more", { open = !open }, Modifier.offset(x = -Space.L))
        }
    }
}

// The artist's picture, round: the server's own, or one it found online,
// over their first letter, which shows whenever there is no picture (or
// while it loads), so the page never waits on one.
@Composable
private fun ArtistPicture(name: String, coverArt: String?, url: String?, modifier: Modifier) {
    val client = LocalCovers.current
    val context = LocalPlatformContext.current
    Box(modifier.clip(CircleShape).background(OctoColors.BackgroundTertiary), contentAlignment = Alignment.Center) {
        Txt(monogramOf(name), PageType.monogram, OctoColors.TextMuted)
        val px = with(LocalDensity.current) { PageSize.HeaderArt.roundToPx() }
        val request = remember(client, coverArt, url, px) {
            when {
                coverArt != null && client != null -> coverRequest(context, client, coverArt, coverBucket(px)).build()
                url != null -> ImageRequest.Builder(context).data(url).build()
                else -> null
            }
        }
        if (request != null) AsyncImage(model = request, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
        Box(Modifier.matchParentSize().artworkRim(CircleShape))
    }
}
