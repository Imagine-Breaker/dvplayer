import CoreGraphics
import Foundation

/// mpv `chapter-list` 里的一章：`index` 是 0 基章号（和 `set_property chapter`
/// 的参数同一个数），`startSeconds` 是该章起点（秒，和 `time-pos` 同一时间基）。
struct ChapterMark: Identifiable, Equatable {
    let index: Int
    let title: String
    let startSeconds: Double

    var id: Int { index }
}

/// 章节快照派生与进度条刻度命中 / 抽稀的纯函数。
/// PlayerView 的进度条和单元测试共用；无状态、不碰 mpv。
enum Chapters {
    /// 手势总移动小于这个点数算点按（区别于拖动）。
    static let tapMovementThreshold: Double = 5

    /// 点击命中半径（点）：离刻度不超过这个距离算点中该章。
    static let tickHitRadius: Double = 6

    /// 刻度之间的最小间距（点）：章节密集时抽稀，别糊成一条线。
    static let minTickSpacing: Double = 3

    /// 起点为 0 的章视为片子开头，不画刻度（进度条左缘就是起点）。
    static let zeroStartSeconds: Double = 0.05

    /// 解析 mpv `chapter-list` 的返回值（`[{title, time}, ...]` 的 JSON 数组）。
    /// 无章节 / 数据不对就返回空，调用方按「无刻度」降级，不报错。
    static func parse(_ data: Any?) -> [ChapterMark] {
        guard let list = data as? [Any] else { return [] }

        var marks: [ChapterMark] = []
        marks.reserveCapacity(list.count)
        for (position, item) in list.enumerated() {
            guard let entry = item as? [String: Any],
                  let raw = entry["time"] else { continue }

            // time 常规是 DOUBLE；个别路径给整数，都认。
            let seconds: Double
            if let value = raw as? Double {
                seconds = value
            } else if let value = raw as? Int64 {
                seconds = Double(value)
            } else if let value = raw as? NSNumber {
                seconds = value.doubleValue
            } else {
                continue
            }
            guard seconds >= 0 else { continue }

            // index 取数组位置（mpv 的章号）：坏条目跳过也不影响后面章的编号。
            marks.append(ChapterMark(index: position,
                                     title: entry["title"] as? String ?? "",
                                     startSeconds: seconds))
        }
        return marks
    }

    /// 要画的刻度：去掉起点为 0 的章、越界的章，密集时抽稀
    /// （离上一条不足 `minTickSpacing` 的不画）。
    static func drawable(chapters: [ChapterMark], total: Double, width: Double) -> [ChapterMark] {
        guard !chapters.isEmpty, total > 0, width > 0 else { return [] }

        var drawn: [ChapterMark] = []
        var lastX = -Double.greatestFiniteMagnitude
        for chapter in chapters {
            guard chapter.startSeconds > zeroStartSeconds else { continue }

            let x = width * chapter.startSeconds / total
            guard x >= 0, x <= width else { continue }
            guard x - lastX >= minTickSpacing else { continue }

            lastX = x
            drawn.append(chapter)
        }
        return drawn
    }

    /// 悬停提示文本：标题（非空时）或「第 N 章」，加该章的时间区间
    /// （起点–终点；终点是下一章的起点，最后一章取总片长）。
    /// 片长未知又没有下一章时只给起点。时间格式化由调用方传入
    /// （和进度条时间文本同口径，双端一致）。
    static func hoverText(_ chapter: ChapterMark, chapters: [ChapterMark],
                          total: Double, formatTime: (Double) -> String) -> String {
        // 终点 = min(下一章起点, 已知片长)；都没有就只剩起点。
        var end: Double?
        for other in chapters where other.index > chapter.index {
            if let current = end {
                end = min(current, other.startSeconds)
            } else {
                end = other.startSeconds
            }
        }
        if total > 0 {
            end = end.map { min($0, total) } ?? total
        }

        let title = chapter.title.trimmingCharacters(in: .whitespaces)
        let label = title.isEmpty ? "第 \(chapter.index + 1) 章" : title
        let range: String
        if let end, end > chapter.startSeconds {
            range = "\(formatTime(chapter.startSeconds))–\(formatTime(end))"
        } else {
            range = formatTime(chapter.startSeconds)
        }
        return "\(label) · \(range)"
    }

    /// 点击进度条上的 x（宽 width 点、总长 total 秒）命中的章：
    /// 最近的刻度都不超过 `tickHitRadius` 才返回，多条挨着时取最近的；
    /// 否则返回 nil（按普通点击 seek 处理）。返回 mpv 章号。
    static func hitIndex(chapters: [ChapterMark], total: Double,
                         x: Double, width: Double) -> Int? {
        guard !chapters.isEmpty, total > 0, width > 0 else { return nil }

        var best: Int?
        var bestDistance = tickHitRadius
        for chapter in chapters {
            let tick = width * chapter.startSeconds / total
            let distance = abs(x - tick)
            if distance <= bestDistance {
                best = chapter.index
                bestDistance = distance
            }
        }
        return best
    }

    /// 进度条手势收尾判定：总移动小于点按阈值才算点按（拖动不受影响）。
    static func isTap(start: CGPoint, end: CGPoint) -> Bool {
        hypot(Double(end.x - start.x), Double(end.y - start.y)) < tapMovementThreshold
    }
}