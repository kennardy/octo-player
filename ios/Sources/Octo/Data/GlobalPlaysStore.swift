import Foundation
import Observation
import OctoKit

/// Reactive in-memory overlay and silent background hydrator for YouTube Music global play counts
/// (`octoGlobalPlays:1`).
///
/// Hydrated counts are written to both `counts` (so online tracks and currently rendered rows update
/// immediately) and `CatalogStore` (so SQL-based library sorting sees them right away).
@MainActor
@Observable
final class GlobalPlaysStore {
    /// Hydrated global play counts keyed by library track id, `find:<serverId>`, or bare server id.
    private(set) var counts: [String: Int64] = [:]

    @ObservationIgnored private let session: Session
    @ObservationIgnored private let library: Library
    @ObservationIgnored private var serverId: String?
    /// Recently attempted ids (after `pending == false` or second attempt) to avoid re-polling
    /// unmatched tracks when `CatalogStore` bumps `libraryVersion`.
    @ObservationIgnored private var cooldownUntil: [String: Date] = [:]
    @ObservationIgnored private let cooldownSeconds: TimeInterval = 30

    init(session: Session, library: Library) {
        self.session = session
        self.library = library
        serverId = session.activeId
    }

    /// Drops cached counts when switching to another server or signing out.
    func serverChanged() {
        let current = session.activeId
        guard current != serverId else { return }
        serverId = current
        counts = [:]
        cooldownUntil = [:]
    }

    /// The best known global play count for a library or found track, consulting the live overlay first.
    func count(for track: LibraryTrack) -> Int64? {
        if let value = counts[track.id], value > 0 { return value }
        if !track.nativeId.isEmpty, let value = counts[track.nativeId], value > 0 { return value }
        if let value = track.globalPlayCount, value > 0 { return value }
        return nil
    }

    /// The best known global play count for a server `Song`, consulting the live overlay first.
    func count(for song: Song) -> Int64? {
        if let value = counts[song.id], value > 0 { return value }
        let fid = findId(song.id)
        if let value = counts[fid], value > 0 { return value }
        if let source = library.serverInUse, let value = counts["\(source):\(song.id)"], value > 0 { return value }
        if let value = song.globalPlayCount, value > 0 { return value }
        return nil
    }

    /// Sorts library/found tracks by global play count descending (`nil` always last), consulting
    /// both persisted and newly hydrated counts.
    func sortedByPopularity(_ tracks: [LibraryTrack]) -> [LibraryTrack] {
        sortedByGlobalPlays(tracks, descending: true) { count(for: $0) }
    }

    /// Sorts server `Song` items by global play count descending (`nil` always last), consulting
    /// both response and newly hydrated counts.
    func sortedByPopularity(_ songs: [Song]) -> [Song] {
        sortedByGlobalPlays(songs, descending: true) { count(for: $0) }
    }

    /// Silently hydrates missing global play counts for library/found tracks (up to 2 attempts if the
    /// server answers `pending: true`). Cancels cleanly when the owning SwiftUI `.task` disappears.
    func hydrate(tracks: [LibraryTrack], scope: GlobalPlaysScope, limit: Int? = nil) async {
        serverChanged()
        guard session.globalPlays, !tracks.isEmpty else { return }
        let now = Date()
        var seen = Set<String>()
        var items: [GlobalPlayCountQueryItem] = []
        var aliases: [String: [String]] = [:]
        for track in tracks {
            if let limit, items.count >= limit { break }
            guard count(for: track) == nil else { continue }
            guard seen.insert(track.id).inserted else { continue }
            if let until = cooldownUntil[track.id], until > now { continue }
            let artist = track.artist.trimmingCharacters(in: .whitespacesAndNewlines)
            let title = track.title.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !artist.isEmpty, !title.isEmpty else { continue }
            let album = track.album.trimmingCharacters(in: .whitespacesAndNewlines)
            items.append(GlobalPlayCountQueryItem(
                id: track.id,
                artist: artist,
                title: title,
                album: album.isEmpty ? nil : album
            ))
            var keys = [track.id]
            if !track.nativeId.isEmpty && track.nativeId != track.id { keys.append(track.nativeId) }
            aliases[track.id] = keys
        }
        await hydrateItems(items, aliases: aliases, scope: scope)
    }

    /// Silently hydrates missing global play counts for server `Song` items (up to 2 attempts if the
    /// server answers `pending: true`).
    func hydrate(songs: [Song], scope: GlobalPlaysScope, limit: Int? = nil) async {
        serverChanged()
        guard session.globalPlays, !songs.isEmpty else { return }
        let now = Date()
        let source = library.serverInUse
        var seen = Set<String>()
        var items: [GlobalPlayCountQueryItem] = []
        var aliases: [String: [String]] = [:]
        for song in songs {
            if let limit, items.count >= limit { break }
            guard count(for: song) == nil else { continue }
            guard seen.insert(song.id).inserted else { continue }
            if let until = cooldownUntil[song.id], until > now { continue }
            let artist = (song.artist ?? song.displayArtist ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            let title = song.title.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !artist.isEmpty, !title.isEmpty else { continue }
            let album = (song.album ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
            items.append(GlobalPlayCountQueryItem(
                id: song.id,
                artist: artist,
                title: title,
                album: album.isEmpty ? nil : album
            ))
            var keys = [song.id]
            if song.isExternal {
                keys.append(findId(song.id))
            } else if let source {
                keys.append("\(source):\(song.id)")
            }
            aliases[song.id] = keys
        }
        await hydrateItems(items, aliases: aliases, scope: scope)
    }

    private func hydrateItems(
        _ items: [GlobalPlayCountQueryItem],
        aliases: [String: [String]],
        scope: GlobalPlaysScope
    ) async {
        guard !items.isEmpty, session.globalPlays, let client = session.client else { return }
        let activeAtStart = session.activeId
        let sourceId = session.active?.sourceId ?? library.serverInUse

        for start in stride(from: 0, to: items.count, by: 100) {
            if Task.isCancelled || session.activeId != activeAtStart || !session.globalPlays { return }
            var remaining = Array(items[start..<min(start + 100, items.count)])
            let requestedIds = remaining.map(\.id)

            for attempt in 0..<2 {
                if Task.isCancelled || session.activeId != activeAtStart || !session.globalPlays { return }
                if attempt > 0 {
                    try? await Task.sleep(for: .milliseconds(2_000))
                    if Task.isCancelled || session.activeId != activeAtStart || !session.globalPlays { return }
                }
                guard let response = try? await client.getGlobalPlayCounts(items: remaining, scope: scope) else {
                    break
                }
                if Task.isCancelled || session.activeId != activeAtStart { return }
                var dbUpdates: [String: Int64] = [:]
                var resolvedIds = Set<String>()
                for entry in response.entry where entry.globalPlayCount > 0 {
                    resolvedIds.insert(entry.id)
                    dbUpdates[entry.id] = entry.globalPlayCount
                    for key in aliases[entry.id] ?? [entry.id] {
                        counts[key] = entry.globalPlayCount
                    }
                }
                if !dbUpdates.isEmpty {
                    let store = library.store
                    _ = try? await store.updateGlobalPlayCounts(dbUpdates, sourceId: sourceId)
                }
                if !response.pending { break }
                remaining = remaining.filter { !resolvedIds.contains($0.id) }
                if remaining.isEmpty { break }
            }

            let until = Date().addingTimeInterval(cooldownSeconds)
            for id in requestedIds where counts[id] == nil {
                cooldownUntil[id] = until
            }
        }
    }
}
