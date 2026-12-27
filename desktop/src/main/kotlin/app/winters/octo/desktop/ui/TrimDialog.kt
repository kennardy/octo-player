package app.winters.octo.desktop.ui

import androidx.compose.runtime.*
import androidx.compose.ui.unit.dp
import app.winters.octo.design.MenuRow
import app.winters.octo.design.LocalPopupRequest
import app.winters.octo.design.OctoColors
import app.winters.octo.design.OctoIcons
import app.winters.octo.desktop.AppState
import app.winters.octo.desktop.audio.EnginePlayer
import app.winters.octo.desktop.audio.NativeAudioEngine
import app.winters.octo.desktop.audio.keepTrust
import app.winters.octo.desktop.audio.loudness
import app.winters.octo.desktop.audio.TrimPreview
import app.winters.octo.desktop.player.DEFAULT_OUTPUT
import app.winters.octo.desktop.settings.key
import app.winters.octo.desktop.songfix.effectiveLibrarySongId
import app.winters.octo.player.TrackTrimEditor
import app.winters.octo.player.TrimMark
import app.winters.octo.subsonic.Song

@Composable
fun TrimMenu(app: AppState, song: Song, close: () -> Unit) {
    if (!app.trims.offered(song)) return
    val trimmed = app.trims[song] != null
    MenuRow(if (trimmed) "Edit trim…" else "Trim song…", { close(); showTrim(app, song) },
        leading = { TrimMark(OctoColors.TextSecondary) })
    if (trimmed) MenuRow("Play original once", { close(); (app.player as? EnginePlayer)?.original(song) }, OctoIcons.Play)
}

fun showTrim(app: AppState, song: Song) {
    val account = app.connection ?: return
    val player = app.player as? EnginePlayer ?: return
    val id = app.effectiveLibrarySongId(song)
    app.popups.showCentred(width = 650.dp, scrim = true, scrollsItself = true) { close ->
        val scope = rememberCoroutineScope()
        val preview = remember {
            TrimPreview(open = {
                NativeAudioEngine.open().also { engine ->
                    keepTrust(engine, app.settings, scope)
                    engine.setVolume(loudness(player.state.value.volume))
                    engine.setOutputDevice(player.state.value.output?.id?.takeUnless { it == DEFAULT_OUTPUT })
                }
            }, source = { player.previewItem(song) })
        }
        var resume by remember { mutableStateOf<Long?>(null) }
        val request = LocalPopupRequest.current
        LaunchedEffect(app.connection?.server?.key) { if (account.server.key != app.connection?.server?.key) close() }
        DisposableEffect(preview) {
            val shortcut = {
                val active = app.popups.request === request
                if (active) preview.toggle?.invoke()
                active
            }
            app.trims.togglePreview = shortcut
            onDispose {
                if (app.trims.togglePreview === shortcut) app.trims.togglePreview = null
                preview.close()
                if (resume != null && resume == player.state.value.current?.key && app.connection?.server?.key == account.server.key) player.resume()
            }
        }
        TrackTrimEditor(song.title, OctoColors.TextPrimary, OctoColors.Accent,
            load = { account.client.trackTrim(id) }, save = { app.trims.save(account, it) },
            preview = { a, b ->
                if (player.state.value.playing) {
                    resume = player.state.value.current?.key
                    player.pause()
                }
                preview.play(a, b)
            },
            controls = preview,
            position = preview::position,
            stop = preview::stop,
            close = close)
    }
}
