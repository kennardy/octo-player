import Foundation

public struct TrackTrim: Codable, Sendable, Equatable, Identifiable {
    public let id: String
    public let fileRevision: String
    public let durationMs: Int
    public var startMs: Int
    public var endMs: Int
    public let peaks: [UInt8]?
    public let rms: [UInt16]?

    public var length: Int { endMs - startMs }
    public var valid: Bool { !id.isEmpty && !fileRevision.isEmpty && startMs >= 0 && startMs < endMs && endMs <= durationMs }
    public var active: Bool { valid && (startMs > 0 || endMs < durationMs) }
}

public struct TrackTrims: Decodable, Sendable {
    public let entry: [TrackTrim]
    public let reset: [String: String]
}

extension SubsonicClient {
    public func trackTrims() async throws -> TrackTrims {
        try await answer("getTrackTrims", [], key: "trackTrims", timeout: 60)
    }

    public func trackTrim(_ id: String) async throws -> TrackTrim {
        let row: TrackTrim = try await answer("getTrackTrim", [("id", id)], key: "trackTrim", timeout: 60)
        guard row.valid, row.id == id else { throw URLError(.cannotParseResponse) }
        return row
    }

    public func saveTrim(_ trim: TrackTrim) async throws -> TrackTrim {
        let params = [("id", trim.id), ("fileRevision", trim.fileRevision),
                      ("startMs", String(trim.startMs)), ("endMs", String(trim.endMs))]
        let data = try await postForm("setTrackTrim", params, timeout: 60)
        return try Self.read(data, key: "trackTrim", fallback: nil)
    }
}
