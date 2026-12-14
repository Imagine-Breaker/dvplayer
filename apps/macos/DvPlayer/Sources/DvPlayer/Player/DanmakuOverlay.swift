import SwiftUI
import QuartzCore
import DvCore

/// 单调墙钟（毫秒）：基于 mach 绝对时间，不受系统时间调整影响。
/// 弹幕插值的锚点都用它打点。
enum DanmakuClock {
    static func nowMs() -> Double { CACurrentMediaTime() * 1000 }
}

/// 一次位置采样：播放位置（秒）+ 采样那一刻的墙钟。
///
/// 覆盖层用锚点外推出更细的时间：mpv 的位置上报只有几 Hz，直接按上报值画
/// 会一跳一跳；锚点和位置必须同一次更新里落定（`PlayerSession` 在收到
/// 上报 / 暂停 / 倍速变化时重新采样），否则会出现「新位置 + 旧锚点」的帧，
/// 看着就是往前跳一帧再拽回来（卡顿加拖影）。
struct DanmakuPositionSample: Equatable, Sendable {
    /// 播放位置（秒）。
    var position: Double = 0
    /// 采样墙钟（`DanmakuClock.nowMs()`）。
    var stampedAtMs: Double = 0
    var paused: Bool = false
    var speed: Double = 1

    static func now(position: Double, paused: Bool, speed: Double) -> DanmakuPositionSample {
        DanmakuPositionSample(position: position, stampedAtMs: DanmakuClock.nowMs(),
                              paused: paused, speed: speed)
    }
}

/// 两次位置上报之间的插值。
enum DanmakuInterpolation {
    /// 插值时间（毫秒）。
    ///
    /// `anchorMs` 是位置被采样那一刻的墙钟；`frameMs` 是当前墙钟。
    /// 帧比锚点旧（刚换锚点的那一帧）夹成 0，宁可停一帧也不往前跳；
    /// 倍速播放时外推按 `speed` 放大，跟住真实时钟；`capMs` 封顶，
    /// 防锚点过期（暂停恢复 / 回调断流）后外推飞走。
    static func elapsedMs(anchorMs: Double, frameMs: Double, speed: Double,
                          capMs: Double = 400) -> Double {
        let elapsed = min(max(frameMs - anchorMs, 0), capMs)
        return elapsed * min(max(speed, 0.1), 4)
    }
}

/// 视频内容矩形（不含黑边），纯数值便于测试。
struct DanmakuContentRect: Equatable, Sendable {
    var width: Double
    var height: Double
    var offsetX: Double
    var offsetY: Double
}

/// mpv 按 `aspect` 在整窗里画内容：fit / 强制比例留黑边，fill（panscan）
/// 放大裁切，stretch 拉伸铺满。返回弹幕应该使用的矩形和相对窗口左上角的偏移。
/// 口径与 Android `danmakuContentRect` 一致。
func danmakuContentRect(boxWidth: Double, boxHeight: Double,
                        aspect: PlayerAspect, videoAspect: Double) -> DanmakuContentRect {
    guard boxWidth > 1, boxHeight > 1 else {
        return DanmakuContentRect(width: 0, height: 0, offsetX: 0, offsetY: 0)
    }
    let a: Double
    switch aspect {
        case .ratio16x9: a = 16.0 / 9.0
        case .ratio4x3: a = 4.0 / 3.0
        default: a = videoAspect > 0.1 ? videoAspect : 16.0 / 9.0
    }
    let boxAspect = boxWidth / boxHeight
    let w: Double
    let h: Double
    switch aspect {
        case .stretch:
            w = boxWidth
            h = boxHeight
        case .fill:
            // panscan 裁切填满：内容矩形是不裁切时的完整尺寸，可能超出窗口。
            if a > boxAspect {
                w = boxHeight * a
                h = boxHeight
            } else {
                w = boxWidth
                h = boxWidth / a
            }
        default:
            if a > boxAspect {
                w = boxWidth
                h = boxWidth / a
            } else {
                w = boxHeight * a
                h = boxHeight
            }
    }
    return DanmakuContentRect(width: w, height: h,
                              offsetX: (boxWidth - w) / 2, offsetY: (boxHeight - h) / 2)
}

/// 弹幕字形路径缓存：CoreText 把一串字转成 CGPath（文本坐标系：y 向上、
/// 基线在 y=0、笔从 x=0 起）。覆盖层每帧重画，同一句话反复转路径太浪费；
/// 字号跟着窗口尺寸连续变，按 0.25pt 取整做缓存键。
enum DanmakuGlyphs {
    private static let lock = NSLock()
    private static var fontCache: [String: CTFont] = [:]
    private static var pathCache: [String: CGPath] = [:]
    private static let cacheLimit = 2048

    static func font(name: String, size: Double) -> CTFont? {
        guard size > 1, size.isFinite else { return nil }
        let key = "\(name)|\(String(format: "%.2f", size))"
        lock.lock()
        defer { lock.unlock() }
        if let cached = fontCache[key] { return cached }
        let font = CTFontCreateWithName(name as CFString, CGFloat(size), nil)
        if fontCache.count >= cacheLimit { fontCache.removeAll(keepingCapacity: true) }
        fontCache[key] = font
        return font
    }

    /// 一串字的字形路径；空串返回 nil。
    static func path(_ text: String, font: CTFont, name: String, size: Double) -> CGPath? {
        guard !text.isEmpty else { return nil }
        let key = "\(name)|\(String(format: "%.2f", size))|\(text)"
        lock.lock()
        defer { lock.unlock() }
        if let cached = pathCache[key] { return cached }
        let made = build(text, font: font)
        if pathCache.count >= cacheLimit { pathCache.removeAll(keepingCapacity: true) }
        pathCache[key] = made
        return made
    }

    private static func build(_ text: String, font: CTFont) -> CGPath {
        let path = CGMutablePath()
        let attributed = NSAttributedString(string: text, attributes: [.font: font])
        let line = CTLineCreateWithAttributedString(attributed)
        guard let runs = CTLineGetGlyphRuns(line) as? [CTRun] else { return path }
        for run in runs {
            let count = CTRunGetGlyphCount(run)
            guard count > 0 else { continue }
            let stringRange = CTRunGetStringRange(run)
            let runOffset = CTLineGetOffsetForStringIndex(line, stringRange.location, nil)
            var glyphs = [CGGlyph](repeating: 0, count: count)
            var positions = [CGPoint](repeating: .zero, count: count)
            CTRunGetGlyphs(run, CFRange(location: 0, length: count), &glyphs)
            CTRunGetPositions(run, CFRange(location: 0, length: count), &positions)
            // 弹幕基本是 CJK，fallback 极少；统一用主字体取字形路径，
            // 字体里没有的字形 CTFontCreatePathForGlyph 会返回 nil，跳过即可。
            for i in 0..<count {
                let glyph = glyphs[i]
                guard let glyphPath = CTFontCreatePathForGlyph(font, glyph, nil) else {
                    continue
                }
                let transform = CGAffineTransform(translationX: runOffset + positions[i].x,
                                                  y: positions[i].y)
                path.addPath(glyphPath, transform: transform)
            }
        }
        return path
    }
}

/// 弹幕覆盖层：按 [DanmakuPlan] 在视频上层直接画，显示帧率刷新，
/// 两次位置上报之间按锚点外推（口径与 Android `DanmakuOverlay` 一致）。
///
/// 不再交给 libass 合成进视频帧：节奏跟显示刷新走，暂停 / seek / 倍速
/// 都不跳。只画在内容矩形里，超出部分裁掉（滚动弹幕从矩形外进出）。
struct DanmakuOverlayView: View {
    let plan: DanmakuPlan?
    let sample: DanmakuPositionSample
    let aspect: PlayerAspect
    let videoAspect: Double

    var body: some View {
        GeometryReader { geo in
            if let plan {
                let rect = danmakuContentRect(boxWidth: geo.size.width,
                                              boxHeight: geo.size.height,
                                              aspect: aspect, videoAspect: videoAspect)
                if rect.width > 1, rect.height > 1 {
                    TimelineView(.animation(paused: sample.paused)) { _ in
                        Canvas { context, size in
                            Self.draw(plan: plan, sample: sample,
                                      in: context, size: size)
                        }
                        .frame(width: rect.width, height: rect.height)
                        .offset(x: rect.offsetX, y: rect.offsetY)
                        .clipped()
                    }
                    .frame(width: geo.size.width, height: geo.size.height,
                           alignment: .topLeading)
                }
            }
        }
        .allowsHitTesting(false)
    }

    /// 一帧的绘制：脚本坐标（1920×1080）→ 内容矩形，字号和位置用同一比例。
    private static func draw(plan: DanmakuPlan, sample: DanmakuPositionSample,
                             in context: GraphicsContext, size: CGSize) {
        let scale = size.height / DanmakuAss.height
        guard scale > 0, size.width > 1 else { return }
        // 锚点还没打点（刚起播 / 刚换集）：不外推，按上报位置画。
        let seconds = sample.paused || sample.stampedAtMs <= 0
            ? sample.position
            : sample.position + DanmakuInterpolation.elapsedMs(
                anchorMs: sample.stampedAtMs, frameMs: DanmakuClock.nowMs(),
                speed: sample.speed) / 1000.0

        let contentWidth = size.width
        let opacity = min(max(plan.opacity, 0), 1)
        let fontName = plan.font == .serif ? "Songti SC" : "PingFang SC"
        // 描边以字形轮廓为中心，可见外描边是宽度的一半；和 Android 同口径。
        let outlineWidth = 2.0 * Double(plan.strokeWidth) * scale

        for event in plan.events where seconds >= event.start && seconds <= event.end {
            let fontSize = Double(event.size) * scale
            guard let font = DanmakuGlyphs.font(name: fontName, size: fontSize),
                  let path = DanmakuGlyphs.path(event.text, font: font,
                                                name: fontName, size: fontSize) else {
                continue
            }
            let ascent = CGFloat(CTFontGetAscent(font))
            let descent = CGFloat(CTFontGetDescent(font))
            // 文本路径的实际横向范围（用于水平居中）。
            let bbox = path.boundingBox
            let pathCenterX = bbox.origin.x + bbox.size.width / 2

            // 基线落点（内容矩形坐标，y 向下）+ 路径原点的 x。
            let baseline: CGFloat
            let originX: CGFloat
            switch event.mode {
                case 5:
                    // 顶部：文本顶边贴轨道顶边，水平按实际字宽居中（同 \an8）。
                    baseline = CGFloat(event.y) * scale + ascent
                    originX = CGFloat(contentWidth / 2)
                        - pathCenterX
                case 4:
                    // 底部：文本底边贴轨道底边（同 \an2），水平居中。
                    baseline = (CGFloat(event.y) + plan.lineHeight) * scale + descent
                    originX = CGFloat(contentWidth / 2)
                        - pathCenterX
                default:
                    // 滚动：沿用排版的估算宽度做终点；顶边贴轨道顶边。
                    let textWidth = event.textWidth * scale
                    let progress = min(max((seconds - event.start)
                        / max(event.end - event.start, 0.001), 0), 1)
                    let x = contentWidth - (contentWidth + textWidth) * progress
                    baseline = CGFloat(event.y) * scale + ascent
                    originX = CGFloat(x)
            }

            // 文本坐标系 y 向上、基线在 0：先翻转再平移到基线落点。
            // translatedBy 是在变换前的坐标系里加偏移（y 向上），
            // 所以基线要往下挪 baseline 得取负。
            var transform = CGAffineTransform(scaleX: 1, y: -1)
            transform = transform.translatedBy(x: originX, y: -baseline)
            guard let mapped = path.copy(using: &transform) else { continue }
            let swiftPath = Path(mapped)

            if plan.strokeWidth > 0 {
                context.stroke(swiftPath,
                               with: .color(.black.opacity(opacity)),
                               lineWidth: outlineWidth)
            }
            let r = Double((event.color >> 16) & 0xFF) / 255.0
            let g = Double((event.color >> 8) & 0xFF) / 255.0
            let b = Double(event.color & 0xFF) / 255.0
            context.fill(swiftPath,
                         with: .color(Color(.sRGB, red: r, green: g, blue: b,
                                            opacity: opacity)))
        }
    }
}