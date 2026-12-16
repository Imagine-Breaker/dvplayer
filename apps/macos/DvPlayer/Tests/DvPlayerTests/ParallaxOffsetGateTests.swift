import XCTest
import Combine

@testable import DvPlayer

/// 视差偏移广播门控（`ParallaxOffsetGate` + `ScrollMetrics.update` 的门控行为）。
///
/// 背景：首页 hero 视差的滚动偏移经 PreferenceKey → `@Published` 每帧广播，
/// 横幅被不透明内容块盖住之后，视差子树仍每个 tick 被标脏重估——暖缓存压测里
/// 这是每帧图重估的最大一块（AG 更新占 busy 84%+）。门控在「已盖住」区间
/// （offset >= cutoff）停发偏移，滚回可见区间立刻恢复。
///
/// 本测试钉住两件事：
///  1. 纯函数判定表：只在「已发布值与新值都在盖住区」时跳过，其余一律广播，
///     边界值（== cutoff）算盖住，负偏移（顶部橡皮筋）永远广播；
///  2. `ScrollMetrics` 的实际广播行为：盖住后 offset 冻结、objectWillChange 不再
///     为偏移触发；滚回 cutoff 内恢复；content / viewport 度量不受门控影响；
///     cutoff 缺省（0）时完全保持旧行为。
final class ParallaxOffsetGateTests: XCTestCase {
    /// 测试用阈值：横幅高 500 + 内容块顶部间距 32 = 532。
    private let cutoff: CGFloat = 532

    // MARK: - 纯函数判定表

    func testDisabledWhenCutoffNonPositive() {
        // cutoff <= 0 表示不门控：未启用视差的页面保持旧行为，总是广播。
        XCTAssertTrue(ParallaxOffsetGate.shouldPublish(newOffset: 10_000, publishedOffset: 9_000, cutoff: 0))
        XCTAssertTrue(ParallaxOffsetGate.shouldPublish(newOffset: 10_000, publishedOffset: 9_000, cutoff: -1))
    }

    func testPublishesWhileBannerInRange() {
        // 两端都在 cutoff 内（横幅可见）：继续广播，视差保持跟踪。
        XCTAssertTrue(ParallaxOffsetGate.shouldPublish(newOffset: 100, publishedOffset: 60, cutoff: cutoff))
        XCTAssertTrue(ParallaxOffsetGate.shouldPublish(newOffset: 0, publishedOffset: 0, cutoff: cutoff))
    }

    func testPublishesWhenCrossingIntoCoveredRegion() {
        // 已发布值在 cutoff 内、新值 >= cutoff（刚越过边界）：必须广播这一次，
        // 让视差子树记下「刚好盖住」时的最后可见状态。
        XCTAssertTrue(ParallaxOffsetGate.shouldPublish(newOffset: 532, publishedOffset: 500, cutoff: cutoff))
        XCTAssertTrue(ParallaxOffsetGate.shouldPublish(newOffset: 600, publishedOffset: 520, cutoff: cutoff))
    }

    func testSkipsInsideCoveredRegion() {
        // 两端都在盖住区（>= cutoff）：横幅不可见，跳过广播。
        XCTAssertFalse(ParallaxOffsetGate.shouldPublish(newOffset: 600, publishedOffset: 540, cutoff: cutoff))
        XCTAssertFalse(ParallaxOffsetGate.shouldPublish(newOffset: 10_000, publishedOffset: 600, cutoff: cutoff))
        // 边界值算盖住：== cutoff 时横幅恰好被完全盖住。
        XCTAssertFalse(ParallaxOffsetGate.shouldPublish(newOffset: cutoff, publishedOffset: cutoff, cutoff: cutoff))
    }

    func testPublishesWhenScrollingBackIntoView() {
        // 已发布值在盖住区、新值滚回 cutoff 内（向上回滚）：立即恢复广播，
        // 偏移重新开始跟踪，横幅重新钉住。
        XCTAssertTrue(ParallaxOffsetGate.shouldPublish(newOffset: 531, publishedOffset: 600, cutoff: cutoff))
        XCTAssertTrue(ParallaxOffsetGate.shouldPublish(newOffset: 0, publishedOffset: 10_000, cutoff: cutoff))
    }

    func testNegativeOffsetsAlwaysPublish() {
        // 顶部橡皮筋 / 负偏移：永远不在盖住区，照常广播。
        XCTAssertTrue(ParallaxOffsetGate.shouldPublish(newOffset: -30, publishedOffset: 0, cutoff: cutoff))
        XCTAssertTrue(ParallaxOffsetGate.shouldPublish(newOffset: -10, publishedOffset: -40, cutoff: cutoff))
    }

    // MARK: - ScrollMetrics 广播行为

    /// 沿单程滚动序列喂 update，数 objectWillChange 触发次数，验证：
    /// 盖住前每 tick 广播、越界 tick 广播最后一次、盖住后冻结、回滚恢复。
    @MainActor
    func testScrollMetricsGatesOffsetPublication() {
        let metrics = ScrollMetrics()
        metrics.parallaxCutoff = cutoff
        var publications = 0
        let token = metrics.objectWillChange.sink { publications += 1 }

        // 向下连续滚（40px/tick，远大于 0.5px 阈值）：盖住前每 tick 都广播。
        for y in stride(from: 0, through: 520, by: 40) {
            metrics.update(offset: CGFloat(y), content: 4000, viewport: 800)
        }
        XCTAssertEqual(metrics.offset, 520)
        let beforeCover = publications

        // 首个越界 tick：仍广播一次，把「刚好盖住」的状态记下来。
        metrics.update(offset: 560, content: 4000, viewport: 800)
        XCTAssertEqual(metrics.offset, 560)
        XCTAssertEqual(publications, beforeCover + 1)

        // 横幅已盖住：偏移再变也不广播，offset 冻结在最后广播值。
        for y in stride(from: 600, through: 4000, by: 40) {
            metrics.update(offset: CGFloat(y), content: 4000, viewport: 800)
        }
        XCTAssertEqual(metrics.offset, 560)
        XCTAssertEqual(publications, beforeCover + 1)

        // 向上滚回 cutoff 内：广播立即恢复。
        metrics.update(offset: 520, content: 4000, viewport: 800)
        XCTAssertEqual(metrics.offset, 520)
        XCTAssertEqual(publications, beforeCover + 2)
        token.cancel()
    }

    @MainActor
    func testGatedOffsetStillUpdatesContentMetrics() {
        // 门控只影响 offset；content / viewport 度量照常更新
        // （自绘滚动条等依赖它们，不能跟着冻结）。
        let metrics = ScrollMetrics()
        metrics.parallaxCutoff = cutoff
        metrics.update(offset: 600, content: 4000, viewport: 800)
        XCTAssertEqual(metrics.offset, 600)  // 首更：已发布 0 < cutoff，照常广播
        metrics.update(offset: 700, content: 5000, viewport: 900)
        XCTAssertEqual(metrics.offset, 600)        // 两端都在盖住区：offset 门控
        XCTAssertEqual(metrics.contentHeight, 5000)
        XCTAssertEqual(metrics.viewportHeight, 900)
    }

    @MainActor
    func testDefaultCutoffKeepsLegacyBehavior() {
        // cutoff 缺省 0 = 不门控：其他页面（自绘滚动条的本地 metrics）行为不变。
        let metrics = ScrollMetrics()
        metrics.update(offset: 100, content: 1000, viewport: 800)
        metrics.update(offset: 200, content: 1000, viewport: 800)
        metrics.update(offset: 9000, content: 10_000, viewport: 800)
        XCTAssertEqual(metrics.offset, 9000)
    }
}