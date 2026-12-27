package app.winters.octo.desktop.ui

import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import app.winters.octo.design.DesktopType
import app.winters.octo.design.OctoColors
import app.winters.octo.desktop.AppState
import app.winters.octo.desktop.nav.Page
import app.winters.octo.subsonic.ArtistRef
import app.winters.octo.subsonic.Song

@Composable
fun ArtistLinks(app: AppState, song: Song) {
    ArtistLinks(app, song.displayArtist ?: song.artist.orEmpty(), song.artistId, song.artist.orEmpty(), song.artists)
}

@Composable
fun ArtistLinks(app: AppState, label: String, id: String?, name: String, artists: List<ArtistRef> = emptyList()) {
    val enabled = app.connection?.artistProfiles == true
    val directory = if (enabled) app.library?.index?.profiles else null
    val people = remember(directory, enabled, artists, id, label) {
        if (!enabled) emptyList() else directory?.participants(id, label).orEmpty().ifEmpty {
            artists.filter { it.name.isNotBlank() }.distinctBy { it.id.ifBlank { it.name } }
        }
    }
    if (people.size < 2) {
        LinkText(label, id) { app.navigator.go(Page.Artist(it, name)) }
        return
    }
    LinkedArtistNames(people, DesktopType.table.copy(color = OctoColors.TextSecondary)) {
        app.navigator.go(Page.Artist(it.id, it.name))
    }
}

@Composable
internal fun LinkedArtistNames(
    people: List<ArtistRef>,
    style: TextStyle,
    modifier: Modifier = Modifier,
    open: (ArtistRef) -> Unit,
) {
    val text = remember(people, open) {
        buildAnnotatedString {
            val styles = TextLinkStyles(hoveredStyle = SpanStyle(textDecoration = TextDecoration.Underline))
            people.forEachIndexed { i, ref ->
                if (i > 0) append(", ")
                if (ref.id.isBlank()) append(ref.name)
                else withLink(LinkAnnotation.Clickable(ref.id, styles) { open(ref) }) { append(ref.name) }
            }
        }
    }
    BasicText(text, modifier, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
}
