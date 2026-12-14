import XCTest
import DvCore
@testable import DvPlayer

/// 覆盖层的纯函数口径：插值（夹零 / 封顶 / 倍速）与内容矩形（黑边映射）。
/// 与 Android `DanmakuAssTest` 的插值断言同一套数。
final class DanmakuOverlayTests: XCTestCase {

    func testElapsedClampsZeroWhenFrameOlderThanAnchor() {
        // 位置刚更新、帧时钟还没跟上：夹 0，不许往前跳。
        XCTAssertEqual(DanmakuInterpolation.elapsedMs(anchorMs: 1000, frameMs: 999.5,
                                                      speed: 1), 0)
        XCTAssertEqual(DanmakuInterpolation.elapsedMs(anchorMs: 1000, frameMs: 1000,
                                                      speed: 1), 0)
    }

    func testElapsedNormalExtrapolation() {
        XCTAssertEqual(DanmakuInterpolation.elapsedMs(anchorMs: 1000, frameMs: 1200,
                                                      speed: 1), 200, accuracy: 0.001)
    }

    func testElapsedCapsAtAnchorStaleness() {
        // 锚点过期（暂停恢复 / 回调断流）：封顶 400ms，不飞走。
        XCTAssertEqual(DanmakuInterpolation.elapsedMs(anchorMs: 1000, frameMs: 6000,
                                                      speed: 1), 400, accuracy: 0.001)
    }

    func testElapsedScalesWithSpeed() {
        // 倍速播放：外推按倍速放大，跟住真实时钟。
        XCTAssertEqual(DanmakuInterpolation.elapsedMs(anchorMs: 1000, frameMs: 1200,
                                                      speed: 2), 400, accuracy: 0.001)
        XCTAssertEqual(DanmakuInterpolation.elapsedMs(anchorMs: 1000, frameMs: 1200,
                                                      speed: 0.5), 100, accuracy: 0.001)
        // 倍速也吃封顶：先夹 400 再乘倍速。
        XCTAssertEqual(DanmakuInterpolation.elapsedMs(anchorMs: 1000, frameMs: 6000,
                                                      speed: 2), 800, accuracy: 0.001)
        // 离谱倍速夹进 0.1–4。
        XCTAssertEqual(DanmakuInterpolation.elapsedMs(anchorMs: 1000, frameMs: 1100,
                                                      speed: 100), 400, accuracy: 0.001)
        XCTAssertEqual(DanmakuInterpolation.elapsedMs(anchorMs: 1000, frameMs: 1100,
                                                      speed: 0), 10, accuracy: 0.001)
    }

    func testContentRectFitLetterboxes() {
        // 4:3 窗口放 16:9：左右铺满，上下留黑边。
        let rect = danmakuContentRect(boxWidth: 1440, boxHeight: 1080,
                                      aspect: .fit, videoAspect: 16.0 / 9.0)
        XCTAssertEqual(rect.width, 1440, accuracy: 0.001)
        XCTAssertEqual(rect.height, 810, accuracy: 0.01)
        XCTAssertEqual(rect.offsetX, 0, accuracy: 0.001)
        XCTAssertEqual(rect.offsetY, 135, accuracy: 0.01)

        // 16:9 窗口放 4:3：上下铺满，左右留黑边。
        let tall = danmakuContentRect(boxWidth: 1920, boxHeight: 1080,
                                      aspect: .fit, videoAspect: 4.0 / 3.0)
        XCTAssertEqual(tall.width, 1440, accuracy: 0.01)
        XCTAssertEqual(tall.height, 1080, accuracy: 0.001)
        XCTAssertEqual(tall.offsetX, 240, accuracy: 0.01)
        XCTAssertEqual(tall.offsetY, 0, accuracy: 0.001)
    }

    func testContentRectFillCrops() {
        // 填充（panscan）：内容矩形是不裁切时的完整尺寸，居中后超出窗口。
        let rect = danmakuContentRect(boxWidth: 1440, boxHeight: 1080,
                                      aspect: .fill, videoAspect: 16.0 / 9.0)
        // 16:9 视频放进 4:3 窗口：按高度铺满，宽度超出。
        XCTAssertEqual(rect.height, 1080, accuracy: 0.001)
        XCTAssertEqual(rect.width, 1080 * 16.0 / 9.0, accuracy: 0.01)
        XCTAssertLessThan(rect.offsetX, 0)
        XCTAssertEqual(rect.offsetY, 0, accuracy: 0.001)
    }

    func testContentRectStretchAndForcedRatios() {
        let stretch = danmakuContentRect(boxWidth: 1440, boxHeight: 1080,
                                         aspect: .stretch, videoAspect: 16.0 / 9.0)
        XCTAssertEqual(stretch.width, 1440, accuracy: 0.001)
        XCTAssertEqual(stretch.height, 1080, accuracy: 0.001)

        let ratio = danmakuContentRect(boxWidth: 1440, boxHeight: 1080,
                                       aspect: .ratio4x3, videoAspect: 16.0 / 9.0)
        // 强制 4:3 不看视频本身比例。
        XCTAssertEqual(ratio.width, 1440, accuracy: 0.001)
        XCTAssertEqual(ratio.height, 1080, accuracy: 0.001)

        // 视频比例未知时退回 16:9。
        let unknown = danmakuContentRect(boxWidth: 1440, boxHeight: 1080,
                                         aspect: .fit, videoAspect: 0)
        XCTAssertEqual(unknown.height, 810, accuracy: 0.01)
    }

    func testContentRectDegenerateBox() {
        let rect = danmakuContentRect(boxWidth: 0, boxHeight: 0,
                                      aspect: .fit, videoAspect: 16.0 / 9.0)
        XCTAssertEqual(rect.width, 0)
        XCTAssertEqual(rect.height, 0)
    }

    func testPositionSampleDefaults() {
        let sample = DanmakuPositionSample()
        XCTAssertEqual(sample.position, 0)
        XCTAssertEqual(sample.stampedAtMs, 0)
        XCTAssertFalse(sample.paused)
        XCTAssertEqual(sample.speed, 1)
    }
}