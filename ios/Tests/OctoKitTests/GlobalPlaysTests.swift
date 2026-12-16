import Foundation
import Testing
@testable import OctoKit

@Suite struct GlobalPlaysFormattingTests {
    @Test func nilZeroAndNegativeFormatEmpty() {
        #expect(formatGlobalPlayCount(nil) == "")
        #expect(formatGlobalPlayCount(0) == "")
        #expect(formatGlobalPlayCount(-42) == "")
    }

    @Test func underThousandFormatsExact() {
        #expect(formatGlobalPlayCount(1) == "1")
        #expect(formatGlobalPlayCount(842) == "842")
        #expect(formatGlobalPlayCount(999) == "999")
    }

    @Test func thousandsFormatWithCompactRounding() {
        #expect(formatGlobalPlayCount(1_000) == "1K")
        #expect(formatGlobalPlayCount(1_200) == "1.2K")
        #expect(formatGlobalPlayCount(2_000) == "2K")
        #expect(formatGlobalPlayCount(9_800) == "9.8K")
        #expect(formatGlobalPlayCount(9_950) == "10K")
        #expect(formatGlobalPlayCount(10_000) == "10K")
        #expect(formatGlobalPlayCount(15_000) == "15K")
        #expect(formatGlobalPlayCount(363_000) == "363K")
        #expect(formatGlobalPlayCount(999_500) == "1M")
    }

    @Test func millionsAndBillionsFormatWithCompactRounding() {
        #expect(formatGlobalPlayCount(1_000_000) == "1M")
        #expect(formatGlobalPlayCount(1_500_000) == "1.5M")
        #expect(formatGlobalPlayCount(2_000_000) == "2M")
        #expect(formatGlobalPlayCount(8_100_000) == "8.1M")
        #expect(formatGlobalPlayCount(9_950_000) == "10M")
        #expect(formatGlobalPlayCount(10_000_000) == "10M")
        #expect(formatGlobalPlayCount(151_000_000) == "151M")
        #expect(formatGlobalPlayCount(999_500_000) == "1B")
        #expect(formatGlobalPlayCount(1_000_000_000) == "1B")
        #expect(formatGlobalPlayCount(1_200_000_000) == "1.2B")
        #expect(formatGlobalPlayCount(2_000_000_000) == "2B")
        #expect(formatGlobalPlayCount(2_400_000_000) == "2.4B")
    }
}

@Suite struct GlobalPlaysModelAndProtocolTests {
    @Test func songDecodesGlobalPlayCount() throws {
        let json = #"{"id":"s1","title":"Creep","artist":"Radiohead","globalPlayCount":2400000000}"#
        let song = try JSONDecoder().decode(Song.self, from: Data(json.utf8))
        #expect(song.globalPlayCount == 2_400_000_000)

        let zeroJson = #"{"id":"s2","title":"Unknown","globalPlayCount":0}"#
        let zeroSong = try JSONDecoder().decode(Song.self, from: Data(zeroJson.utf8))
        #expect(zeroSong.globalPlayCount == nil)

        let missingJson = #"{"id":"s3","title":"Plain"}"#
        let missingSong = try JSONDecoder().decode(Song.self, from: Data(missingJson.utf8))
        #expect(missingSong.globalPlayCount == nil)

        let stringJson = #"{"id":"s4","title":"Quoted","globalPlayCount":"151000000"}"#
        let stringSong = try JSONDecoder().decode(Song.self, from: Data(stringJson.utf8))
        #expect(stringSong.globalPlayCount == 151_000_000)
    }

    @Test func serverSongDecodesAndPreservesGlobalPlayCount() throws {
        let json = #"{"id":"s1","title":"Creep","artist":"Radiohead","globalPlayCount":2400000000}"#
        let serverSong = try JSONDecoder().decode(ServerSong.self, from: Data(json.utf8))
        #expect(serverSong.globalPlayCount == 2_400_000_000)
        #expect(serverSong.plain.globalPlayCount == 2_400_000_000)
    }

    @Test func decodesGetGlobalPlayCountsResponse() throws {
        let payload = """
        {
          "subsonic-response": {
            "status": "ok",
            "version": "1.16.1",
            "globalPlayCounts": {
              "pending": true,
              "entry": [
                { "id": "s1", "globalPlayCount": 2400000000 },
                { "id": "s2", "globalPlayCount": 653000000 },
                { "id": "s3", "globalPlayCount": 0 }
              ]
            }
          }
        }
        """
        let decoded = try SubsonicClient.decodeGlobalPlayCounts(Data(payload.utf8))
        #expect(decoded.pending == true)
        #expect(decoded.entry == [
            GlobalPlayCountEntry(id: "s1", globalPlayCount: 2_400_000_000),
            GlobalPlayCountEntry(id: "s2", globalPlayCount: 653_000_000),
        ])

        let emptyPayload = #"{"subsonic-response":{"status":"ok","version":"1.16.1"}}"#
        let fallback = try SubsonicClient.decodeGlobalPlayCounts(Data(emptyPayload.utf8))
        #expect(fallback == GlobalPlayCountsResponse(pending: false, entry: []))
    }

    @Test func extensionConstantMatchesProtocol() {
        #expect(octoGlobalPlays == "octoGlobalPlays")
        let profile = ServerProfile(info: ServerInfo(version: "1.16.1", type: "octo", openSubsonic: true),
                                    extensions: ["\(octoGlobalPlays):1"])
        #expect(profile.lists(octoGlobalPlays, version: 1))
    }
}

@Suite struct GlobalPlaysSortingAndStoreTests {
    private func track(_ id: String, title: String, plays: Int64?) -> LibraryTrack {
        LibraryTrack(
            id: id, sourceId: "server:x", nativeId: id, title: title,
            searchKey: searchKey(title), sortKey: sortKey(title),
            artist: "Artist", artistId: "server:x:ar1", album: "Album", albumId: "server:x:al1",
            durationMs: 180_000, addedAt: 100, globalPlayCount: plays
        )
    }

    @Test func inMemorySortKeepsNilLastInBothDirectionsAndPreservesTies() {
        let items = [
            track("nil-1", title: "A", plays: nil),
            track("mid", title: "B", plays: 8_100_000),
            track("zero", title: "C", plays: 0),
            track("top-1", title: "D", plays: 2_400_000_000),
            track("low", title: "E", plays: 363_000),
            track("top-2", title: "F", plays: 2_400_000_000),
            track("nil-2", title: "G", plays: nil),
        ]

        let desc = sortedByGlobalPlays(items, descending: true, count: \.globalPlayCount).map(\.id)
        #expect(desc == ["top-1", "top-2", "mid", "low", "nil-1", "zero", "nil-2"])

        let asc = sortedByGlobalPlays(items, descending: false, count: \.globalPlayCount).map(\.id)
        #expect(asc == ["low", "mid", "top-1", "top-2", "nil-1", "zero", "nil-2"])
    }

    @Test func folderSortByMostPopularPutsNilLast() {
        let items = [
            track("1", title: "Alpha", plays: nil),
            track("2", title: "Beta", plays: 500_000),
            track("3", title: "Gamma", plays: 151_000_000),
        ]
        #expect(sortFolderSongs(items, ListOrder(.song(.mostPopular), descending: true)).map(\.id) == ["3", "2", "1"])
        #expect(sortFolderSongs(items, ListOrder(.song(.mostPopular), descending: false)).map(\.id) == ["2", "3", "1"])
    }

    @Test func catalogStorePersistsAndSortsGlobalPlayCounts() async throws {
        let store = try CatalogStore(path: ":memory:")
        let source = "server:octo.local"
        let s1 = SourceTrack(
            id: "\(source):s1", sourceId: source, nativeId: "s1", title: "Alpha",
            searchKey: "alpha", sortKey: "alpha", artist: "Band", artistId: "\(source):ar1",
            album: "Rec", albumId: "\(source):al1", durationMs: 200_000, addedAt: 1, globalPlayCount: nil
        )
        let s2 = SourceTrack(
            id: "\(source):s2", sourceId: source, nativeId: "s2", title: "Beta",
            searchKey: "beta", sortKey: "beta", artist: "Band", artistId: "\(source):ar1",
            album: "Rec", albumId: "\(source):al1", durationMs: 200_000, addedAt: 1, globalPlayCount: 8_100_000
        )
        let s3 = SourceTrack(
            id: "\(source):s3", sourceId: source, nativeId: "s3", title: "Gamma",
            searchKey: "gamma", sortKey: "gamma", artist: "Band", artistId: "\(source):ar1",
            album: "Rec", albumId: "\(source):al1", durationMs: 200_000, addedAt: 1, globalPlayCount: nil
        )
        let album = SourceAlbum(
            id: "\(source):al1", sourceId: source, nativeId: "al1", title: "Rec",
            searchKey: "rec", sortKey: "rec", artist: "Band", artistId: "\(source):ar1",
            songCount: 3, durationMs: 600_000, addedAt: 1
        )
        let artist = SourceArtist(
            id: "\(source):ar1", sourceId: source, name: "Band",
            searchKey: "band", sortKey: "band", albumCount: 1, songCount: 3
        )
        try await store.replaceSource(source, tracks: [s1, s2, s3], albums: [album], artists: [artist])
        try await store.rebuild(serverInUse: source)

        // Persist hydrated counts via both library id and bare server id.
        let changed = try await store.updateGlobalPlayCounts([
            "\(source):s1": 2_400_000_000,
            "s3": 363_000,
        ], sourceId: source)
        #expect(changed > 0)

        let descQuery = songQuery(.mostPopular, descending: true, scope: .all)
        let descRows = try await store.tracks(sql: descQuery.sql, args: descQuery.args).map(\.track)
        #expect(descRows.map(\.nativeId) == ["s1", "s2", "s3"])
        #expect(descRows.map(\.globalPlayCount) == [2_400_000_000, 8_100_000, 363_000])

        // Verify online_song hydration and playlistTracks query have no missed columns.
        let find = OnlineSong(
            id: findId("ext-1"), sourceId: source, nativeId: "ext-1",
            title: "Hit", artist: "Band", album: "Rec", seenAt: 1
        )
        try await store.insertFinds([find])
        try await store.updateGlobalPlayCounts(["ext-1": 151_000_000], sourceId: source)
        #expect(try await store.find(findId("ext-1"))?.globalPlayCount == 151_000_000)

        try await store.insertPlaylist(PlaylistRow(id: "pl1", name: "Mix", createdAt: 1, updatedAt: 1))
        let libTrack = try #require(try await store.track("\(source):s1"))
        let findTrack = try #require(try await store.find(findId("ext-1"))).asTrack
        try await store.addToPlaylist("pl1", tracks: [libTrack, findTrack], now: 2)
        let plTracks = try await store.playlistTracks("pl1")
        #expect(plTracks.map(\.track.globalPlayCount) == [2_400_000_000, 151_000_000])

        // Rebuilding the catalog preserves hydrated counts from source_track.
        try await store.rebuild(serverInUse: source)
        #expect(try await store.track("\(source):s1")?.globalPlayCount == 2_400_000_000)
        #expect(await store.missedColumns.isEmpty)
    }
}
