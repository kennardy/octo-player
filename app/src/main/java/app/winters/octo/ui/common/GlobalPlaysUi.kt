package app.winters.octo.ui.common

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.winters.octo.catalog.TrackEntity
import app.winters.octo.design.OctoColors
import app.winters.octo.discovery.GlobalPlaysStore
import app.winters.octo.discovery.formatGlobalPlays
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.StateFlow
import javax.inject.Inject

data class GlobalPlaysView(
    val enabled: Boolean,
    val counts: Map<String, Long>,
    val onHydrate: (List<TrackEntity>, String, String?, String?, Int) -> Unit,
) {
    fun countOf(track: TrackEntity): Long? = counts[track.nativeId] ?: counts[track.id]

    companion object {
        val Off = GlobalPlaysView(false, emptyMap()) { _, _, _, _, _ -> }
    }
}

val LocalGlobalPlays = compositionLocalOf { GlobalPlaysView.Off }

@HiltViewModel
class GlobalPlaysViewModel @Inject constructor(private val store: GlobalPlaysStore) : ViewModel() {
    val enabled: StateFlow<Boolean> = store.enabled
    val counts: StateFlow<Map<String, Long>> = store.counts

    fun hydrate(tracks: List<TrackEntity>, scope: String, artist: String?, album: String?, maxItems: Int) {
        store.hydrate(tracks, scope, artist, album, maxItems)
    }
}

@Composable
fun ProvideGlobalPlays(vm: GlobalPlaysViewModel = hiltViewModel(), content: @Composable () -> Unit) {
    val enabled by vm.enabled.collectAsStateWithLifecycle()
    val counts by vm.counts.collectAsStateWithLifecycle()
    val view = GlobalPlaysView(enabled, counts, vm::hydrate)
    CompositionLocalProvider(LocalGlobalPlays provides view, content = content)
}

@Composable
internal fun GlobalPlaysSlot(plays: Long?) {
    val text = formatGlobalPlays(plays)
    Box(Modifier.widthIn(min = 46.dp), contentAlignment = Alignment.CenterEnd) {
        if (text.isNotEmpty()) {
            Text(
                text,
                style = LengthStyle,
                color = OctoColors.TextMuted,
                textAlign = TextAlign.End,
                maxLines = 1,
            )
        }
    }
}

@Composable
fun HydrateGlobalPlays(
    tracks: List<TrackEntity>,
    scope: String = "list",
    artist: String? = null,
    album: String? = null,
    maxItems: Int = 100,
) {
    val gp = LocalGlobalPlays.current
    if (!gp.enabled || tracks.isEmpty()) return
    val key = tracks.take(8).joinToString(",") { it.id } + ":${tracks.size}:$scope:${artist.orEmpty()}:${album.orEmpty()}"
    LaunchedEffect(key) {
        gp.onHydrate(tracks, scope, artist, album, maxItems)
    }
}
