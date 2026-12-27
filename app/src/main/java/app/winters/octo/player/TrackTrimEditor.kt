package app.winters.octo.player

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.winters.octo.design.LocalReduceMotion
import app.winters.octo.subsonic.TrackTrim
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.roundToInt
import kotlin.math.roundToLong

fun trimTime(ms: Long) = "${ms / 60000}:${(ms / 1000 % 60).toString().padStart(2, '0')}.${ms / 100 % 10}"

@Composable
fun TrimMark(ink: Color, modifier: Modifier = Modifier) {
    Canvas(modifier.size(14.dp).semantics { contentDescription = "Trimmed for you" }) {
        val u = size.minDimension / 20
        for (y in listOf(4f, 16f)) {
            drawCircle(ink, 2.7f*u, Offset(4*u, y*u), style = Stroke(1.8f*u))
            drawLine(ink, Offset(6*u, (if (y == 4f) 6 else 14)*u), Offset(18*u, (20-y)*u), 1.8f*u, StrokeCap.Round)
        }
    }
}

@Composable
private fun Words(text: String, ink: Color, modifier: Modifier = Modifier, bold: Boolean = false, size: Int = 14) {
    BasicText(text, modifier, style = TextStyle(color = ink, fontSize = size.sp,
        fontWeight = if (bold) FontWeight.SemiBold else FontWeight.Normal, fontFeatureSettings = "tnum"),
        maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
private fun Action(text: String, ink: Color, description: String = text, enabled: Boolean = true,
                   width: Int = 44, size: Int = 14, action: () -> Unit) {
    Box(Modifier.defaultMinSize(width.dp, 44.dp).semantics { contentDescription = description }
        .clickable(enabled = enabled, role = Role.Button, onClick = action).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center) {
        Words(text, if (enabled) ink else ink.copy(alpha = .45f), bold = true, size = size)
    }
}

@Composable
private fun CutButton(left: Boolean, color: Color, enabled: Boolean, source: MutableInteractionSource, cut: () -> Unit) {
    Box(Modifier.size(62.dp, 48.dp)
        .semantics { contentDescription = if (left) "Set start at playhead" else "Set end at playhead" }
        .clickable(source, indication = LocalIndication.current, enabled = enabled, role = Role.Button, onClick = cut),
        contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(30.dp,24.dp)) {
            val u = size.width/30
            fun p(x: Int, y: Int) = Offset((if (left) x else 30-x)*u, y*u)
            fun line(x: Int, y: Int, endX: Int, endY: Int) =
                drawLine(if (enabled) color else color.copy(alpha=.36f),p(x,y),p(endX,endY),2.2f*u,StrokeCap.Round)
            line(9,2,5,2); line(5,2,5,22); line(5,22,9,22)
            listOf(2,6,9,4,2).forEachIndexed { i, h -> line(11+4*i,12-h,11+4*i,12+h) }
        }
    }
}

@Composable
private fun EdgeTime(left: Boolean, time: Long, ink: Color, compact: Boolean, focus: () -> Unit, step: (Long) -> Unit) {
    val name = if (left) "Start" else "End"
    val width = if (compact) 34 else 44
    Row(verticalAlignment = Alignment.CenterVertically) {
        Action("−", ink, "$name 0.1 seconds earlier", width = width, size = 19) { step(time-100) }
        Column(Modifier.width(if (compact) 61.dp else 80.dp).clickable(role = Role.Button, onClick = focus)
            .padding(vertical = 5.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Words(name, ink.copy(alpha=.66f),size=12)
            Words(trimTime(time), ink, bold = true, size = if (compact) 14 else 17)
        }
        Action("+", ink, "$name 0.1 seconds later", width = width, size = 19) { step(time+100) }
    }
}

/** A host that supports pausing an open stream and routing its play shortcut. */
interface TrimControls {
    val loading: Boolean
    val error: String?
    var toggle: (() -> Unit)?
    fun pause()
}

/** Shared between the Android bottom sheet and the desktop dialog. Only Done persists the draft. */
@Composable
fun TrackTrimEditor(
    title: String, ink: Color, accent: Color, load: suspend () -> TrackTrim,
    save: suspend (TrackTrim) -> Unit, preview: (Long, Long) -> Unit,
    stop: () -> Unit, close: () -> Unit, position: () -> Long? = { null },
    controls: TrimControls? = null,
) {
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf<TrackTrim?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    var retry by remember { mutableIntStateOf(0) }
    var playing by remember { mutableStateOf(false) }
    var resumeDrag by remember { mutableStateOf(false) }
    var at by remember { mutableStateOf<Long?>(null) }
    var limit by remember { mutableLongStateOf(0L) }
    val quiet = ink.copy(alpha = .66f)
    LaunchedEffect(retry) {
        error = null
        try { draft = load() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { error = "Couldn’t load this file. Check your connection." }
    }
    fun cursor(): Long? = if (!playing) at else try {
        position()?.coerceIn(0L, limit)
    } catch (_: Exception) {
        stop()
        error = "Couldn’t play this preview."
        null
    }
    LaunchedEffect(playing) {
        while (playing) {
            delay(40)
            val ms = cursor()
            if (ms == null) playing = false
            if (controls?.error == null) at = ms
        }
    }
    fun halt() { stop(); playing = false; at = null }
    fun pause() {
        val ms = cursor()
        if (controls == null) halt() else {
            controls.pause()
            playing = false
        }
        at = ms
    }
    fun listen(from: Long, to: Long) {
        if (to <= from) return
        error = null
        try { preview(from, to); limit = to; at = from; playing = true }
        catch (_: Exception) { halt(); error = "Couldn’t play this preview." }
    }
    fun change(left: Boolean, ms: Long, hear: Boolean) {
        val t = draft ?: return
        val gap = minOf(100L, t.durationMs)
        val next = if (left) t.copy(startMs = ms.coerceIn(0, t.endMs-gap))
            else t.copy(endMs = ms.coerceIn(t.startMs+gap, t.durationMs))
        draft = next
        if (hear && controls != null) {
            val resume = playing || resumeDrag
            resumeDrag = false
            val current = cursor() ?: next.startMs
            val inside = if (current in next.startMs until next.endMs) current else next.startMs
            if (resume) {
                if (!playing || inside != current || limit != next.endMs) listen(inside, next.endMs)
            } else {
                at = inside
                limit = next.endMs
            }
        } else if (hear) {
            if (left) listen(next.startMs, minOf(next.startMs + 3000, next.endMs))
            else listen(maxOf(next.startMs, next.endMs - 3000), next.endMs)
        }
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        val t = draft
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween) {
            Action("Cancel", quiet, enabled = !busy) { halt(); close() }
            Words("Trim song", ink, bold = true)
            Action(if (busy) "Saving…" else "Done", accent, enabled = t != null && !busy) {
                val value = draft ?: return@Action
                halt()
                busy = true
                scope.launch {
                    try { save(value); close() }
                    catch (e: CancellationException) { throw e }
                    catch (_: Exception) { error = "Couldn’t save. Reopen if the audio changed." }
                    finally { busy = false }
                }
            }
        }
        controls?.error?.let {
            BasicText(it, style = TextStyle(color = ink, fontSize = 14.sp))
        }
        error?.let {
            BasicText(it, style = TextStyle(color = ink, fontSize = 14.sp))
            Action("Reload", accent) { halt(); draft = null; retry++ }
        }
        if (t == null) {
            if (error == null) Words("Preparing waveform…", quiet, Modifier.padding(28.dp))
            return@Column
        }
        val zoom = remember(t.fileRevision) { TrimZoom(t.durationMs.toDouble(),scope) }
        val reducedMotion = LocalReduceMotion.current
        SideEffect { zoom.reducedMotion = reducedMotion }
        DisposableEffect(zoom) { onDispose { zoom.freeze() } }
        val leftSource = remember { MutableInteractionSource() }
        val rightSource = remember { MutableInteractionSource() }
        val hoverLeft by leftSource.collectIsHoveredAsState()
        val hoverRight by rightSource.collectIsHoveredAsState()
        val focusLeft by leftSource.collectIsFocusedAsState()
        val focusRight by rightSource.collectIsFocusedAsState()
        fun allowed(left: Boolean, ms: Long?) = !busy && ms != null && ms > t.startMs && ms < t.endMs &&
            (if (left) ms <= t.endMs-100 else ms >= t.startMs+100)
        fun reveal(left: Boolean, ms: Long) {
            if (zoom.window.fraction(ms) !in 0.0..1.0) zoom.focus(ms,left,false)
        }
        fun cut(left: Boolean) {
            val ms = cursor() ?: return
            if (!allowed(left,ms)) return
            change(left,ms,false)
            reveal(left,ms)
            if (left && playing && limit != t.endMs) listen(ms,t.endMs)
            else if (!left || !playing) {
                halt()
                at = ms
                limit = if (controls != null && !left) ms else t.endMs
            }
        }
        fun toggle() {
            if (busy || resumeDrag) return
            if (playing) {
                pause()
            } else {
                val paused = at
                if (paused != null && paused < limit) listen(paused,limit)
                else listen(t.startMs,t.endMs)
            }
        }
        if (controls != null) {
            SideEffect { controls.toggle = ::toggle }
            DisposableEffect(controls) { onDispose { controls.toggle = null } }
        }
        val highlight = when {
            (hoverLeft || focusLeft) && allowed(true,at) -> true
            (hoverRight || focusRight) && allowed(false,at) -> false
            else -> null
        }
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val wide = maxWidth >= 566.dp
            val compact = maxWidth < 352.dp
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().padding(vertical=6.dp),verticalAlignment=Alignment.CenterVertically) {
                    Words(title,ink,Modifier.weight(1f).padding(end=10.dp),bold=true,size=17)
                    Column(horizontalAlignment=Alignment.End) {
                        Words(trimTime(t.length),ink,bold=true,size=17)
                        Words("of ${trimTime(t.durationMs)}",quiet,size=12)
                    }
                }
                val window = zoom.window
                Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically) {
                    Words("${trimTime(window.from.roundToLong())} – ${trimTime(window.end.roundToLong())}",
                        quiet,Modifier.weight(1f),size=12)
                    Action("−",ink,"Zoom out",window.span<zoom.total,size=18) { zoom.scale(2.0) }
                    val factor = (10*zoom.total/window.span).roundToInt()
                    Action((if (factor%10==0) "${factor/10}" else "${factor/10}.${factor%10}")+"×",
                        accent,"Show entire song",width=52) { zoom.full() }
                    Action("+",ink,"Zoom in",window.span>zoom.minSpan,size=18) { zoom.scale(.5) }
                }
                TrimWaveform(t,zoom,ink,accent,at,highlight,wide,
                    halt = {
                        if (controls == null) halt() else {
                            resumeDrag = playing
                            if (playing) pause()
                        }
                    },
                    change = ::change,
                    finishOnCancel = controls != null,
                ) { ms ->
                    if (controls == null || playing) listen(ms,t.endMs)
                    else { at = ms; limit = t.endMs }
                }
                Row(Modifier.fillMaxWidth().padding(top=5.dp,bottom=12.dp),horizontalArrangement=Arrangement.SpaceBetween) {
                    for (i in 0..4) Words(trimTime((window.from+window.span*i/4).roundToLong()),quiet,size=11)
                }
                val edge: @Composable (Boolean) -> Unit = { left ->
                    val time = if (left) t.startMs else t.endMs
                    EdgeTime(left,time,ink,compact,{ zoom.focus(time,left) }) {
                        change(left,it,true)
                        draft?.let { row -> reveal(left,if (left) row.startMs else row.endMs) }
                    }
                }
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceEvenly,verticalAlignment=Alignment.CenterVertically) {
                    if (wide) edge(true)
                    Column(horizontalAlignment=Alignment.CenterHorizontally) {
                        Row(verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                            CutButton(true,accent,allowed(true,at),leftSource) { cut(true) }
                            Canvas(Modifier.size(48.dp).background(accent,CircleShape)
                                .semantics { contentDescription = if (playing) "Pause" else "Play selection" }
                                .clickable(role=Role.Button) { toggle() }) {
                                val u = size.width/48
                                val fill = if (accent.luminance() > .38f) Color.Black else Color.White
                                if (playing) {
                                    for (x in listOf(16f,27f)) drawRect(fill,Offset(x*u,15*u),Size(5*u,18*u))
                                } else drawPath(Path().apply {
                                    moveTo(18*u,13*u)
                                    lineTo(35*u,24*u)
                                    lineTo(18*u,35*u)
                                    this.close()
                                },fill)
                            }
                            CutButton(false,accent,allowed(false,at),rightSource) { cut(false) }
                        }
                        val status = if (playing && controls?.loading == true) "Loading…" else at?.let(::trimTime) ?: "–:––.–"
                        Words(status,quiet,Modifier.padding(top=4.dp),size=13)
                    }
                    if (wide) edge(false)
                }
                if (!wide) Row(Modifier.fillMaxWidth().padding(top=8.dp),horizontalArrangement=Arrangement.SpaceBetween) {
                    edge(true); edge(false)
                }
                Box(Modifier.fillMaxWidth().padding(top=10.dp).height(1.dp).background(ink.copy(alpha=.1f)))
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween) {
                    Action("Restore original", quiet, enabled=t.active && !busy) {
                        halt(); draft=t.copy(startMs=0,endMs=t.durationMs); zoom.full()
                    }
                    Action("Hear original",accent,enabled=!busy) { listen(0,t.durationMs) }
                }
            }
        }
    }
}
