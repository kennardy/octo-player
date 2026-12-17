import Foundation

public enum ArtistDiscographyConfig {
    public static let batchSize = 5
    public static let initialOnlineAlbums = 40
    public static let durationToleranceSec = 12
}

private let discographyStrippableRegex: NSRegularExpression = {
    let pattern = #"^(?:(?:feat\.?|ft\.?|featuring|with)\b.*|remaster(?:ed)?(?:\s+\d{4})?|\d{4}\s+remaster(?:ed)?|explicit(?:\s+version)?|clean(?:\s+version)?|radio\s+edit|album\s+version|single\s+version|original\s+mix|original\s+version|bonus\s+track|deluxe(?:\s+edition|\s+version)?|explicit\s+edit)$"#
    return try! NSRegularExpression(pattern: pattern, options: [.caseInsensitive])
}()

private let discographyBracketRegex: NSRegularExpression = {
    try! NSRegularExpression(pattern: #"[\(\[]([^\)\]]+)[\)\]]"#, options: [])
}()

private let discographyTrailingDashRegex: NSRegularExpression = {
    let pattern = #"\s*[-\u2013\u2014]\s*(?:remaster(?:ed)?(?:\s+\d{4})?|\d{4}\s+remaster(?:ed)?|single\s+version|album\s+version|radio\s+edit|explicit|clean|original\s+mix|bonus\s+track|deluxe(?:\s+edition)?)\s*$"#
    return try! NSRegularExpression(pattern: pattern, options: [.caseInsensitive])
}()

private let discographyFeatSuffixRegex: NSRegularExpression = {
    try! NSRegularExpression(pattern: #"\s+(?:feat\.?|ft\.?|featuring)\s+.+$"#, options: [.caseInsensitive])
}()

/// Normalizes a track title for cross-release artist discography deduplication.
/// Preserves distinct musical variants (remix, live, acoustic, etc.) while folding
/// featuring/remaster/explicit/single annotations.
public func normalizeDiscographyTitle(_ raw: String) -> String {
    var s = raw.trimmingCharacters(in: .whitespacesAndNewlines)
    if s.isEmpty { return "" }

    let ns = s as NSString
    let matches = discographyBracketRegex.matches(in: s, range: NSRange(location: 0, length: ns.length))
    if !matches.isEmpty {
        var out = ""
        var cursor = 0
        for match in matches {
            if match.range.location > cursor {
                out += ns.substring(with: NSRange(location: cursor, length: match.range.location - cursor))
            }
            let inner = ns.substring(with: match.range(at: 1)).trimmingCharacters(in: .whitespacesAndNewlines)
            let innerRange = NSRange(location: 0, length: (inner as NSString).length)
            if discographyStrippableRegex.firstMatch(in: inner, range: innerRange) != nil {
                out += " "
            } else {
                out += " (\(inner.lowercased())) "
            }
            cursor = match.range.location + match.range.length
        }
        if cursor < ns.length {
            out += ns.substring(from: cursor)
        }
        s = out
    }

    while true {
        let range = NSRange(location: 0, length: (s as NSString).length)
        let next = discographyTrailingDashRegex.stringByReplacingMatches(in: s, range: range, withTemplate: "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if next == s { break }
        s = next
    }

    let featRange = NSRange(location: 0, length: (s as NSString).length)
    s = discographyFeatSuffixRegex.stringByReplacingMatches(in: s, range: featRange, withTemplate: "")
    s = s.lowercased()

    var cleaned = ""
    cleaned.reserveCapacity(s.count)
    var lastWasSpace = true
    for scalar in s.unicodeScalars {
        if CharacterSet.alphanumerics.contains(scalar) {
            cleaned.unicodeScalars.append(scalar)
            lastWasSpace = false
        } else if !lastWasSpace {
            cleaned.append(" ")
            lastWasSpace = true
        }
    }
    return cleaned.trimmingCharacters(in: .whitespaces)
}

private func durationsCompatible(_ aSec: Int, _ bSec: Int) -> Bool {
    if aSec <= 0 || bSec <= 0 { return true }
    return abs(aSec - bSec) <= ArtistDiscographyConfig.durationToleranceSec
}

/// Deduplicates songs across an artist's local library and online releases.
/// Local tracks always beat external duplicates; among externals, higher global play count wins.
public func deduplicateArtistSongs<T>(
    _ songs: [T],
    idOf: (T) -> String,
    titleOf: (T) -> String,
    durationSecOf: (T) -> Int,
    isExternalOf: (T) -> Bool,
    globalPlaysOf: (T) -> Int64? = { _ in nil }
) -> [T] {
    if songs.count <= 1 { return songs }

    var result: [T] = []
    result.reserveCapacity(songs.count)
    var seenIds = Set<String>()
    var byTitle: [String: [Int]] = [:]

    for song in songs {
        let id = idOf(song)
        if !id.isEmpty && !seenIds.insert(id).inserted { continue }

        let key = normalizeDiscographyTitle(titleOf(song))
        if key.isEmpty {
            result.append(song)
            continue
        }

        let dur = durationSecOf(song)
        let ext = isExternalOf(song)
        var matchIndex = -1
        if let bucket = byTitle[key] {
            for idx in bucket {
                if durationsCompatible(durationSecOf(result[idx]), dur) {
                    matchIndex = idx
                    break
                }
            }
        }

        if matchIndex < 0 {
            let newIdx = result.count
            result.append(song)
            byTitle[key, default: []].append(newIdx)
        } else {
            let existing = result[matchIndex]
            let existingExt = isExternalOf(existing)
            if existingExt && !ext {
                result[matchIndex] = song
            } else if !existingExt && ext {
                continue
            } else if existingExt && ext {
                let newPlays = max(0, globalPlaysOf(song) ?? 0)
                let oldPlays = max(0, globalPlaysOf(existing) ?? 0)
                if newPlays > oldPlays { result[matchIndex] = song }
            } else {
                let newIdx = result.count
                result.append(song)
                byTitle[key, default: []].append(newIdx)
            }
        }
    }
    return result
}
