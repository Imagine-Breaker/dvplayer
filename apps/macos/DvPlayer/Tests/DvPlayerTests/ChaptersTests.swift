import CoreGraphics
import XCTest
@testable import DvPlayer

/// 章节快照派生与进度条刻度命中 / 抽稀（Windows `Chapters` 单测同构，覆盖同一组场景）：
/// 1. mpv chapter-list 的解析（正常 / 整数 time / 缺 title / 坏数据 / 空）；
/// 2. 刻度绘制清单：起点为 0 的首章不画、越界不画、密集抽稀；
/// 3. 点击命中：刻度附近取最近章、半径外不命中、无章节不命中；
/// 4. 点按 / 拖动的移动阈值判定；
/// 5. 悬停信息文本：标题 / 「第 N 章」+ 时间区间、片长未知只给起点。
final class ChaptersTests: XCTestCase {

    // MARK: - 解析

    func testParseStandardChapterList() {
        // 调查实证的形状：[{title, time}, ...]，time 是浮点秒。
        let data: [Any] = [
            ["title": "OP", "time": 0.0],
            ["title": "本文", "time": 9.0],
            ["title": "ED", "time": 27.0],
        ]
        let marks = Chapters.parse(data)
        XCTAssertEqual(marks.count, 3)
        XCTAssertEqual(marks.map(\.index), [0, 1, 2])
        XCTAssertEqual(marks.map(\.title), ["OP", "本文", "ED"])
        XCTAssertEqual(marks.map(\.startSeconds), [0.0, 9.0, 27.0])
    }

    func testParseAcceptsIntegerTime() {
        // 个别路径 time 给整数（Int64 / NSNumber），一样要认。
        let marks = Chapters.parse([
            ["title": "A", "time": Int64(5)],
            ["title": "B", "time": NSNumber(value: 10.5)],
        ])
        XCTAssertEqual(marks.count, 2)
        XCTAssertEqual(marks[0].startSeconds, 5.0)
        XCTAssertEqual(marks[1].startSeconds, 10.5)
    }

    func testParseMissingTitleFallsBackToEmpty() {
        let marks = Chapters.parse([["time": 3.0]])
        XCTAssertEqual(marks.count, 1)
        XCTAssertEqual(marks[0].title, "")
        XCTAssertEqual(marks[0].index, 0)
    }

    func testParseKeepsArrayPositionAsIndex() {
        // 坏条目（缺 time / 负 time）跳过，但后面章的编号仍是数组位置
        // （mpv 的章号 = set_property chapter 的参数，不能错位）。
        let marks = Chapters.parse([
            ["title": "A", "time": 0.0],
            ["title": "坏"],                      // 缺 time
            ["title": "B", "time": -1.0],         // 负 time
            ["title": "C", "time": 12.0],
        ])
        XCTAssertEqual(marks.count, 2)
        XCTAssertEqual(marks[0].index, 0)
        XCTAssertEqual(marks[1].index, 3)
        XCTAssertEqual(marks[1].startSeconds, 12.0)
    }

    func testParseEmptyAndBadInput() {
        // 无章节 = 空数组；nil / 非数组 / 元素不是对象都按无章节降级，不报错。
        XCTAssertEqual(Chapters.parse([] as [Any]), [])
        XCTAssertEqual(Chapters.parse(nil), [])
        XCTAssertEqual(Chapters.parse("junk"), [])
        XCTAssertEqual(Chapters.parse(42), [])
        XCTAssertEqual(Chapters.parse([1, "x", [:] as [String: Any]]), [])
    }

    // MARK: - 刻度绘制清单

    func testDrawableSkipsZeroStartChapter() {
        // 起点为 0 的首章不画刻度（进度条左缘就是起点），后面的章照画。
        let marks = [ChapterMark(index: 0, title: "OP", startSeconds: 0),
                     ChapterMark(index: 1, title: "本文", startSeconds: 9),
                     ChapterMark(index: 2, title: "ED", startSeconds: 27)]
        let drawn = Chapters.drawable(chapters: marks, total: 30, width: 300)
        XCTAssertEqual(drawn.map(\.index), [1, 2])
    }

    func testDrawableDropsOutOfRangeChapters() {
        let marks = [ChapterMark(index: 0, title: "早", startSeconds: -5),
                     ChapterMark(index: 1, title: "晚", startSeconds: 999)]
        XCTAssertEqual(Chapters.drawable(chapters: marks, total: 30, width: 300), [])
    }

    func testDrawableThinsDenseChapters() {
        // 300 点宽、30 秒：每 0.1 秒一章 = 每 1 点一章，远小于 3 点最小间距，
        // 抽稀后相邻刻度间距必须 >= 3 点。
        let marks = (0..<300).map {
            ChapterMark(index: $0, title: "c\($0)", startSeconds: Double($0) / 10)
        }
        let drawn = Chapters.drawable(chapters: marks, total: 30, width: 300)
        XCTAssertGreaterThan(drawn.count, 1)
        XCTAssertLessThan(drawn.count, marks.count)
        var last: Double?
        for chapter in drawn {
            let x = 300.0 * chapter.startSeconds / 30
            if let previous = last {
                XCTAssertGreaterThanOrEqual(x - previous, Chapters.minTickSpacing)
            }
            last = x
        }
    }

    func testDrawableEmptyWithoutDurationOrWidth() {
        let marks = [ChapterMark(index: 1, title: "x", startSeconds: 9)]
        XCTAssertEqual(Chapters.drawable(chapters: marks, total: 0, width: 300), [])
        XCTAssertEqual(Chapters.drawable(chapters: marks, total: 30, width: 0), [])
        XCTAssertEqual(Chapters.drawable(chapters: [], total: 30, width: 300), [])
    }

    // MARK: - 点击命中

    func testHitIndexFindsNearestTick() {
        // 300 点宽、30 秒：章起点 9s / 27s 落在 90 / 270 点。
        let marks = [ChapterMark(index: 0, title: "OP", startSeconds: 0),
                     ChapterMark(index: 1, title: "本文", startSeconds: 9),
                     ChapterMark(index: 2, title: "ED", startSeconds: 27)]
        XCTAssertEqual(Chapters.hitIndex(chapters: marks, total: 30, x: 92, width: 300), 1)
        XCTAssertEqual(Chapters.hitIndex(chapters: marks, total: 30, x: 268, width: 300), 2)
        // 起点为 0 的章也算命中目标（点最左边 = 回到开头）。
        XCTAssertEqual(Chapters.hitIndex(chapters: marks, total: 30, x: 2, width: 300), 0)
    }

    func testHitIndexPicksNearestAmongDense() {
        // 两条刻度挨着时取更近的那条。
        let marks = [ChapterMark(index: 0, title: "A", startSeconds: 10),
                     ChapterMark(index: 1, title: "B", startSeconds: 10.5)]
        // 300 点宽、30 秒：10s=100 点、10.5s=105 点；103 点离 B 更近。
        XCTAssertEqual(Chapters.hitIndex(chapters: marks, total: 30, x: 103, width: 300), 1)
        XCTAssertEqual(Chapters.hitIndex(chapters: marks, total: 30, x: 101, width: 300), 0)
    }

    func testHitIndexOutsideRadiusMisses() {
        let marks = [ChapterMark(index: 1, title: "本文", startSeconds: 9)]
        // 90 点处有刻度；半径 6 点外不命中（按普通点击 seek 处理）。
        XCTAssertNil(Chapters.hitIndex(chapters: marks, total: 30, x: 97, width: 300))
        XCTAssertNil(Chapters.hitIndex(chapters: marks, total: 30, x: 83, width: 300))
        // 半径内命中（边界值算命中）。
        XCTAssertEqual(Chapters.hitIndex(chapters: marks, total: 30,
                                         x: 90 + Chapters.tickHitRadius, width: 300), 1)
    }

    func testHitIndexEmptyChaptersMisses() {
        // 无章节视频：任何位置都不命中，交互与现状完全一致。
        XCTAssertNil(Chapters.hitIndex(chapters: [], total: 30, x: 90, width: 300))
        XCTAssertNil(Chapters.hitIndex(chapters: [], total: 0, x: 90, width: 300))
        XCTAssertNil(Chapters.hitIndex(chapters: [ChapterMark(index: 0, title: "a", startSeconds: 0)],
                                       total: 0, x: 90, width: 300))
    }

    // MARK: - 点按 / 拖动判定

    func testIsTapThreshold() {
        let start = CGPoint(x: 100, y: 9)
        // 阈值 5 点内算点按：拖动不受影响。
        XCTAssertTrue(Chapters.isTap(start: start, end: CGPoint(x: 103, y: 9)))
        XCTAssertTrue(Chapters.isTap(start: start, end: start))
        XCTAssertFalse(Chapters.isTap(start: start, end: CGPoint(x: 108, y: 9)))
        XCTAssertFalse(Chapters.isTap(start: start, end: CGPoint(x: 100, y: 30)))
    }

    // MARK: - 悬停信息文本

    private func sec(_ seconds: Double) -> String { String(Int(seconds)) }

    func testHoverTextShowsTitleAndChapterRange() {
        // 有标题：标题 + 起点–终点，终点是下一章起点。
        let marks = [ChapterMark(index: 0, title: "OP", startSeconds: 0),
                     ChapterMark(index: 1, title: "本文", startSeconds: 9),
                     ChapterMark(index: 2, title: "ED", startSeconds: 27)]
        XCTAssertEqual(Chapters.hoverText(marks[1], chapters: marks, total: 30,
                                          formatTime: sec), "本文 · 9–27")
    }

    func testHoverTextFallsBackToChapterNumberWithoutTitle() {
        // 无标题（缺 / 全空白）退回「第 N 章」，N = 章号 + 1。
        let marks = [ChapterMark(index: 0, title: "OP", startSeconds: 0),
                     ChapterMark(index: 1, title: "", startSeconds: 9),
                     ChapterMark(index: 2, title: "   ", startSeconds: 27)]
        XCTAssertEqual(Chapters.hoverText(marks[1], chapters: marks, total: 30,
                                          formatTime: sec), "第 2 章 · 9–27")
        // 最后一章没下一章：终点取总片长。
        XCTAssertEqual(Chapters.hoverText(marks[2], chapters: marks, total: 30,
                                          formatTime: sec), "第 3 章 · 27–30")
    }

    func testHoverTextTrimsTitle() {
        let marks = [ChapterMark(index: 0, title: "  OP  ", startSeconds: 0),
                     ChapterMark(index: 1, title: " 本文 ", startSeconds: 9)]
        XCTAssertEqual(Chapters.hoverText(marks[0], chapters: marks, total: 30,
                                          formatTime: sec), "OP · 0–9")
        XCTAssertEqual(Chapters.hoverText(marks[1], chapters: marks, total: 30,
                                          formatTime: sec), "本文 · 9–30")
    }

    func testHoverTextUnknownDurationShowsStartOnly() {
        // 片长未知（<=0）又是最后一章：只给起点，不编终点。
        let marks = [ChapterMark(index: 0, title: "A", startSeconds: 0),
                     ChapterMark(index: 1, title: "B", startSeconds: 12)]
        XCTAssertEqual(Chapters.hoverText(marks[1], chapters: marks, total: 0,
                                          formatTime: sec), "B · 12")
        // 有下一章时区间仍然成立（终点不依赖片长）。
        XCTAssertEqual(Chapters.hoverText(marks[0], chapters: marks, total: 0,
                                          formatTime: sec), "A · 0–12")
    }
}