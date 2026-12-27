import AVFoundation
import OctoKit
import SwiftUI

struct TrimTarget: Identifiable {
    let id: String
    let title: String
}

extension LibraryActions {
    func followTrims() async {
        trimRevision += 1
        trimEditor = nil
        player.trims = [:]
        guard let account = session.activeId, let client = session.client,
              session.extensions.contains("octoTrackTrim:1") else { return }
        let key = "trackTrims.\(account)"
        if let blob = UserDefaults.standard.data(forKey: key),
           let rows = try? JSONDecoder().decode([TrackTrim].self, from: blob) {
            await applyTrims(rows, account: account, revision: trimRevision)
        }
        while !Task.isCancelled && account == session.activeId {
            let version = trimRevision
            do {
                let result = try await client.trackTrims()
                guard !Task.isCancelled, account == session.activeId else { return }
                if version == trimRevision {
                    let changed = result.entry.compactMap { row -> String? in
                        guard let old = player.trims[row.id], old.fileRevision != row.fileRevision else { return nil }
                        return row.id
                    }
                    let replaced = Set(changed).union(result.reset.keys)
                    if !replaced.isEmpty, let source = session.inUse?.sourceId {
                        await state.offline.invalidateAndRefetch(serverIds: replaced, sourceId: source, metadataRefreshed: false)
                    }
                    await applyTrims(result.entry, account: account, revision: version)
                }
                for id in result.reset.keys {
                    guard let song = try? await client.song(id), !Task.isCancelled else { continue }
                    router.show("Audio updated. Your trim for “\(song.title)” was reset.", action: "Trim again") { [weak self] in
                        guard self?.session.activeId == account else { return }
                        self?.trimEditor = TrimTarget(id: id, title: song.title)
                    }
                }
            } catch { /* Keep the account's last successful sync offline. */ }
            try? await Task.sleep(for: .seconds(60))
        }
    }

    func applyTrims(_ entries: [TrackTrim], account: String, revision: Int) async {
        let rows = entries.filter(\.active)
        var byId = Dictionary(rows.map { ($0.id, $0) }, uniquingKeysWith: { _, new in new })
        if !rows.isEmpty, let source = session.inUse?.sourceId {
            let links = try? await state.library.store.libraryLinks(source, rows.map(\.id))
            for link in links ?? [] { byId[link.trackId] = byId[link.serverId] }
        }
        guard !Task.isCancelled, session.activeId == account, revision == trimRevision, byId != player.trims else { return }
        player.trims = byId
        let key = "trackTrims.\(account)"
        if rows.isEmpty { UserDefaults.standard.removeObject(forKey: key) }
        else if let data = try? JSONEncoder().encode(rows) { UserDefaults.standard.set(data, forKey: key) }
    }

    func saveTrim(_ draft: TrackTrim) async throws {
        guard let account = session.activeId, let client = session.client else { throw URLError(.notConnectedToInternet) }
        let saved = try await client.saveTrim(draft)
        guard saved.id == draft.id, saved.fileRevision == draft.fileRevision, saved.valid,
              session.activeId == account else { throw URLError(.badServerResponse) }
        trimRevision += 1
        var rows = player.trims.filter { $0.key == $0.value.id }
        rows[saved.id] = saved.active ? saved : nil
        await applyTrims(Array(rows.values), account: account, revision: trimRevision)
    }
}

struct TrimSheet: View {
    let target: TrimTarget
    @Environment(LibraryActions.self) private var actions
    @Environment(\.dismiss) private var dismiss
    @State private var draft: TrackTrim?
    @State private var error: String?
    @State private var saving = false
    @State private var preview = AVPlayer()
    @State private var resume: String?
    @State private var cursor: Int?
    @State private var playing = false
    @State private var limit = 0
    @State private var zoom = TrimViewport()

    private func time(_ ms: Int) -> String {
        String(format: "%d:%02d.%d", ms / 60000, ms / 1000 % 60, ms / 100 % 10)
    }

    private func listen(_ from: Int, _ to: Int) {
        guard from < to, let client = actions.session.client else { return }
        let player = actions.player
        if player.wantsToPlay {
            resume = player.currentItem?.entryId
            player.pause()
        }
        let url = client.url("stream", [("id", target.id), ("format", "raw"), ("octoTrimPreview", "1")])
        let item = AVPlayerItem(url: url)
        item.forwardPlaybackEndTime = CMTime(value: Int64(to), timescale: 1000)
        cursor = from
        limit = to
        playing = true
        preview.replaceCurrentItem(with: item)
        preview.seek(to: CMTime(value: Int64(from), timescale: 1000), toleranceBefore: .zero, toleranceAfter: .zero)
        preview.play()
    }

    private func position() -> Int? {
        guard playing, preview.currentItem?.status == .readyToPlay else { return cursor }
        let seconds = preview.currentTime().seconds
        guard seconds.isFinite else { return cursor }
        return min(limit, max(0, Int((seconds * 1000).rounded())))
    }

    private func stop() {
        preview.pause()
        playing = false
        cursor = nil
    }

    private func toggle(_ t: TrackTrim) {
        if playing {
            cursor = position()
            preview.pause()
            playing = false
        } else if let cursor, cursor < limit {
            listen(cursor, limit)
        } else {
            listen(t.startMs, t.endMs)
        }
    }

    private func canCut(_ start: Bool, at ms: Int?, in t: TrackTrim) -> Bool {
        guard let ms, ms > t.startMs, ms < t.endMs else { return false }
        return (start ? t.endMs-ms : ms-t.startMs) >= 100
    }

    private func cut(_ start: Bool, _ t: TrackTrim) -> some View {
        Button {
            guard let ms = position(), canCut(start, at: ms, in: t) else { return }
            adjust(start, ms, hear: false)
            zoom.reveal(ms, start: start)
            if start && playing {
                if limit != t.endMs { listen(ms, t.endMs) }
            } else {
                stop()
                cursor = ms
                limit = start ? t.endMs : ms
            }
        } label: {
            Canvas { ctx, _ in
                var path = Path()
                path.move(to: CGPoint(x: 9, y: 2))
                path.addLine(to: CGPoint(x: 5, y: 2))
                path.addLine(to: CGPoint(x: 5, y: 22))
                path.addLine(to: CGPoint(x: 9, y: 22))
                for (index, h) in [2, 6, 9, 4, 2].enumerated() {
                    let x = 11 + 4 * index
                    path.move(to: CGPoint(x: x, y: 12-h))
                    path.addLine(to: CGPoint(x: x, y: 12+h))
                }
                ctx.stroke(path, with: .color(.accentColor), style: StrokeStyle(lineWidth: 2.2, lineCap: .round, lineJoin: .round))
            }
            .frame(width: 30, height: 24).scaleEffect(x: start ? 1 : -1, y: 1)
            .frame(width: 68, height: 48).contentShape(Rectangle())
        }
        .opacity(canCut(start, at: cursor, in: t) ? 1 : 0.4)
        .disabled(!canCut(start, at: cursor, in: t))
        .accessibilityLabel(start ? "Set start at playhead" : "Set end at playhead")
    }

    private func adjust(_ start: Bool, _ ms: Int, hear: Bool) {
        guard var row = draft else { return }
        let gap = min(100, row.durationMs)
        if start { row.startMs = max(0, min(row.endMs - gap, ms)) }
        else { row.endMs = min(row.durationMs, max(row.startMs + gap, ms)) }
        draft = row
        if hear {
            zoom.reveal(start ? row.startMs : row.endMs, start: start)
            if start { listen(row.startMs, min(row.endMs, row.startMs + 3000)) }
            else { listen(max(row.startMs, row.endMs - 3000), row.endMs) }
        }
    }

    private func wave(_ t: TrackTrim) -> some View {
        TrimWaveView(track: t, zoom: zoom, cursor: cursor, stop: stop,
                     adjust: { adjust($0, $1, hear: $2) }, listen: { listen($0, t.endMs) })
    }

    private func edge(_ start: Bool, _ ms: Int) -> some View {
        HStack(spacing: 0) {
            Button { adjust(start, ms-100, hear: true) } label: { Text("−").frame(width: 38, height: 44) }
            Button { zoom.focus(ms, start: start) } label: {
                VStack(spacing: 2) {
                    Text(start ? "Start" : "End").font(.caption).foregroundStyle(.secondary)
                    Text(time(ms)).monospacedDigit().font(.subheadline.bold()).lineLimit(1).minimumScaleFactor(0.7)
                }.frame(minHeight: 44)
            }.buttonStyle(.plain)
            Button { adjust(start, ms+100, hear: true) } label: { Text("+").frame(width: 38, height: 44) }
        }
    }

    private var editor: some View {
            VStack(spacing: 14) {
                if let t = draft {
                    HStack {
                        Text(target.title).font(.headline).lineLimit(1)
                        Spacer()
                        VStack(alignment: .trailing) {
                            Text(time(t.length)).bold()
                            Text("of \(time(t.durationMs))").font(.caption).foregroundStyle(.secondary)
                        }.monospacedDigit()
                    }
                    wave(t)
                    HStack(alignment: .top, spacing: 20) {
                        cut(true, t)
                        VStack(spacing: 4) {
                            Button { toggle(t) } label: {
                                Image(systemName: playing ? "pause.fill" : "play.fill")
                                    .foregroundStyle(.background).frame(width: 48, height: 48)
                                    .background(Color.accentColor, in: Circle())
                            }.accessibilityLabel(playing ? "Pause" : "Play selection")
                            Text(cursor.map(time) ?? "–:––.–").font(.caption).monospacedDigit()
                        }
                        cut(false, t)
                    }
                    HStack { edge(true, t.startMs); Spacer(minLength: 4); edge(false, t.endMs) }
                    Divider()
                    HStack {
                        Button("Restore original") {
                            stop()
                            draft?.startMs = 0
                            draft?.endMs = t.durationMs
                            zoom.full()
                        }.disabled(!t.active)
                        Spacer()
                        Button("Hear original") { listen(0, t.durationMs) }
                    }.font(.subheadline)
                } else if error == nil { ProgressView("Preparing waveform…") }
                if let error { Text(error).font(.footnote) }
            }
            .padding().disabled(saving)
    }

    var body: some View {
        NavigationStack {
            ScrollView { editor }
            .scrollBounceBehavior(.basedOnSize)
            .navigationTitle("Trim song").navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() }.disabled(saving) }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") {
                        guard let draft else { return }
                        preview.pause()
                        saving = true
                        Task {
                            defer { saving = false }
                            do { try await actions.saveTrim(draft); dismiss() }
                            catch { self.error = "Couldn’t save. Reopen if the audio changed." }
                        }
                    }.disabled(draft == nil || saving)
                }
            }
        }
        .task {
            do {
                let row = try await actions.session.client?.trackTrim(target.id)
                if let row { zoom.prepare(row); draft = row }
            }
            catch { self.error = "Couldn’t load the audio. Check your connection." }
        }
        .task(id: playing) {
            while playing && !Task.isCancelled {
                do { try await Task.sleep(for: .milliseconds(40)) } catch { return }
                guard playing else { return }
                cursor = position()
                if preview.currentItem?.status == .failed || (cursor ?? 0) >= limit { stop() }
            }
        }
        .onDisappear {
            zoom.cancel()
            stop()
            if let resume, resume == actions.player.currentItem?.entryId { actions.player.resume() }
        }
    }
}
