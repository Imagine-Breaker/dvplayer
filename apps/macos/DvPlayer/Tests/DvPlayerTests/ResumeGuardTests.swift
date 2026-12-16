import XCTest
@testable import DvPlayer

/// 续播起播点裁决与上报保护（与 Windows `PlaybackStart` 单测同构，覆盖同一组场景）：
/// 1. 开关关 + 显式续播入口 = 从记录位置起播；
/// 2. 开关开 = 行为不变（正常续播）；
/// 3. 从头看 = 仍从 0 播，关窗后旧位置不被小位置覆盖；
/// 4. 正常播放进度上报不受影响。
final class ResumeGuardTests: XCTestCase {

    // 场景一：开关关 + 显式续播入口（记录位置当下传起播点）= 从记录位置起播。
    func testExplicitResumeStartIgnoresSwitch() {
        XCTAssertEqual(ResumeGuard.resolveStart(serverPositionSeconds: 702, durationSeconds: 781,
                                                startSeconds: 702, resumeEnabled: false), 702)
        XCTAssertEqual(ResumeGuard.resolveStart(serverPositionSeconds: 62, durationSeconds: 133,
                                                startSeconds: 62, resumeEnabled: false), 62)
        // 开关开时显式续播同样从记录位置起（行为与开关无关）。
        XCTAssertEqual(ResumeGuard.resolveStart(serverPositionSeconds: 702, durationSeconds: 781,
                                                startSeconds: 702, resumeEnabled: true), 702)
        // 片尾守卫对显式续播点保留：记录停在片尾（>= 时长-1）从头放。
        XCTAssertEqual(ResumeGuard.resolveStart(serverPositionSeconds: 780, durationSeconds: 781,
                                                startSeconds: 780, resumeEnabled: false), 0)
        XCTAssertEqual(ResumeGuard.resolveStart(serverPositionSeconds: 779, durationSeconds: 781,
                                                startSeconds: 779, resumeEnabled: false), 779)
    }

    // 场景二：无显式起播点时照旧走「开关 + 5 秒阈值」，行为不变。
    func testSwitchOnKeepsGatedResumeBehaviour() {
        XCTAssertEqual(ResumeGuard.resolveStart(serverPositionSeconds: 702, durationSeconds: 781,
                                                startSeconds: nil, resumeEnabled: true), 702)
        XCTAssertEqual(ResumeGuard.resolveStart(serverPositionSeconds: 3, durationSeconds: 781,
                                                startSeconds: nil, resumeEnabled: true), 0)
        XCTAssertEqual(ResumeGuard.resolveStart(serverPositionSeconds: 702, durationSeconds: 781,
                                                startSeconds: nil, resumeEnabled: false), 0)
        // 片尾守卫照旧适用于兜底链。
        XCTAssertEqual(ResumeGuard.resolveStart(serverPositionSeconds: 780, durationSeconds: 781,
                                                startSeconds: nil, resumeEnabled: true), 0)
    }

    // 场景三（起播半）：「重头看」的 0 不被任何东西改写。
    func testWatchFromStartKeepsZero() {
        XCTAssertEqual(ResumeGuard.resolveStart(serverPositionSeconds: 702, durationSeconds: 781,
                                                startSeconds: 0, resumeEnabled: false), 0)
        XCTAssertEqual(ResumeGuard.resolveStart(serverPositionSeconds: 702, durationSeconds: 781,
                                                startSeconds: 0, resumeEnabled: true), 0)
    }

    // 场景三（回写半）+ 场景四：上报地板只增不减，正常进度上报不受影响。
    func testReportFloorOnlyGrows() {
        var floor = PlaybackReportFloor()

        // 场景四：正常播放（新条目、地板 0）进度上报不受影响。
        floor.reset(serverPositionSeconds: 0)
        XCTAssertEqual(floor.clamp(4), 4)
        XCTAssertEqual(floor.clamp(14), 14)
        XCTAssertEqual(floor.clamp(24), 24)

        // 场景三（回写半）：从头看 / 小位置播放后关窗，不把更大的已有续播点洗小。
        floor.reset(serverPositionSeconds: 702)
        XCTAssertEqual(floor.clamp(4), 702)
        XCTAssertEqual(floor.clamp(3), 702)
        // 走过地板之后照实上报（正常进度不受影响）。
        XCTAssertEqual(floor.clamp(750), 750)
        // 会话内回拉也不把地板拉低：只增不减。
        XCTAssertEqual(floor.clamp(100), 750)

        // 切集 = 新条目：地板重置为新集的服务端位置。
        floor.reset(serverPositionSeconds: 62)
        XCTAssertEqual(floor.clamp(5), 62)
    }
}