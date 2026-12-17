import XCTest

@testable import DvCore
@testable import DvPlayer

/// 首页落盘缓存（HomeDiskCache）的读写与合并语义。
///
/// 首屏慢的修法之一：启动先把上次的首页数据铺出来，后台刷新回来再替换。
/// 这里钉三件事：
/// - 存了就能原样读回来（落盘 → 启动铺缓存的完整链路）；
/// - 文件损坏 / 版本不对一律当没有缓存，绝不让首页起不来；
/// - 合并只覆盖「这次真读回来的段」：某一段失败要保留旧值，
///   真的为空（空数组）要如实覆盖——不能一直留着陈旧的。
final class HomeDiskCacheTests: XCTestCase {

    private var tempDir: URL!

    override func setUpWithError() throws {
        tempDir = FileManager.default.temporaryDirectory
            .appendingPathComponent("HomeDiskCacheTests-\(UUID().uuidString)",
                                     isDirectory: true)
        try FileManager.default.createDirectory(at: tempDir,
                                                withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws {
        try? FileManager.default.removeItem(at: tempDir)
    }

    private var fileURL: URL {
        tempDir.appendingPathComponent("home-snapshot.json")
    }

    private func lib(_ id: String, sourceId: String = "src") -> MediaLibrary {
        MediaLibrary(id: id, title: id, sourceId: sourceId, posterPath: nil,
                     category: "movie")
    }

    private func item(_ id: String) -> MediaItem {
        MediaItem(id: id, title: id, kind: "movie", sourceId: "src")
    }

    private func record(_ itemId: String) -> PlayRecord {
        PlayRecord(itemId: itemId, title: itemId, sourceId: "src",
                   seriesTitle: nil, parentId: nil, seriesId: nil,
                   seasonNumber: nil, episodeNumber: nil,
                   posterPath: nil, backdropPath: nil,
                   positionSeconds: 100, durationSeconds: 1000,
                   lastPlayed: 1)
    }

    // MARK: - 存取

    func testRoundTrip() throws {
        var snapshot = HomeSnapshot()
        snapshot.libraries = [lib("a"), lib("b")]
        snapshot.records = [record("r1")]
        snapshot.favorites = [item("f1")]
        snapshot.sections = [CachedHomeSection(libraryId: "a",
                                               items: [item("i1"), item("i2")],
                                               total: 42)]

        HomeDiskCache.save(snapshot, to: fileURL)
        let loaded = HomeDiskCache.load(from: fileURL)

        XCTAssertNotNil(loaded)
        XCTAssertEqual(loaded?.libraries.map(\.id), ["a", "b"])
        XCTAssertEqual(loaded?.records.map(\.itemId), ["r1"])
        XCTAssertEqual(loaded?.favorites.map(\.id), ["f1"])
        XCTAssertEqual(loaded?.sections.count, 1)
        XCTAssertEqual(loaded?.sections.first?.libraryId, "a")
        XCTAssertEqual(loaded?.sections.first?.items.map(\.id), ["i1", "i2"])
        XCTAssertEqual(loaded?.sections.first?.total, 42)
    }

    func testMissingFileIsNil() {
        XCTAssertNil(HomeDiskCache.load(from: fileURL))
    }

    func testCorruptFileIsNil() throws {
        try Data("这不是 JSON".utf8).write(to: fileURL)
        XCTAssertNil(HomeDiskCache.load(from: fileURL))
    }

    func testUnknownVersionIsNil() throws {
        // 版本不对 = 结构可能变了，一律当没有缓存。
        var snapshot = HomeSnapshot()
        snapshot.libraries = [lib("a")]
        let data = try JSONEncoder().encode(snapshot)
        var object = try JSONSerialization.jsonObject(with: data)
        var dict = object as! [String: Any]
        dict["version"] = 99
        let rewritten = try JSONSerialization.data(withJSONObject: dict)
        try rewritten.write(to: fileURL)

        XCTAssertNil(HomeDiskCache.load(from: fileURL))
    }

    // MARK: - 合并（刷新失败保留旧值）

    func testMergingNilKeepsOldValue() {
        var old = HomeSnapshot()
        old.libraries = [lib("old")]
        old.records = [record("old-record")]
        old.favorites = [item("old-fav")]
        old.sections = [CachedHomeSection(libraryId: "old", items: [item("i")],
                                          total: 1)]

        // 库读失败、记录和收藏读成功：库保留旧值，其余覆盖。
        let merged = HomeDiskCache.merging(old, libraries: nil,
                                           records: [record("new")],
                                           favorites: [],
                                           sections: nil)

        XCTAssertEqual(merged.libraries.map(\.id), ["old"])
        XCTAssertEqual(merged.records.map(\.itemId), ["new"])
        XCTAssertEqual(merged.favorites, [])          // 空数组 = 真的没有收藏，如实覆盖
        XCTAssertEqual(merged.sections.count, 1)      // 没传 = 保留旧 sections
    }

    func testMergingEmptyArrayOverwrites() {
        var old = HomeSnapshot()
        old.records = [record("stale")]

        // 「真的没有记录了」也要落盘：空数组必须覆盖，不能一直留着陈旧的。
        let merged = HomeDiskCache.merging(old, libraries: nil, records: [],
                                           favorites: nil, sections: nil)
        XCTAssertEqual(merged.records, [])
    }

    func testMergingSectionsOnlyKeepsRest() {
        var old = HomeSnapshot()
        old.libraries = [lib("a")]
        old.records = [record("r")]

        let cached = [CachedHomeSection(libraryId: "a", items: [item("i1")],
                                        total: 9)]
        let merged = HomeDiskCache.merging(old, libraries: nil, records: nil,
                                           favorites: nil, sections: cached)

        XCTAssertEqual(merged.libraries.map(\.id), ["a"])
        XCTAssertEqual(merged.records.map(\.itemId), ["r"])
        XCTAssertEqual(merged.sections.first?.total, 9)
    }

    func testMergingUpdatesSavedAt() {
        let old = HomeSnapshot()
        let merged = HomeDiskCache.merging(old, libraries: [lib("a")],
                                           records: nil, favorites: nil,
                                           sections: nil)
        XCTAssertGreaterThan(merged.savedAt, old.savedAt)
    }

    // MARK: - sections 合并（单源范围不顶掉别的源）

    private func section(_ libraryId: String, items: [MediaItem],
                         total: Int) -> LibrarySection {
        LibrarySection(library: lib(libraryId), title: libraryId,
                       items: items, total: total)
    }

    func testMergedSectionsKeepsOtherSources() {
        let existing = [CachedHomeSection(libraryId: "srcA-lib1",
                                          items: [item("old")], total: 5)]
        // 这一轮只铺了 srcB 的行（单源范围）：srcA 的缓存必须保留。
        let merged = HomeDiskCache.mergedSections(
            existing, incoming: [section("srcB-lib1", items: [item("new")], total: 2)],
            liveIds: ["srcA-lib1", "srcB-lib1"])

        XCTAssertEqual(Set(merged.map(\.libraryId)), ["srcA-lib1", "srcB-lib1"])
        XCTAssertEqual(merged.first { $0.libraryId == "srcA-lib1" }?.total, 5)
        XCTAssertEqual(merged.first { $0.libraryId == "srcB-lib1" }?.items.map(\.id), ["new"])
    }

    func testMergedSectionsReplacesSameIdAndPrunesGone() {
        let existing = [CachedHomeSection(libraryId: "a", items: [item("stale")],
                                          total: 9),
                        CachedHomeSection(libraryId: "gone", items: [item("x")],
                                          total: 1)]
        // 同 id 覆盖；liveIds 里没有的（库已删）清掉。
        let merged = HomeDiskCache.mergedSections(
            existing, incoming: [section("a", items: [item("fresh")], total: 3)],
            liveIds: ["a"])

        XCTAssertEqual(merged.map(\.libraryId), ["a"])
        XCTAssertEqual(merged.first?.items.map(\.id), ["fresh"])
        XCTAssertEqual(merged.first?.total, 3)
    }
}
