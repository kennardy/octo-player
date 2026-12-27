import OctoKit
import SwiftUI

// The viewport and drag anchors are in original file milliseconds, never in player time.
@MainActor @Observable
final class TrimViewport {
    var total: CGFloat = 1
    var from: CGFloat = 0
    var span: CGFloat = 1
    var end: CGFloat { from + span }
    var minimum: CGFloat { min(total, 2000) }
    var detail: CGFloat { min(total, 12000) }
    var reference: CGFloat = 1
    var reduced = false
    private var animation: Task<Void, Never>?

    func prepare(_ t: TrackTrim) {
        total = CGFloat(t.durationMs)
        set(0, total)
        if let levels = t.rms?.sorted(), !levels.isEmpty {
            reference = max(1, CGFloat(levels[Int(Double(levels.count)*0.985)]))
        }
    }

    func cancel() { animation?.cancel(); animation = nil }

    func set(_ x: CGFloat, _ duration: CGFloat) {
        span = min(total, max(minimum, duration))
        from = max(0, min(total-span, x))
    }

    func move(_ x: CGFloat, _ duration: CGFloat, anchor: ((CGFloat) -> CGFloat)? = nil) {
        cancel()
        let start = from, width = span
        let target = min(total, max(minimum, duration))
        let to = max(0, min(total-target, x))
        if reduced { set(to, target); return }
        let time = CACurrentMediaTime(), seconds = target > width ? 0.255 : 0.310
        animation = Task {
            while !Task.isCancelled {
                let u = CGFloat(min(1, (CACurrentMediaTime()-time)/seconds))
                let k = u*u*(3-2*u)
                let next = u == 1 ? target : width * pow(target/width, k)
                let p = abs(width-target) < 0.001 ? k : (next-width)/(target-width)
                set(anchor?(next) ?? (start+(to-start)*p), next)
                if u == 1 { return }
                do { try await Task.sleep(for: .milliseconds(16)) } catch { return }
            }
        }
    }

    func full() { move(0, total) }
    func scale(_ factor: CGFloat) {
        let width = min(total, max(minimum, span*factor))
        move(from+(span-width)/2, width)
    }
    func focus(_ ms: Int, start: Bool) {
        if span <= detail, (from...end).contains(CGFloat(ms)) { full() }
        else { move(CGFloat(ms)-detail*(start ? 0.3 : 0.7), detail) }
    }
    func reveal(_ ms: Int, start: Bool) {
        if !(from...end).contains(CGFloat(ms)) { move(CGFloat(ms)-span*(start ? 0.3 : 0.7), span) }
    }
}

struct TrimWaveView: View {
    let track: TrackTrim
    let zoom: TrimViewport
    let cursor: Int?
    let stop: () -> Void
    let adjust: (Bool, Int, Bool) -> Void
    let listen: (Int) -> Void
    @Environment(\.accessibilityReduceMotion) private var reduced
    @State private var hold: Task<Void, Never>?
    @State private var drag: Handle?
    @State private var mapStart: MapDrag?
    @State private var pinch: (from: CGFloat, span: CGFloat)?
    @State private var pinching = false
    private struct Handle {
        let left: Bool
        let from, span: CGFloat
        var x, ms: CGFloat
        var anchor: CGFloat?
    }
    private struct MapDrag {
        let from, span: CGFloat
        let left, right, inside: Bool
    }

    private func time(_ ms: CGFloat) -> String {
        let n = Int(ms.rounded()) / 100
        return String(format: "%d:%02d.%d", n / 600, n / 10 % 60, n % 10)
    }

    private func level(_ start: CGFloat, _ end: CGFloat) -> CGFloat {
        guard let peaks = track.peaks, !peaks.isEmpty else { return 0 }
        let rate = CGFloat(peaks.count)/zoom.total
        let lo = min(peaks.count-1, max(0, Int(start*rate)))
        let hi = min(peaks.count, max(lo+1, Int(ceil(end*rate))))
        let peak = CGFloat(peaks[lo..<hi].max() ?? 0)/255
        guard let rms = track.rms, rms.count == peaks.count else { return sqrt(peak) }
        var energy: CGFloat = 0
        for sample in rms[lo..<hi] { energy += CGFloat(sample)*CGFloat(sample) }
        let mean = sqrt(energy/CGFloat(hi-lo))/zoom.reference
        return min(1, 0.83*pow(mean,0.86) + 0.17*peak)
    }

    private func grips(_ width: CGFloat) -> (CGFloat, CGFloat) {
        let a = zoom.from/zoom.total*width, b = zoom.end/zoom.total*width
        let pad = max(0, (36-b+a)/2)
        let left = max(7, min(width-43, a-pad))
        return (left, max(left+36, min(width-7, b+pad)))
    }

    private func paint(_ ctx: inout GraphicsContext, _ size: CGSize, mini: Bool) {
        let w = size.width, h = size.height
        let from = mini ? 0 : zoom.from, span = mini ? zoom.total : zoom.span
        func x(_ ms: CGFloat) -> CGFloat { (ms-from)/span*w }
        let a = x(CGFloat(track.startMs)), b = x(CGFloat(track.endMs))
        let l = mini ? x(zoom.from) : a, r = mini ? x(zoom.end) : b
        let region = Path(roundedRect: CGRect(x: l, y: 1, width: max(1,r-l), height: h-2), cornerRadius: 6)
        ctx.fill(region, with: .color(.accentColor.opacity(0.1)))
        let count = max(1, Int(w/(mini ? 2.5 : 3.6))), step = span/CGFloat(count)
        for i in 0..<count {
            let t = from+step*CGFloat(i), mid = x(t+step/2)
            let height = max(2, level(t,t+step)*h*(mini ? 0.72 : 0.82))
            let bar = CGRect(x: mid-1, y: (h-height)/2, width: mini ? 1.4 : 2, height: height)
            let color: Color = mini ? .accentColor : .primary
            ctx.fill(Path(roundedRect: bar, cornerRadius: 1), with: .color(color.opacity(mid >= a && mid <= b ? 0.94 : 0.22)))
        }
        if mini {
            for x in [a,b] { ctx.fill(Path(CGRect(x:x,y:0,width:1,height:h)),with:.color(.accentColor)) }
            for rect in [CGRect(x:0,y:0,width:l,height:h), CGRect(x:r,y:0,width:max(0,w-r),height:h)] {
                ctx.fill(Path(rect), with: .color(.black.opacity(0.28)))
            }
        }
        ctx.stroke(region, with: .color(.accentColor), lineWidth: mini ? 1.5 : 2)
        let (first, last) = mini ? grips(w) : (l,r)
        let top = mini ? h*0.18 : 0
        for pos in [first,last] where pos >= 0 && pos <= w && (!mini || zoom.total > zoom.minimum) {
            let center = max(7, min(pos, w-7))
            let handle = CGRect(x:center-7,y:top,width:14,height:h-2*top)
            ctx.fill(Path(roundedRect: handle, cornerRadius: 6), with: .color(.accentColor))
            ctx.fill(Path(CGRect(x:center-1,y:h*0.39,width:2,height:h*0.22)), with: .color(.black.opacity(0.6)))
        }
        if let cursor {
            ctx.fill(Path(CGRect(x:x(CGFloat(cursor))-1,y:0,width:2,height:h)), with:.color(mini ? .primary : .accentColor))
        }
    }

    private func pan(_ width: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 0).onChanged { value in
            guard !pinching else { return }
            if mapStart == nil {
                zoom.cancel()
                let (l,r) = grips(width), x = value.startLocation.x
                let inner = min(21, (r-l)/4)
                mapStart = MapDrag(from:zoom.from, span:zoom.span,
                    left:x >= l-29 && x <= l+inner, right:x >= r-inner && x <= r+29,
                    inside:zoom.span < zoom.total && x >= l && x <= r)
            }
            guard let g = mapStart, abs(value.translation.width) >= 3 else { return }
            let delta = value.translation.width/width*zoom.total
            let end = g.from+g.span
            if g.left {
                let x = max(0, min(end-zoom.minimum, g.from+delta))
                zoom.set(x, end-x)
            } else if g.right { zoom.set(g.from, min(zoom.total-g.from, g.span+delta)) }
            else if g.span < zoom.total { zoom.set(g.from+delta, g.span) }
            else { zoom.set(value.location.x/width*zoom.total-zoom.detail/2, zoom.detail) }
        }.onEnded { value in
            defer { mapStart = nil; if pinch == nil { pinching = false } }
            guard let g = mapStart, !pinching, !g.left, !g.right, !g.inside, abs(value.translation.width) < 3 else { return }
            let span = g.span == zoom.total ? zoom.detail : g.span
            zoom.move(value.location.x/width*zoom.total-span/2, span)
        }
    }

    private var magnify: some Gesture {
        MagnifyGesture().onChanged { value in
            if pinch == nil {
                zoom.cancel()
                pinch = (mapStart?.from ?? zoom.from, mapStart?.span ?? zoom.span)
                pinching = true
            }
            guard let p = pinch else { return }
            let anchor = min(1, max(0, (value.startAnchor.x*zoom.total-p.from)/p.span))
            let next = min(zoom.total, max(zoom.minimum, p.span/value.magnification))
            zoom.set(p.from+(p.span-next)*anchor, next)
        }.onEnded { _ in
            pinch = nil
            if mapStart == nil { pinching = false }
        }
    }

    private func handle(_ width: CGFloat) -> some Gesture {
        DragGesture(minimumDistance: 0).onChanged { value in
            if drag == nil {
                zoom.cancel()
                let x = value.startLocation.x
                @MainActor func distance(_ ms: Int) -> CGFloat {
                    let pos = (CGFloat(ms)-zoom.from)/zoom.span*width
                    return pos < 0 || pos > width ? .infinity : abs(pos-x)
                }
                let dl = distance(track.startMs), dr = distance(track.endMs)
                guard min(dl,dr) <= 24 else { return }
                stop()
                let ms = CGFloat(dl <= dr ? track.startMs : track.endMs)
                drag = Handle(left:dl <= dr, from:zoom.from, span:zoom.span, x:x, ms:ms)
                hold = Task {
                    do { try await Task.sleep(for: .milliseconds(450)) } catch { return }
                    guard let g = drag, g.span > zoom.detail else { return }
                    let f = (g.ms-g.from)/g.span
                    drag?.anchor = f
                    zoom.move(g.ms-f*zoom.detail, zoom.detail) { width in
                        (drag?.ms ?? g.ms) - (drag?.anchor ?? f)*width
                    }
                }
            }
            guard var g = drag else { return }
            let delta = (value.location.x-g.x)/width*zoom.span
            g.x = value.location.x
            let old = g.ms, gap = min(100, track.durationMs)
            g.ms = g.left ? min(CGFloat(track.endMs-gap),max(0,g.ms+delta))
                          : max(CGFloat(track.startMs+gap),min(zoom.total,g.ms+delta))
            if let anchor = g.anchor {
                let f = min(1,max(0,anchor+(g.ms-old)/zoom.span))
                g.anchor = f
                zoom.set(g.ms-f*zoom.span,zoom.span)
            }
            drag = g
            adjust(g.left, Int(g.ms.rounded()), false)
        }.onEnded { value in
            hold?.cancel()
            if let g = drag {
                adjust(g.left, Int(g.ms.rounded()), true)
                if g.anchor != nil { zoom.move(g.from,g.span) }
            } else {
                let ms = Int(zoom.from+value.location.x/width*zoom.span)
                if ms >= track.startMs && ms < track.endMs { listen(ms) }
            }
            drag = nil
        }
    }

    var body: some View {
        VStack(spacing: 8) {
            HStack(spacing: 0) {
                Text("\(time(zoom.from)) – \(time(zoom.end))").font(.caption).foregroundStyle(.secondary)
                Spacer()
                Button { zoom.scale(2) } label: { Text("−").frame(width: 44,height: 44) }.accessibilityLabel("Zoom out")
                Button { zoom.full() } label: {
                    Text(String(format: "%.1f×", zoom.total/zoom.span)).font(.caption.bold()).frame(minWidth: 48,minHeight: 44)
                }.accessibilityLabel("Show entire song")
                Button { zoom.scale(0.5) } label: { Text("+").frame(width: 44,height: 44) }.accessibilityLabel("Zoom in")
            }
            GeometryReader { geo in
                Canvas { ctx, size in paint(&ctx,size,mini:true) }
                    .contentShape(Rectangle()).clipped()
                    .gesture(pan(max(1,geo.size.width))).simultaneousGesture(magnify)
            }.frame(height: 54)
            GeometryReader { geo in
                Canvas { ctx, size in paint(&ctx,size,mini:false) }
                    .contentShape(Rectangle()).clipped().gesture(handle(max(1,geo.size.width)))
            }.frame(height: 106).padding(.top, 6)
            HStack(spacing: 0) {
                ForEach(0..<5, id: \.self) { i in
                    if i > 0 { Spacer(minLength: 0) }
                    Text(time(zoom.from+CGFloat(i)*zoom.span/4)).font(.caption2).foregroundStyle(.secondary)
                }
            }
        }.monospacedDigit()
        .onChange(of: reduced, initial: true) { _, value in zoom.reduced = value }
        .onDisappear { hold?.cancel(); zoom.cancel() }
    }
}
