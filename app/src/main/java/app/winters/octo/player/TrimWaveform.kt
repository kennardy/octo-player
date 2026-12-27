package app.winters.octo.player

import androidx.compose.animation.core.animate
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.winters.octo.subsonic.TrackTrim
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.*

internal data class TrimWindow(val from: Double, val span: Double) {
    val end get() = from + span
    fun fraction(time: Long) = (time - from) / span
}

internal class TrimZoom(val total: Double, private val scope: CoroutineScope) {
    val minSpan = min(2000.0, total)
    val detail = min(12000.0, total)
    var reducedMotion = false
    var window by mutableStateOf(TrimWindow(0.0, total))
        private set
    private var animation: Job? = null
    private fun bounded(x: Double, duration: Double): TrimWindow {
        val span = duration.coerceIn(minSpan, total)
        return TrimWindow(x.coerceIn(0.0, total - span), span)
    }
    fun freeze() { animation?.cancel() }
    fun set(x: Double, span: Double) { window = bounded(x, span) }
    fun zoom(x: Double, span: Double, anchor: ((Double) -> Double)? = null) {
        freeze()
        val before = window
        val target = bounded(x, span)
        if (before == target) return
        if (reducedMotion) { window = target; return }
        animation = scope.launch {
            animate(0f, 1f, animationSpec = tween(if (target.span > before.span) 255 else 310)) { progress, _ ->
                val width = before.span * (target.span / before.span).pow(progress.toDouble())
                val p = if (abs(before.span-target.span) < .001) progress.toDouble()
                    else (width-before.span)/(target.span-before.span)
                set(anchor?.invoke(width) ?: (before.from + (target.from-before.from)*p), width)
            }
            if (anchor == null) window = target
        }
    }
    fun full() = zoom(0.0, total)
    fun scale(by: Double) {
        val width = (window.span * by).coerceIn(minSpan, total)
        zoom(window.from + (window.span-width)/2, width)
    }
    fun focus(time: Long, left: Boolean, toggle: Boolean = true) {
        if (toggle && window.span <= detail && window.fraction(time) in 0.0..1.0) full()
        else {
            val width = if (toggle) detail else window.span
            zoom(time - width * (if (left) .3 else .7), width)
        }
    }
}

private class WaveLevels(track: TrackTrim) {
    private val peaks = track.peaks
    private val rms = track.rms.takeIf { it.isNotEmpty() && it.size == peaks.size }
    private val ref = rms?.let { max(1, it.sorted()[(it.size*.985).toInt()]) } ?: 1
    private val rate = peaks.size.toDouble() / track.durationMs
    fun level(start: Double, end: Double): Float {
        if (peaks.isEmpty()) return 0f
        val a = (start * rate).toInt().coerceIn(peaks.indices)
        val b = ceil(end * rate).toInt().coerceIn(a + 1, peaks.size)
        var peak = 0
        var energy = 0.0
        for (index in a until b) {
            peak = max(peak, peaks[index])
            val v = rms?.get(index)?.toDouble() ?: 0.0
            energy += v*v
        }
        if (rms == null) return sqrt(peak / 255f)
        return min(1.0, .83 * (sqrt(energy/(b-a))/ref).pow(.86) + .17 * peak/255).toFloat()
    }
}

private fun DrawScope.bars(levels: WaveLevels, window: TrimWindow, a: Float, b: Float, ink: Color, mini: Boolean) {
    val count = max(1, (size.width / (if (mini) 2.5.dp else 3.6.dp).toPx()).toInt())
    val step = window.span / count
    for (i in 0 until count) {
        val t = window.from + step*i
        val y = max(.6.dp.toPx(), levels.level(t, t+step)*size.height*(if (mini) .36f else .41f))
        val x = (i+.5f)*size.width/count
        drawLine(if (x in a..b) ink else ink.copy(alpha=.22f), Offset(x, center.y-y), Offset(x, center.y+y),
            (if (mini) 1.4.dp else 2.dp).toPx(), StrokeCap.Round)
    }
}

private fun grips(window: TrimWindow, total: Double, width: Float, pad: Float, gap: Float): Pair<Float, Float> {
    val a = (window.from/total*width).toFloat()
    val b = (window.end/total*width).toFloat()
    val offset = max(0f, (gap-b+a)/2)
    val l = (a-offset).coerceIn(pad, max(pad, width-pad-gap))
    return l to (b+offset).coerceIn(l+gap, max(l+gap, width-pad))
}

@Composable
internal fun TrimWaveform(track: TrackTrim, zoom: TrimZoom, ink: Color, accent: Color, cursor: Long?,
                         previewLeft: Boolean?, wide: Boolean, halt: () -> Unit,
                         change: (Boolean, Long, Boolean) -> Unit, finishOnCancel: Boolean, listen: (Long) -> Unit) {
    val latest by rememberUpdatedState(track)
    val update by rememberUpdatedState(change)
    val play by rememberUpdatedState(listen)
    val stop by rememberUpdatedState(halt)
    val levels = remember(track.fileRevision) { WaveLevels(track) }
    val total = zoom.total
    val start = if (previewLeft == true && cursor != null) cursor else track.startMs
    val end = if (previewLeft == false && cursor != null) cursor else track.endMs
    val pad = if (wide) 4.5.dp else 7.dp
    val gap = if (wide) 18.dp else 36.dp
    val scope = rememberCoroutineScope()
    var held by remember { mutableStateOf<Boolean?>(null) }
    Canvas(Modifier.fillMaxWidth().height(if (wide) 40.dp else 54.dp).clipToBounds()
        .semantics { contentDescription = "Waveform overview" }.pointerInput(zoom, wide) {
            awaitEachGesture {
                val first = awaitFirstDown()
                first.consume()
                zoom.freeze()
                val origin = zoom.window
                val width = size.width.toFloat()
                val (l, r) = grips(origin, total, width, pad.toPx(), gap.toPx())
                val x = first.position.x
                val touch = first.type == PointerType.Touch
                val reach = (if (touch) 29.dp else 13.dp).toPx()
                val inner = min((if (touch) 21.dp else 9.dp).toPx(), (r-l)/4)
                val left = x in l-reach..l+inner
                val right = x in r-inner..r+reach
                val pan = origin.span < total && (touch || x in l..r)
                val span = if (origin.span == total) zoom.detail else origin.span
                var moved = false
                var pinch: TrimWindow? = null
                var distance = 1f
                var mid = 0.0
                var finished = false
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val down = event.changes.filter { it.pressed }
                        event.changes.forEach { it.consume() }
                        if (down.isEmpty()) {
                            if (!moved && pinch == null && !left && !right && !(origin.span < total && x in l..r))
                                zoom.zoom(x/width*total-span/2, span)
                            finished = true
                            break
                        }
                        if (down.size >= 2) {
                            val a = down[0].position.x
                            val b = down[1].position.x
                            val center = (a+b)/2/width*total
                            val dist = max(1f, abs(a-b))
                            val initial = pinch
                            if (initial == null) {
                                pinch = zoom.window; distance = dist; mid = center
                            } else {
                                val next = (initial.span*distance/dist).coerceIn(zoom.minSpan, total)
                                val anchor = ((mid-initial.from)/initial.span).coerceIn(0.0,1.0)
                                zoom.set(initial.from+(initial.span-next)*anchor+center-mid, next)
                            }
                            continue
                        }
                        if (pinch != null) continue
                        val dx = down[0].position.x-x
                        if (!moved && abs(dx) < (if (touch) 3.dp else .5.dp).toPx()) continue
                        moved = true
                        val delta = dx/width*total
                        when {
                            left -> {
                                val next = (origin.from+delta).coerceIn(0.0, max(0.0, origin.end-zoom.minSpan))
                                zoom.set(next, origin.end-next)
                            }
                            right -> zoom.set(origin.from, min(total-origin.from, origin.span+delta))
                            pan -> zoom.set(origin.from+delta, span)
                            else -> zoom.set(x/width*total+delta-span/2, span)
                        }
                    }
                } finally {
                    if (!finished) zoom.set(origin.from, origin.span)
                }
            }
        }) {
        val w = size.width
        val h = size.height
        val range = zoom.window
        val a = (range.from/total*w).toFloat()
        val b = (range.end/total*w).toFloat()
        drawRoundRect(ink.copy(alpha=.04f), cornerRadius=CornerRadius(6.dp.toPx()))
        bars(levels, TrimWindow(0.0,total), (start/total*w).toFloat(), (end/total*w).toFloat(), accent, true)
        if (range.span < total) {
            drawRect(Color.Black.copy(alpha=.32f), size=Size(a,h))
            drawRect(Color.Black.copy(alpha=.32f), Offset(b,0f), Size(max(0f,w-b),h))
        }
        for (ms in listOfNotNull(start,end,cursor)) {
            val x = (ms/total*w).toFloat()
            drawLine(if (ms==cursor) ink else accent, Offset(x,0f),Offset(x,h),1.dp.toPx())
        }
        val radius = CornerRadius(5.dp.toPx())
        drawRoundRect(accent.copy(alpha=.1f),Offset(a,0f),Size(max(1f,b-a),h),radius)
        drawRoundRect(accent,Offset(a,1f),Size(max(1f,b-a),h-2),radius,style=Stroke(1.5.dp.toPx()))
        if (total > zoom.minSpan) {
            val (l,r) = grips(range,total,w,pad.toPx(),gap.toPx())
            drawLine(accent, Offset(l,h/2),Offset(a,h/2),1.dp.toPx())
            drawLine(accent, Offset(r,h/2),Offset(b,h/2),1.dp.toPx())
            for (x in listOf(l,r)) {
                drawRoundRect(accent,Offset(x-pad.toPx(),h*.18f),Size(pad.toPx()*2,h*.64f),radius)
                drawLine(Color.Black.copy(alpha=.6f),Offset(x,h*.36f),Offset(x,h*.64f),1.5.dp.toPx())
            }
        }
    }
    Spacer(Modifier.height(14.dp))
    Canvas(Modifier.fillMaxWidth().height(110.dp).clipToBounds()
        .semantics { contentDescription = "Song waveform" }.pointerInput(zoom) {
            awaitEachGesture {
                val first = awaitFirstDown()
                first.consume()
                zoom.freeze()
                val before = zoom.window
                val width = size.width.toFloat()
                var last = first.position.x
                fun distance(time: Long): Float {
                    val f = before.fraction(time)
                    return if (f in 0.0..1.0) abs(last-f.toFloat()*width) else Float.MAX_VALUE
                }
                val dl = distance(latest.startMs)
                val dr = distance(latest.endMs)
                if (min(dl,dr) > 24.dp.toPx()) {
                    val time = (before.from+last/width*before.span).roundToLong()
                    if (time in latest.startMs until latest.endMs) play(time)
                    return@awaitEachGesture
                }
                stop()
                val left = dl <= dr
                held = left
                val original = if (left) latest.startMs else latest.endMs
                var time = original.toDouble()
                var fraction = 0.0
                var magnified = false
                var released = false
                val hold = scope.launch {
                    delay(450)
                    if (before.span > zoom.detail) {
                        magnified = true
                        fraction = (time-before.from)/before.span
                        zoom.zoom(time-fraction*zoom.detail, zoom.detail) { time-fraction*it }
                    }
                }
                try {
                    while (true) {
                        val p = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                        val dx = (p.position.x-last)/width
                        last = p.position.x
                        p.consume()
                        val span = zoom.window.span
                        val old = time
                        val gapMs = min(100.0,total)
                        time = (time+dx*span).coerceIn(if (left) 0.0 else latest.startMs+gapMs,
                            if (left) latest.endMs-gapMs else total)
                        if (magnified) {
                            fraction = (fraction+(time-old)/span).coerceIn(0.0,1.0)
                            zoom.set(time-fraction*span,span)
                        }
                        released = !p.pressed
                        update(left,time.roundToLong(),released)
                        if (released) break
                    }
                } finally {
                    hold.cancel()
                    held = null
                    if (!released) update(left,original,finishOnCancel)
                    if (magnified) zoom.zoom(before.from,before.span)
                }
            }
        }) {
        val range = zoom.window
        fun x(time: Long) = (range.fraction(time)*size.width).toFloat()
        val a = x(start)
        val b = x(end)
        val h = size.height
        val r = CornerRadius(7.dp.toPx())
        drawRoundRect(accent.copy(alpha=.10f),Offset(a,1f),Size(b-a,h-2),r)
        bars(levels,range,a,b,ink,false)
        drawRoundRect(accent,Offset(a,1f),Size(b-a,h-2),r,style=Stroke(2.dp.toPx()))
        for (left in listOf(true,false)) {
            val pos = x(if (left) track.startMs else track.endMs)
            if (pos !in 0f..size.width) continue
            val w = (if (held == left) 18 else 15).dp.toPx()
            val cx = pos.coerceIn(w/2,max(w/2,size.width-w/2))
            drawRoundRect(if (previewLeft==left) accent.copy(alpha=.3f) else accent,Offset(cx-w/2,0f),Size(w,h),r)
            drawLine(Color.Black.copy(alpha=.65f), Offset(cx,h*.4f),Offset(cx,h*.6f),2.dp.toPx(),StrokeCap.Round)
        }
        cursor?.let { drawLine(accent,Offset(x(it),0f),Offset(x(it),h),2.dp.toPx()) }
    }
}
