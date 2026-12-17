import Testing
@testable import OctoKit

struct ArtistDiscographyTests {
    private struct Item {
        let id: String
        let title: String
        let duration: Int
        let external: Bool
        let plays: Int64?
    }

    @Test func normalizeStripsMetadataButKeepsVariants() {
        #expect(normalizeDiscographyTitle("Blinding Lights (Remastered 2023)") == "blinding lights")
        #expect(normalizeDiscographyTitle("Save Your Tears (feat. Ariana Grande)") == "save your tears")
        #expect(normalizeDiscographyTitle("shoulda coulda woulda (feat. Deem Spencer & Torii Wolf)") == "shoulda coulda woulda")
        #expect(normalizeDiscographyTitle("Blinding Lights (Remix)") == "blinding lights remix")
        #expect(normalizeDiscographyTitle("Blinding Lights (Live)") == "blinding lights live")
    }

    @Test func localTrackBeatsExternalAndHigherPlaysWinsAmongExternals() {
        let list = [
            Item(id: "ext-1", title: "shoulda coulda woulda (feat. Deem Spencer)", duration: 157, external: true, plays: 500_000),
            Item(id: "loc-1", title: "shoulda coulda woulda", duration: 158, external: false, plays: nil),
            Item(id: "ext-s", title: "Starboy (feat. Daft Punk)", duration: 230, external: true, plays: 100_000),
            Item(id: "ext-a", title: "Starboy", duration: 231, external: true, plays: 4_200_000_000),
            Item(id: "ext-r", title: "Starboy (Remix)", duration: 230, external: true, plays: 50_000),
        ]
        let out = deduplicateArtistSongs(
            list,
            idOf: \.id,
            titleOf: \.title,
            durationSecOf: \.duration,
            isExternalOf: \.external,
            globalPlaysOf: \.plays
        )
        #expect(out.map(\.id) == ["loc-1", "ext-a", "ext-r"])
    }
}
