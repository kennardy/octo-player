package app.winters.octo.ui.menu

import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.winters.octo.design.OctoColors
import app.winters.octo.player.TrackTrimEditor

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TrimSheet(vm: SongMenuViewModel, id: String, title: String) {
    val session = vm.trims.session ?: return
    val context = LocalContext.current
    val close = { vm.trims.edit = null }
    ModalBottomSheet(onDismissRequest = close, containerColor = OctoColors.Background,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        val preview = remember(session, id) {
            lazy { ExoPlayer.Builder(context).setMediaSourceFactory(vm.previewStreams.previewFactory()).build() }
        }
        var resume by remember { mutableStateOf<String?>(null) }
        var start by remember { mutableLongStateOf(0) }
        DisposableEffect(preview) {
            onDispose {
                if (preview.isInitialized()) preview.value.release()
                val now = vm.playback.now.value
                if (session === vm.trims.session && resume != null && resume == now.entryId && !now.playWhenReady) {
                    vm.playback.togglePlayPause()
                }
            }
        }
        TrackTrimEditor(title, OctoColors.TextPrimary, OctoColors.Accent,
            load = { session.client.trackTrim(id) },
            save = { vm.trims.save(session, it) },
            preview = { a, b ->
                val current = vm.playback.now.value
                if (current.playWhenReady && resume == null) {
                    resume = current.entryId
                    vm.playback.togglePlayPause()
                }
                val url = session.client.url("stream", mapOf("id" to id, "format" to "raw", "octoTrimPreview" to "1"))
                val clip = MediaItem.ClippingConfiguration.Builder().setStartPositionMs(a).setEndPositionMs(b).build()
                start = a
                preview.value.run {
                    setMediaItem(MediaItem.Builder().setUri(url.toString()).setClippingConfiguration(clip).build())
                    prepare()
                    play()
                }
            },
            position = { preview.value.takeIf { it.playbackState != Player.STATE_ENDED && it.playerError == null }?.let { start + it.currentPosition } },
            stop = { if (preview.isInitialized()) preview.value.stop() },
            close = close)
    }
}
