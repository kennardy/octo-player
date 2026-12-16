import Foundation

/// Screen context sent with `rest/getGlobalPlayCounts` so the server can pick the most efficient
/// YouTube Music batch strategy (`artist`, `album`, or mixed `list`).
public enum GlobalPlaysScope: String, Sendable, Encodable, Equatable {
    case artist
    case album
    case list
}

/// One song sent in the JSON body of `POST rest/getGlobalPlayCounts`.
public struct GlobalPlayCountQueryItem: Sendable, Equatable, Encodable {
    public var id: String
    public var artist: String
    public var title: String
    public var album: String?

    public init(id: String, artist: String, title: String, album: String? = nil) {
        self.id = id
        self.artist = artist
        self.title = title
        self.album = album
    }
}

/// One resolved global play count returned by `rest/getGlobalPlayCounts`.
public struct GlobalPlayCountEntry: Decodable, Sendable, Equatable {
    public var id: String
    public var globalPlayCount: Int64

    enum CodingKeys: String, CodingKey { case id, globalPlayCount }

    public init(id: String, globalPlayCount: Int64) {
        self.id = id
        self.globalPlayCount = globalPlayCount
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.id(.id)
        globalPlayCount = c.int64(.globalPlayCount) ?? 0
    }
}

/// The `globalPlayCounts` payload inside a `subsonic-response`.
public struct GlobalPlayCountsResponse: Decodable, Sendable, Equatable {
    public var pending: Bool
    public var entry: [GlobalPlayCountEntry]

    enum CodingKeys: String, CodingKey { case pending, entry }

    public init(pending: Bool = false, entry: [GlobalPlayCountEntry] = []) {
        self.pending = pending
        self.entry = entry
    }

    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        pending = c.bool(.pending) ?? false
        let raw = (try? c.decodeIfPresent([GlobalPlayCountEntry].self, forKey: .entry)) ?? []
        entry = raw.filter { !$0.id.isEmpty && $0.globalPlayCount > 0 }
    }
}

/// Formats a global play count using Octo's compact tabular rules:
/// - `nil` or `<= 0` -> `""`
/// - `1...999` -> exact integer (`"842"`)
/// - `1_000...9_999` -> 1 decimal `K`, dropping `.0` (`"1.2K"`, `"2K"`)
/// - `10_000...999_999` -> integer `K` (`"363K"`)
/// - `1_000_000...9_999_999` -> 1 decimal `M`, dropping `.0` (`"8.1M"`, `"2M"`)
/// - `10_000_000...999_999_999` -> integer `M` (`"151M"`)
/// - `>= 1_000_000_000` -> 1 decimal `B`, dropping `.0` (`"2.4B"`, `"2B"`)
public func formatGlobalPlayCount(_ count: Int64?) -> String {
    guard let n = count, n > 0 else { return "" }
    if n < 1_000 { return "\(n)" }
    if n < 10_000 {
        let tenths = (n + 50) / 100
        if tenths >= 100 { return "10K" }
        return tenths % 10 == 0 ? "\(tenths / 10)K" : "\(tenths / 10).\(tenths % 10)K"
    }
    if n < 1_000_000 {
        let k = (n + 500) / 1_000
        if k >= 1_000 { return "1M" }
        return "\(k)K"
    }
    if n < 10_000_000 {
        let tenths = (n + 50_000) / 100_000
        if tenths >= 100 { return "10M" }
        return tenths % 10 == 0 ? "\(tenths / 10)M" : "\(tenths / 10).\(tenths % 10)M"
    }
    if n < 1_000_000_000 {
        let m = (n + 500_000) / 1_000_000
        if m >= 1_000 { return "1B" }
        return "\(m)M"
    }
    let tenths = (n + 50_000_000) / 100_000_000
    return tenths % 10 == 0 ? "\(tenths / 10)B" : "\(tenths / 10).\(tenths % 10)B"
}

/// Sorts items by global play count (descending by default), keeping items with `nil` or `<= 0`
/// counts at the end in both directions and preserving original order on ties.
public func sortedByGlobalPlays<T>(_ items: [T], descending: Bool = true, count: (T) -> Int64?) -> [T] {
    sortedByKey(items, descending: descending, key: { item in
        count(item).flatMap { $0 > 0 ? $0 : nil }
    }, ties: { _, _ in false })
}
