import XCTest
@testable import DvPlayer

/// 详情页上溯判定与缓存键（DetailPage.seriesResolution / DetailPage.cacheKeys）。
///
/// 「继续观看」的记录只带季 id，详情页要上溯到整部剧并默认选中那一季；
/// 上溯后缓存按剧 id 和入口季 id 各写一份，重进直接命中终态，
/// 失效（收藏 / 标记看过 / 播放关窗）两处键一起 drop。
final class DetailSeriesResolveTests: XCTestCase {

    // MARK: 上溯判定（season -> series）

    func testSeasonUptracesToSeriesParentAndKeepsItsOwnSeason() {
        // 「继续观看」季记录：父级就是剧，上溯后默认选中原来那一季。
        let target = DetailPage.seriesResolution(kind: "season", detailId: "s:42",
                                                 parentId: "s:41", requestedId: "s:42",
                                                 parentKind: "series", parentParentId: nil)
        XCTAssertEqual(target?.seriesId, "s:41")
        XCTAssertEqual(target?.seasonId, "s:42")
    }

    func testSeasonUptracesToTvAndFolderParents() {
        // 父级是 tv / folder 也认：和 resolveSeries 的层级表同口径。
        for parentKind in ["tv", "folder"] {
            let target = DetailPage.seriesResolution(kind: "Season", detailId: "s:42",
                                                     parentId: "s:41", requestedId: "s:42",
                                                     parentKind: parentKind, parentParentId: nil)
            XCTAssertEqual(target?.seriesId, "s:41", "parentKind=\(parentKind)")
            XCTAssertEqual(target?.seasonId, "s:42", "parentKind=\(parentKind)")
        }
    }

    func testEpisodeUptracesTwoLevelsThroughSeason() {
        // 单集记录：父级是季，再上一层才是剧；seasonId 是单集所在的那一季。
        let target = DetailPage.seriesResolution(kind: "episode", detailId: "e:59",
                                                 parentId: "s:42", requestedId: "e:59",
                                                 parentKind: "season", parentParentId: "s:41")
        XCTAssertEqual(target?.seriesId, "s:41")
        XCTAssertEqual(target?.seasonId, "s:42")
    }

    func testEpisodeUnderSeriesHasNoSeason() {
        // 单集直接挂剧（没有季中间层）：上溯后没有默认季。
        let target = DetailPage.seriesResolution(kind: "episode", detailId: "e:59",
                                                 parentId: "s:41", requestedId: "e:59",
                                                 parentKind: "series", parentParentId: nil)
        XCTAssertEqual(target?.seriesId, "s:41")
        XCTAssertNil(target?.seasonId)
    }

    func testNoUpttraceForKindsOutsideSeasonEpisode() {
        // 本来就是剧 / 电影 / 目录：不用再上溯。
        for kind in ["series", "movie", "folder", "tv"] {
            let target = DetailPage.seriesResolution(kind: kind, detailId: "s:41",
                                                     parentId: "lib:1", requestedId: "s:41",
                                                     parentKind: "folder", parentParentId: nil)
            XCTAssertNil(target, "kind=\(kind)")
        }
    }

    func testNoUpttraceWithoutUsableParent() {
        // 没有父级 / 父级就是自己：不上溯。
        XCTAssertNil(DetailPage.seriesResolution(kind: "season", detailId: "s:42",
                                                 parentId: nil, requestedId: "s:42",
                                                 parentKind: "series", parentParentId: nil))
        XCTAssertNil(DetailPage.seriesResolution(kind: "season", detailId: "s:42",
                                                 parentId: "", requestedId: "s:42",
                                                 parentKind: "series", parentParentId: nil))
        XCTAssertNil(DetailPage.seriesResolution(kind: "season", detailId: "s:42",
                                                 parentId: "s:42", requestedId: "s:42",
                                                 parentKind: "series", parentParentId: nil))
    }

    func testNoUpttraceWhenParentLookupFails() {
        // 父级查不到（parentKind 为 nil）：这趟不上溯，下次进入再试。
        XCTAssertNil(DetailPage.seriesResolution(kind: "season", detailId: "s:42",
                                                 parentId: "s:41", requestedId: "s:42",
                                                 parentKind: nil, parentParentId: nil))
    }

    func testNoUpttraceWhenParentIsNotSeriesHierarchy() {
        // 父级不在剧集层级（比如挂在一个普通目录条目下）：不上溯。
        XCTAssertNil(DetailPage.seriesResolution(kind: "season", detailId: "s:42",
                                                 parentId: "x:1", requestedId: "s:42",
                                                 parentKind: "movie", parentParentId: "x:0"))
        // 单集的父级是季、但季的父级查不到：不上溯。
        XCTAssertNil(DetailPage.seriesResolution(kind: "episode", detailId: "e:59",
                                                 parentId: "s:42", requestedId: "e:59",
                                                 parentKind: "season", parentParentId: nil))
        XCTAssertNil(DetailPage.seriesResolution(kind: "episode", detailId: "e:59",
                                                 parentId: "s:42", requestedId: "e:59",
                                                 parentKind: "season", parentParentId: ""))
    }

    func testUpttraceIgnoresKindCase() {
        // 服务器的 kind 大小写不保证：判定前统一转小写。
        let target = DetailPage.seriesResolution(kind: "SEASON", detailId: "s:42",
                                                 parentId: "s:41", requestedId: "s:42",
                                                 parentKind: "Series", parentParentId: nil)
        XCTAssertEqual(target?.seriesId, "s:41")
        XCTAssertEqual(target?.seasonId, "s:42")
    }

    // MARK: 缓存键（上溯后入口 id 与剧 id 各一份）

    func testCacheKeysWithoutUpttraceIsEntryIdOnly() {
        // 没上溯（resolvedId 为 nil）：只有入口 id 一个键。
        XCTAssertEqual(DetailPage.cacheKeys(itemId: "s:41", resolvedId: nil), ["s:41"])
    }

    func testCacheKeysAfterUpttraceCoversSeriesAndEntry() {
        // 上溯后：剧 id（有效 id）与入口季 id 各一份，重进任一口径都命中。
        let keys = DetailPage.cacheKeys(itemId: "s:42", resolvedId: "s:41")
        XCTAssertEqual(Set(keys), ["s:41", "s:42"])
        XCTAssertEqual(keys.count, 2)
    }

    func testCacheKeysDedupesWhenResolvedIsEntry() {
        // resolvedId 与入口相同（防御口径）：不重复写两个键。
        XCTAssertEqual(DetailPage.cacheKeys(itemId: "s:41", resolvedId: "s:41"), ["s:41"])
    }
}