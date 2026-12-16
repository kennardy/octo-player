import Foundation
import Testing
@testable import OctoKit

/// Opening a library database written by a newer Octo.
@Suite struct SchemaVersionTests {
    private func tempPath() -> String {
        FileManager.default.temporaryDirectory.appendingPathComponent("schema-\(UUID().uuidString).sqlite").path
    }

    private func tables(_ db: SQLiteDatabase) throws -> [String] {
        try db.strings("SELECT name FROM sqlite_master WHERE type = 'table' ORDER BY name")
    }

    @Test func aVersionTwoFileOpenedByAVersionOneSchemaIsLeftAsItIs() throws {
        let path = tempPath()
        defer { for end in ["", "-wal", "-shm"] { try? FileManager.default.removeItem(atPath: path + end) } }
        do {
            let db = try SQLiteDatabase(path: path)
            try db.execute("CREATE TABLE marker (x INTEGER); INSERT INTO marker VALUES (7);")
            db.userVersion = 2
        }
        do {
            let db = try SQLiteDatabase(path: path)
            #expect(throws: NewerCatalogFile(found: 2, known: 1)) {
                try Schema.open(db, version: 1, migrations: [:])
            }
        }
        let reopened = try SQLiteDatabase(path: path)
        #expect(reopened.userVersion == 2)
        #expect(try tables(reopened) == ["marker"])
        #expect(try reopened.scalar("SELECT x FROM marker") == 7)
    }

    @Test func aVersionTwoFileGainsTheFamilyColumns() throws {
        let path = tempPath()
        defer { for end in ["", "-wal", "-shm"] { try? FileManager.default.removeItem(atPath: path + end) } }
        do {
            let db = try SQLiteDatabase(path: path)
            try db.execute("""
                CREATE TABLE playlist (
                    id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                    serverId TEXT, sourceId TEXT, syncedAt INTEGER, syncedName TEXT, serverStamp TEXT, octoNotice TEXT);
                INSERT INTO playlist (id, name, createdAt, updatedAt) VALUES ('p', 'Mix', 1, 2);
                """)
            db.userVersion = 2
        }
        let db = try SQLiteDatabase(path: path)
        try Schema.open(db)
        #expect(db.userVersion == Schema.version)
        let row = try #require(try db.rows(PlaylistRow.self, "SELECT * FROM playlist").first)
        #expect(row.name == "Mix")
        #expect(!row.family)
        #expect(row.syncedSongs == nil)
    }

    @Test func aVersionThreeFileGainsTheFamilyRightsColumns() throws {
        let path = tempPath()
        defer { for end in ["", "-wal", "-shm"] { try? FileManager.default.removeItem(atPath: path + end) } }
        do {
            let db = try SQLiteDatabase(path: path)
            try db.execute("""
                CREATE TABLE playlist (
                    id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                    serverId TEXT, sourceId TEXT, syncedAt INTEGER, syncedName TEXT, serverStamp TEXT, octoNotice TEXT,
                    family INTEGER NOT NULL DEFAULT 0, syncedSongs TEXT);
                INSERT INTO playlist (id, name, createdAt, updatedAt, family) VALUES ('p', 'Mix', 1, 2, 1);
                """)
            db.userVersion = 3
        }
        let db = try SQLiteDatabase(path: path)
        try Schema.open(db)
        #expect(db.userVersion == Schema.version)
        let row = try #require(try db.rows(PlaylistRow.self, "SELECT * FROM playlist").first)
        #expect(row.name == "Mix")
        #expect(row.family)
        #expect(!row.familyMayAdd && !row.familyMayRemove && !row.familyMayRename && !row.familyMayDelete)
    }

    @Test func aVersionFourFileGainsTheMarksAndTheFolderTablesAndKeepsItsBases() throws {
        let path = tempPath()
        defer { for end in ["", "-wal", "-shm"] { try? FileManager.default.removeItem(atPath: path + end) } }
        do {
            let db = try SQLiteDatabase(path: path)
            try db.execute("""
                CREATE TABLE playlist (
                    id TEXT NOT NULL PRIMARY KEY, name TEXT NOT NULL, createdAt INTEGER NOT NULL, updatedAt INTEGER NOT NULL,
                    serverId TEXT, sourceId TEXT, syncedAt INTEGER, syncedName TEXT, serverStamp TEXT, octoNotice TEXT,
                    family INTEGER NOT NULL DEFAULT 0, syncedSongs TEXT, familyMayAdd INTEGER NOT NULL DEFAULT 0,
                    familyMayRemove INTEGER NOT NULL DEFAULT 0, familyMayRename INTEGER NOT NULL DEFAULT 0,
                    familyMayDelete INTEGER NOT NULL DEFAULT 0);
                INSERT INTO playlist (id, name, createdAt, updatedAt, serverId, sourceId, syncedAt, family, syncedSongs)
                    VALUES ('p', 'Mix', 1, 2, 'pl9', 's', 2, 1, 'a');
                """)
            db.userVersion = 4
        }
        let db = try SQLiteDatabase(path: path)
        try Schema.open(db)
        #expect(db.userVersion == Schema.version)
        let row = try #require(try db.rows(PlaylistRow.self, "SELECT * FROM playlist").first)
        #expect(row.family)
        #expect(row.syncedSongs == "a", "a family playlist keeps the base its family path wrote")
        #expect(row.upkeep == nil)
        #expect(!row.octoImport)
        let names = try tables(db)
        for table in ["folder_op", "playlist_base_mark", "playlist_folder", "playlist_place"] { #expect(names.contains(table)) }
    }

    @Test func aVersionFiveFileGainsGlobalPlayCountColumns() throws {
        let path = tempPath()
        defer { for end in ["", "-wal", "-shm"] { try? FileManager.default.removeItem(atPath: path + end) } }
        do {
            let db = try SQLiteDatabase(path: path)
            try db.execute("""
                CREATE TABLE track (
                    id TEXT NOT NULL PRIMARY KEY, sourceId TEXT NOT NULL, nativeId TEXT NOT NULL, title TEXT NOT NULL,
                    searchKey TEXT NOT NULL, sortKey TEXT NOT NULL, artist TEXT NOT NULL, artistId TEXT NOT NULL, album TEXT NOT NULL,
                    albumId TEXT NOT NULL, trackNo INTEGER, discNo INTEGER, year INTEGER, durationMs INTEGER NOT NULL,
                    addedAt INTEGER NOT NULL, mimeType TEXT, sizeBytes INTEGER, artwork TEXT, uri TEXT,
                    albumOrder INTEGER NOT NULL DEFAULT 0, relinkKey TEXT NOT NULL DEFAULT '', genre TEXT NOT NULL DEFAULT '',
                    onPhone INTEGER NOT NULL DEFAULT 1, rating INTEGER NOT NULL DEFAULT 0, explicit INTEGER);
                INSERT INTO track (id, sourceId, nativeId, title, searchKey, sortKey, artist, artistId, album, albumId, durationMs, addedAt)
                    VALUES ('t1', 's', 'n1', 'Creep', 'creep', 'creep', 'Radiohead', 'ar1', 'Pablo Honey', 'al1', 238000, 1);
                """)
            db.userVersion = 5
        }
        let db = try SQLiteDatabase(path: path)
        try Schema.open(db)
        #expect(db.userVersion == Schema.version)
        let row = try #require(try db.rows(LibraryTrack.self, "SELECT * FROM track").first)
        #expect(row.id == "t1")
        #expect(row.globalPlayCount == nil)
        try db.run("UPDATE track SET globalPlayCount = ? WHERE id = ?", [Int64(2_400_000_000), "t1"])
        let updated = try #require(try db.rows(LibraryTrack.self, "SELECT * FROM track").first)
        #expect(updated.globalPlayCount == 2_400_000_000)
    }

    @Test func openingTwiceStaysAtTheCurrentVersionAndKeepsRows() throws {
        let path = tempPath()
        defer { for end in ["", "-wal", "-shm"] { try? FileManager.default.removeItem(atPath: path + end) } }
        do {
            let db = try SQLiteDatabase(path: path)
            try Schema.open(db)
            try db.execute("INSERT INTO playlist (id, name, createdAt, updatedAt) VALUES ('p', 'Mix', 1, 2)")
        }
        let db = try SQLiteDatabase(path: path)
        try Schema.open(db)
        #expect(db.userVersion == Schema.version)
        #expect(try db.rows(PlaylistRow.self, "SELECT * FROM playlist").map(\.id) == ["p"])
    }

    @Test func theStoreThrowsForANewerFileSoTheAppOpensAFreshOne() throws {
        let path = tempPath()
        defer { for end in ["", "-wal", "-shm"] { try? FileManager.default.removeItem(atPath: path + end) } }
        do {
            let db = try SQLiteDatabase(path: path)
            db.userVersion = Schema.version + 1
        }
        #expect(throws: NewerCatalogFile(found: Schema.version + 1, known: Schema.version)) {
            _ = try CatalogStore(path: path)
        }
        #expect(try SQLiteDatabase(path: path).userVersion == Schema.version + 1)
    }
}
