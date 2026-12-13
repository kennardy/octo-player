package app.winters.octo.desktop.ui

import app.winters.octo.ui.family.SAVE
import app.winters.octo.ui.family.outsideActions
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.winters.octo.design.ControlHeight
import app.winters.octo.design.Glyph
import app.winters.octo.design.IconSize
import app.winters.octo.design.OctoColors
import app.winters.octo.design.OctoIcons
import app.winters.octo.design.OctoTooltip
import app.winters.octo.design.Space
import app.winters.octo.design.hoverLift
import app.winters.octo.desktop.AppState
import app.winters.octo.desktop.library.LibraryIndex
import app.winters.octo.desktop.library.LibraryState
import app.winters.octo.desktop.library.isOutsideSong
import app.winters.octo.desktop.library.outsideIds
import app.winters.octo.desktop.search.FetchPhase
import app.winters.octo.desktop.search.inFlight
import app.winters.octo.desktop.search.phaseText
import app.winters.octo.subsonic.Song
import kotlinx.coroutines.flow.MutableStateFlow

// The library once read, kept up to date, or null until then.
@Composable
private fun rememberLibraryIndex(app: AppState): LibraryIndex? {
    val library = app.library
    val state by remember(library) { library?.state ?: MutableStateFlow(LibraryState.Idle) }.collectAsState()
    return (state as? LibraryState.Ready)?.index
}

// Whether a song is one the server found online rather than one in the
// library (see isOutsideSong). A song with no mark from the server that
// arrives in the library once fetched stops being outside when the
// library is read again.
@Composable
fun isOutside(app: AppState, song: Song): Boolean {
    val index = rememberLibraryIndex(app)
    val canFetch = app.fetches != null
    return remember(song, index, canFetch) { isOutsideSong(song, index, canFetch) }
}

// A list's songs with each one found online that the library already holds
// as the library's own copy, the way search's songs show them: so it plays
// from the library and has the check, not a "+".
@Composable
fun rememberLibraryCopies(app: AppState, songs: List<Song>): List<Song> {
    val index = rememberLibraryIndex(app)
    return remember(songs, index) { if (index == null) songs else songs.map { if (it.isExternal) index.copyOf(it) ?: it else it } }
}

// The ids of a list's songs that are outside the library.
@Composable
fun rememberOutside(app: AppState, songs: List<Song>): Set<String> {
    val index = rememberLibraryIndex(app)
    val canFetch = app.fetches != null
    return remember(songs, index, canFetch) { outsideIds(songs, index, canFetch) }
}

// The same, as things stand, for a menu opened on some songs: whether any
// of them is outside the library.
fun AppState.anyOutside(songs: List<Song>): Boolean {
    val index = library?.index
    val canFetch = fetches != null
    return songs.any { isOutsideSong(it, index, canFetch) }
}

// The "+" that has the server add a song found online to the library: a
// ring fills while it downloads and a check shows once it is in. A failed
// one says why when hovered, and pressing it again tries again.
@Composable
fun FetchButton(
    app: AppState,
    song: Song,
    size: Dp = ControlHeight.L,
    iconSize: Dp = IconSize.Transport,
    tint: Color = OctoColors.TextPrimary.copy(alpha = 0.7f),
    ink: Color = OctoColors.TextPrimary,
) {
    // A family member who saves songs rather than adding them gets a heart.
    if (outsideActions(app.family.me).addLabel != null) {
        SaveHeart(app, song, size, iconSize, tint)
        return
    }
    if (app.instantHearts) {
        InstantHeartButton(app, song, size, iconSize, tint, ink = ink)
        return
    }
    val fetches = app.fetches ?: return
    val phases by fetches.phases.collectAsState()
    val phase = phases[song.id] ?: FetchPhase.None
    val canAsk = phase == FetchPhase.None || phase is FetchPhase.Failed
    // On its way, a press follows it in the downloads drawer, where there is one.
    val canFollow = !canAsk && phase != FetchPhase.Done && app.downloads?.supported == true
    val hint = when (phase) {
        FetchPhase.None -> "Not in your library. Press to add it"
        is FetchPhase.Failed -> "Couldn't add it: ${phase.reason}. Press to try again."
        else -> if (canFollow) "${phaseText(phase)}. Press to follow it." else phaseText(phase)
    }
    OctoTooltip(hint) {
        Box(
            Modifier
                .size(size)
                .hoverLift(CircleShape, clickable = canAsk || canFollow)
                .clickable(enabled = canAsk || canFollow) { if (canAsk) fetches.request(song.id) else app.followDownload(song.id) }
                .semantics {
                    contentDescription = "Add to your library"
                    stateDescription = phaseText(phase)
                },
            contentAlignment = Alignment.Center,
        ) {
            androidx.compose.runtime.key(song.id) {
                when (phase) {
                    FetchPhase.None -> Glyph(OctoIcons.AddToLibrary, size = iconSize, tint = tint)
                    is FetchPhase.Failed -> Glyph(OctoIcons.Info, size = iconSize, tint = OctoColors.Error)
                    else -> FetchRing(phase, iconSize, ink)
                }
            }
        }
    }
}

// A heart for an outside song on an instant-hearts server: clicking likes it
// right away and downloads quietly in the background, with a small subtle ring
// or dot beside the filled heart while the copy has not landed yet.
@Composable
fun InstantHeartButton(
    app: AppState,
    song: Song,
    size: Dp = ControlHeight.M,
    iconSize: Dp = IconSize.Toolbar,
    tint: Color = OctoColors.TextPrimary,
    likedTint: Color = OctoColors.Highlight,
    ink: Color = OctoColors.TextPrimary,
) {
    val fetches = app.fetches
    val phases by remember(fetches) { fetches?.phases ?: MutableStateFlow(emptyMap()) }.collectAsState()
    val landed = fetches?.landedId(song.id)
    val phase = phases[song.id] ?: FetchPhase.None
    val target = if (landed != null) song.copy(id = landed) else song
    val starred = app.isStarred(target)
    val stillOutside = landed == null && phase != FetchPhase.Done
    val tooltip = when {
        starred && phase.inFlight -> "In Favorites · ${phaseText(phase)}"
        starred && phase is FetchPhase.Failed -> "In Favorites (streaming) · ${phaseText(phase)}"
        starred && stillOutside -> "In Favorites · Remove from favorites"
        starred -> "Remove from favorites"
        else -> "Add to favorites"
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(Space.Xxs)) {
        OctoTooltip(tooltip) {
            Box(
                Modifier
                    .size(size)
                    .hoverLift(CircleShape)
                    .clickable { app.setStarred(listOf(target), !starred) }
                    .semantics {
                        contentDescription = if (starred) "Remove from favorites" else "Add to favorites"
                        stateDescription = if (starred) "Favorite" else "Not favorite"
                    },
                contentAlignment = Alignment.Center,
            ) {
                Glyph(
                    if (starred) OctoIcons.Liked else OctoIcons.Like,
                    size = iconSize,
                    tint = if (starred) likedTint else tint,
                )
            }
        }
        if (starred && stillOutside) {
            QuietDownloadDot(phase, ink, onFollow = { app.followDownload(song.id) })
        }
    }
}

// Small quiet status indicator shown beside a filled instant heart while the
// outside song is still downloading (or streaming after a failed fetch).
@Composable
fun QuietDownloadDot(phase: FetchPhase, ink: Color = OctoColors.TextSecondary, onFollow: (() -> Unit)? = null) {
    when {
        phase.inFlight -> OctoTooltip(phaseText(phase)) {
            Box(
                Modifier
                    .size(IconSize.Inline)
                    .then(if (onFollow != null) Modifier.clickable(onClick = onFollow) else Modifier),
                contentAlignment = Alignment.Center,
            ) {
                FetchRing(phase, IconSize.Inline - Space.Xxs, ink)
            }
        }
        phase is FetchPhase.Failed -> OctoTooltip(phaseText(phase)) {
            Box(Modifier.size(6.dp).background(OctoColors.SignalOrange.copy(alpha = 0.75f), CircleShape))
        }
        phase == FetchPhase.None -> OctoTooltip("Not in your library yet") {
            Box(Modifier.size(5.dp).background(ink.copy(alpha = 0.45f), CircleShape))
        }
        else -> Unit
    }
}

// The heart that saves a song found online for a family member whose songs
// are saved rather than added: it plays from the internet, and shows in
// Family under Saved, where a copy can be asked for.
@Composable
private fun SaveHeart(app: AppState, song: Song, size: Dp, iconSize: Dp, tint: Color) {
    val saved = app.isStarred(song)
    OctoTooltip(if (saved) "Saved. Press to take it off Saved" else "Not in your library. Press to save it") {
        Box(
            Modifier
                .size(size)
                .hoverLift(CircleShape)
                .clickable { app.setStarred(listOf(song), !saved) }
                .semantics {
                    contentDescription = SAVE
                    stateDescription = if (saved) "Saved" else "Not saved"
                },
            contentAlignment = Alignment.Center,
        ) {
            Glyph(if (saved) OctoIcons.Liked else OctoIcons.Like, size = iconSize, tint = if (saved) OctoColors.Accent else tint)
        }
    }
}

// A song row's word on where the song is, in a list that mixes library
// songs with songs found online: a check lit in the key colour for one in
// the library, and for one that is not, a quiet "+" that adds it. Once
// the "+" has brought the song in, the row has the lit check too.
@Composable
fun LibraryMark(app: AppState, song: Song, outside: Boolean) {
    val fetches = app.fetches
    val phases by remember(fetches) { fetches?.phases ?: MutableStateFlow(emptyMap()) }.collectAsState()
    val face = rememberSlotFace(song.id, phases[song.id] ?: FetchPhase.None, landed = true)
    if (outside && face != SlotFace.Settled) {
        FetchButton(app, song, ControlHeight.S, IconSize.Table, tint = OctoColors.TextMuted)
    } else {
        OctoTooltip("In your library") {
            Box(
                Modifier.size(ControlHeight.S).semantics { contentDescription = "In your library" },
                contentAlignment = Alignment.Center,
            ) {
                Glyph(OctoIcons.Check, size = IconSize.Toolbar, tint = LocalKeyColour.current)
            }
        }
    }
}
