import XCTest

@testable import DvCore
@testable import DvPlayer

/// 首页「计算属性链」缓存（HomeDataCache）的失效判据。
///
/// 首页以前每次 body 求值都把整条链重跑一遍（继续观看过滤排序 + 库分组 /
/// 别名 + 分区投影），滚动期 LazyVStack 物化一行就重算一次，主线程被反复
/// 重估吃满。现在按输入快照缓存。这里钉两件事：
/// - 任何依赖输入（records / libraries / scope / 首页库配置 / sections）
///   变化都必须重算，且结果与原计算属性语义一致；
/// - 输入不变时重复求值不得重算（否则等于没修）。
final class HomeDataCacheTests: XCTestCase {

    private func lib(_ id: String, _ title: String = "", sourceId: String = "src") -> MediaLibrary {
        MediaLibrary(id: id, title: title.isEmpty ? id : title, sourceId: sourceId,
                     posterPath: nil, category: "movie")
    }

    private func record(_ itemId: String, sourceId: String = "src",
                        position: Int = 100, duration: Int = 1000,
                        lastPlayed: Int? = 1) -> PlayRecord {
        PlayRecord(itemId: itemId, title: itemId, sourceId: sourceId,
                   seriesTitle: nil, parentId: nil, seriesId: nil,
                   seasonNumber: nil, episodeNumber: nil,
                   posterPath: nil, backdropPath: nil,
                   positionSeconds: position, durationSeconds: duration,
                   lastPlayed: lastPlayed)
    }

    private func section(_ library: MediaLibrary, items: [MediaItem] = [],
                         total: Int = 0) -> LibrarySection {
        LibrarySection(library: library, title: library.title,
                       items: items, total: total)
    }

    // MARK: - 失效判据

    func testFirstRefreshComputes() {
        let cache = HomeDataCache()
        cache.refresh(records: [record("r1")], libraries: [lib("a")],
                      scope: "src", homeLibraries: [:], sections: [])
        XCTAssertEqual(cache.revisions, 1)
        XCTAssertEqual(cache.continueRecords.map(\.itemId), ["r1"])
        XCTAssertEqual(cache.rawLibraries.map(\.id), ["a"])
    }

    func testIdenticalInputsDoNotRecompute() {
        let cache = HomeDataCache()
        let libs = [lib("a"), lib("b")]
        let records = [record("r1")]
        let sections = [section(lib("a"))]
        cache_refresh(cache, records, libs: libs, scope: "src", sections: sections)
        XCTAssertEqual(cache.revisions, 1)
        // 内容相同的新数组实例：值相等就该跳过重算。
        cache_refresh(cache, Array(records), libs: Array(libs), scope: "src",
                      sections: Array(sections))
        XCTAssertEqual(cache.revisions, 1)
    }

    func testRecordsChangeRecomputes() {
        let cache = HomeDataCache()
        cache_refresh(cache, [record("r1", lastPlayed: 1)], libs: [lib("a")],
                      scope: "src", sections: [])
        cache_refresh(cache, [record("r1", lastPlayed: 2)], libs: [lib("a")],
                      scope: "src", sections: [])
        XCTAssertEqual(cache.revisions, 2)
        XCTAssertEqual(cache.continueRecords.map(\.itemId), ["r1"])
    }

    func testLibrariesChangeRecomputes() {
        let cache = HomeDataCache()
        cache_refresh(cache, [], libs: [lib("a")], scope: "src", sections: [])
        cache_refresh(cache, [], libs: [lib("a"), lib("b")], scope: "src", sections: [])
        XCTAssertEqual(cache.revisions, 2)
        XCTAssertEqual(cache.rawLibraries.map(\.id), ["a", "b"])
    }

    func testScopeChangeRecomputesAndFilters() {
        let cache = HomeDataCache()
        let libs = [lib("a", sourceId: "src"), lib("b", sourceId: "other")]
        let records = [record("r1", sourceId: "src"), record("r2", sourceId: "other")]

        cache_refresh(cache, records, libs: libs, scope: "src", sections: [])
        XCTAssertEqual(cache.revisions, 1)
        XCTAssertEqual(cache.rawLibraries.map(\.id), ["a"])
        XCTAssertEqual(cache.continueRecords.map(\.itemId), ["r1"])

        // 切「全部源」：库和观看记录都跨源聚合（§6.3，与 Windows 一致）。
        cache_refresh(cache, records, libs: libs, scope: AppState.scopeAll, sections: [])
        XCTAssertEqual(cache.revisions, 2)
        XCTAssertEqual(cache.rawLibraries.map(\.id), ["a", "b"])
        XCTAssertEqual(Set(cache.continueRecords.map(\.itemId)), Set(["r1", "r2"]))
    }

    func testConfigChangeRecomputesAliasAndHidden() {
        let cache = HomeDataCache()
        let libs = [lib("a", "电影"), lib("b", "番剧")]
        let sections = [section(libs[0]), section(libs[1])]

        cache_refresh(cache, [], libs: libs, scope: "src", sections: sections)
        XCTAssertEqual(cache.visibleLibraries.map(\.title), ["电影", "番剧"])

        // 面板里改配置：别名立即生效，隐藏的库从可见清单和分区投影里消失。
        let config = ["src": [HomeLibraryEntry(id: "a", alias: "我的电影"),
                              HomeLibraryEntry(id: "b", hidden: true)]]
        cache_refresh(cache, [], libs: libs, scope: "src",
                      homeLibraries: config, sections: sections)
        XCTAssertEqual(cache.revisions, 2)
        XCTAssertEqual(cache.visibleLibraries.map(\.id), ["a"])
        XCTAssertEqual(cache.visibleLibraries.first?.title, "我的电影")
        XCTAssertEqual(cache.renderedSections.map(\.id), ["a"])
    }

    func testSectionsChangeRecomputesProjection() {
        let cache = HomeDataCache()
        let a = lib("a", "电影")

        cache_refresh(cache, [], libs: [a], scope: "src",
                      sections: [section(lib("a"), total: 3)])
        XCTAssertEqual(cache.renderedSections.first?.total, 3)

        // sections 重拉（条目 / total 变化）：投影必须跟上，别名标题不丢。
        let config = ["src": [HomeLibraryEntry(id: "a", alias: "电影库")]]
        cache_refresh(cache, [], libs: [lib("a")], scope: "src",
                      homeLibraries: config,
                      sections: [section(lib("a"), items: [
                          MediaItem(id: "m1", title: "条目", kind: "movie", sourceId: "src"),
                      ], total: 9)])
        XCTAssertEqual(cache.revisions, 2)
        XCTAssertEqual(cache.renderedSections.first?.title, "电影库")
        XCTAssertEqual(cache.renderedSections.first?.total, 9)
        XCTAssertEqual(cache.renderedSections.first?.items.map(\.id), ["m1"])
    }

    func testDuplicatedIdsTracksSameTitleLibraries() {
        let cache = HomeDataCache()
        let libs = [lib("a", "电影"), lib("b", "电影"), lib("c", "独特")]
        cache_refresh(cache, [], libs: libs, scope: "src", sections: [])
        XCTAssertEqual(cache.duplicatedLibraryIds, ["a", "b"])
    }

    // MARK: - 继续观看语义（与原计算属性一致）

    func testContinueWatchingFiltersAndSorts() {
        let cache = HomeDataCache()
        let records = [
            record("r1", position: 100, duration: 1000, lastPlayed: 3),   // 留着
            record("r2", position: 990, duration: 1000, lastPlayed: 9),   // ≥98% 视为看完
            record("r3", position: 0, duration: 0, lastPlayed: nil),      // 无时长也留
            record("r4", sourceId: "other", lastPlayed: 5),               // 非当前源
            record("r5", lastPlayed: 50),                                 // 最新
        ]
        cache_refresh(cache, records, libs: [lib("a")], scope: "src", sections: [])

        // 按 lastPlayed 降序；nil 当 0 垫底；看完的和别源的滤掉。
        XCTAssertEqual(cache.continueRecords.map(\.itemId), ["r5", "r1", "r3"])
    }

    func testContinueWatchingCapsAtTwenty() {
        let cache = HomeDataCache()
        var records: [PlayRecord] = []
        for i in 0..<25 {
            records.append(record("bulk\(i)", lastPlayed: i))
        }
        cache_refresh(cache, records, libs: [lib("a")], scope: "src", sections: [])

        let ids = cache.continueRecords.map(\.itemId)
        XCTAssertEqual(ids.count, 20)
        XCTAssertEqual(ids.first, "bulk24")
        XCTAssertEqual(ids.last, "bulk5")
    }

    // MARK: - 辅助

    private func cache_refresh(_ cache: HomeDataCache, _ records: [PlayRecord],
                               libs: [MediaLibrary], scope: String,
                               homeLibraries: [String: [HomeLibraryEntry]] = [:],
                               sections: [LibrarySection]) {
        cache.refresh(records: records, libraries: libs, scope: scope,
                      homeLibraries: homeLibraries, sections: sections)
    }
}