import SwiftUI
import AppKit
import DvCore

/// v3 氛围引擎（docs/UI-DESIGN.md §6.9，借鉴 Apple TV app / VidHub）：
/// 从海报 / 横版图取主体色，驱动首页整页渐变底，颜色跟着画面走。
///
/// - 主色：32×32 重绘后的像素均值（提亮）；
/// - 强调：取样点里最饱和的一个，均值发灰时借它撑住 tint；
/// - 按路径缓存（含失败），先出缓存色、异步补真实色；
/// - 取色（下载解码 + 重绘均值）在后台线程跑，主线程只把结果写进 binding。
@MainActor
enum AmbientTint {
    struct Colors: Equatable {
        let primary: Color
        let accent: Color
        /// 画面下半的亮度（0–1）：详情页图下缘文字实际坐的区域，墨色深浅
        /// 按它选——全图均值会被暗部拉低，和文字所在区域脱节。
        let bandLum: Double
    }

    // NSCache 自身线程安全；取色在后台线程跑，故 nonisolated(unsafe)。
    nonisolated(unsafe) private static let cache = NSCache<NSString, NSArray>()

    /// 整页氛围渐变（深色 16%/8% 压进黑、浅色 12%/7% 衬暖白）；没有 Hero 就不上色。
    static func pageGradient(_ colors: Colors?) -> LinearGradient {
        guard let colors else {
            return LinearGradient(colors: [.clear, .clear], startPoint: .top, endPoint: .bottom)
        }
        let isLight = NSApp.effectiveAppearance.bestMatch(from: [.darkAqua, .aqua]) == .aqua
        let high = isLight ? 0.12 : 0.16
        let low = isLight ? 0.07 : 0.08
        let rgb = rgba(colors.primary) ?? (r: 0.42, g: 0.40, b: 0.52)
        return LinearGradient(
            stops: [
                .init(color: Color(.sRGB, red: rgb.r, green: rgb.g, blue: rgb.b, opacity: high),
                      location: 0),
                .init(color: Color(.sRGB, red: rgb.r, green: rgb.g, blue: rgb.b, opacity: low),
                      location: 0.5),
                .init(color: .clear, location: 1),
            ],
            startPoint: .top, endPoint: .bottom)
    }

    /// 详情页底色：页面背景色（`Theme.bg` 同值：深 0x0B0B0D / 浅 0xF2F1EC）
    /// 混一小档画面主色——底色本身就是氛围色，跟着画面走、每部电影不一样。
    /// 混比压得很低（深 14% / 浅 12%，参考 `pageGradient` 的量级），观感上
    /// 仍是「页面底色」而不是色块；backdrop 的底边淡出正是淡进这个颜色，
    /// 单条连续过渡。没有图 / 主色还没算出来时落回 `Theme.bg`。
    static func detailPageBase(_ colors: Colors?) -> Color {
        guard let colors, let rgb = rgba(colors.primary) else { return Theme.bg }
        return Color(nsColor: NSColor(name: nil) { appearance in
            let isLight = appearance.bestMatch(from: [.darkAqua, .aqua]) == .aqua
            let base = NSColor(hex: isLight ? 0xF2F1EC : 0x0B0B0D)
                .usingColorSpace(.sRGB)!
            let mix = isLight ? 0.12 : 0.14
            func chan(_ b: CGFloat, _ p: Double) -> CGFloat {
                b * (1 - CGFloat(mix)) + CGFloat(p) * CGFloat(mix)
            }
            return NSColor(srgbRed: chan(base.redComponent, rgb.r),
                           green: chan(base.greenComponent, rgb.g),
                           blue: chan(base.blueComponent, rgb.b),
                           alpha: 1)
        })
    }

    /// 主色偏不偏亮（详情页图下缘文字的墨色选择用）：按画面下半的亮度判——
    /// 亮图（白底剧照一类）压图下缘用深墨、暗图用白墨，和参考客户端「标题
    /// 跟着画面亮度走」同一个可读性原则。取不到色按暗图处理（白墨）。
    static func isBright(_ colors: Colors?) -> Bool {
        guard let colors else { return false }
        return colors.bandLum > 0.55
    }

    /// 有缓存立即回填，再异步算真实主色。url 变化时旧值等异步结果覆盖。
    /// compute 是 nonisolated：取图 / 解码 / 均值都在后台线程跑，
    /// 这里只负责回填缓存色和把异步结果写回 binding。
    static func apply(_ url: String?, to binding: Binding<Colors?>) {
        let key = url as NSString? ?? ""
        if let hit = cache.object(forKey: key) as? [Double], hit.count >= 6 {
            binding.wrappedValue = fromArray(hit)
        } else {
            binding.wrappedValue = nil
        }
        guard let url, !url.isEmpty else { return }
        let core = AppState.shared.core
        let tmdbProxy = AppState.shared.settings.tmdbProxy
        Task { @MainActor in
            guard let colors = await compute(url, core: core, proxy: tmdbProxy) else { return }
            if binding.wrappedValue == nil {
                binding.wrappedValue = colors
            } else {
                withAnimation(.easeInOut(duration: 0.45)) { binding.wrappedValue = colors }
            }
        }
    }

    // MARK: - 计算

    /// nonisolated：被 MainActor await 时函数体跑在全局并发执行器上，
    /// 不占主线程（解码 1600px 整图这类尖峰因此离开主线程）。
    nonisolated private static func compute(_ path: String, core: Core?,
                                            proxy: String?) async -> Colors? {
        let key = path as NSString
        if let hit = cache.object(forKey: key) as? [Double] {
            return hit.isEmpty ? nil : fromArray(hit)
        }
        // 取色只要均值：取 128px 小图就够（服务器源由服务端缩放，请求即小图；
        // 直链源仍整图下载，但解码在后台线程，不占主线程）。缓存键带宽度，
        // 与 Hero 的 1600 大图是两条目，多一条小图条目，代价可忽略。
        guard let image = await PosterStore.shared.image(path: path, core: core,
                                                         proxy: proxy, width: 128),
              let samples = sample(image) else {
            cache.setObject(NSArray(), forKey: key, cost: 1)
            return nil
        }
        let mean = samples.mean
        // 主色：均值提亮 1.28 倍封顶 1；发灰时借最饱和的取样点。
        var primary = (r: min(mean.r * 1.28, 1), g: min(mean.g * 1.28, 1),
                       b: min(mean.b * 1.28, 1))
        var bestDelta = (max(mean.r, mean.g, mean.b) - min(mean.r, mean.g, mean.b)) * 0.35
        var accent = primary
        for s in samples.swatches {
            let delta = max(s.r, s.g, s.b) - min(s.r, s.g, s.b)
            if delta > bestDelta {
                bestDelta = delta
                accent = (r: min(s.r * 1.05, 1), g: min(s.g * 1.05, 1), b: min(s.b * 1.05, 1))
            }
        }
        if bestDelta > 0.10 {
            primary = (r: primary.r * 0.55 + accent.r * 0.45,
                       g: primary.g * 0.55 + accent.g * 0.45,
                       b: primary.b * 0.55 + accent.b * 0.45)
        }
        let samples7 = [primary.r, primary.g, primary.b,
                        accent.r, accent.g, accent.b, samples.bandLum]
        cache.setObject(samples7 as NSArray, forKey: key, cost: 1)
        return fromArray(samples7)
    }

    nonisolated private static func fromArray(_ a: [Double]) -> Colors {
        Colors(
            primary: Color(.sRGB, red: a[0], green: a[1], blue: a[2], opacity: 1),
            accent: Color(.sRGB, red: a[3], green: a[4], blue: a[5], opacity: 1),
            bandLum: a.count >= 7 ? a[6] : 0)
    }

    private static func rgba(_ color: Color?) -> (r: Double, g: Double, b: Double)? {
        guard let color, let ns = NSColor(color).usingColorSpace(.sRGB) else { return nil }
        return (Double(ns.redComponent), Double(ns.greenComponent), Double(ns.blueComponent))
    }

    /// 32×32 重绘 + 像素均值 + 8×8 代表色 + 画面下半亮度。nonisolated：随
    /// compute 在后台线程跑。
    nonisolated private static func sample(_ image: NSImage)
        -> (mean: (r: Double, g: Double, b: Double),
            swatches: [(r: Double, g: Double, b: Double)],
            bandLum: Double)? {
        var rect = NSRect(origin: .zero, size: image.size)
        guard let cg = image.cgImage(forProposedRect: &rect, context: nil, hints: nil)
        else { return nil }
        let side = 32
        let bytesPerRow = side * 4
        var buffer = [UInt8](repeating: 0, count: side * side * 4)
        let colorSpace = CGColorSpace(name: CGColorSpace.sRGB)!
        guard let ctx = CGContext(data: &buffer, width: side, height: side,
                                  bitsPerComponent: 8, bytesPerRow: bytesPerRow,
                                  space: colorSpace,
                                  bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)
        else { return nil }
        ctx.interpolationQuality = .medium
        ctx.draw(cg, in: NSRect(x: 0, y: 0, width: side, height: side))

        var sr: Double = 0, sg: Double = 0, sb: Double = 0
        var swatches: [(r: Double, g: Double, b: Double)] = []
        // CG 上下文原点在左下：y < side/2 的行对应画面下半（图下缘文字实际
        // 坐的区域），单独累计它的亮度供详情页墨色深浅选择。
        var bandLum: Double = 0, bandN: Double = 0
        for y in stride(from: 0, to: side, by: 4) {
            for x in stride(from: 0, to: side, by: 4) {
                let o = y * bytesPerRow + x * 4
                let r = Double(buffer[o]) / 255
                let g = Double(buffer[o + 1]) / 255
                let b = Double(buffer[o + 2]) / 255
                sr += r; sg += g; sb += b
                swatches.append((r: r, g: g, b: b))
                if y < side / 2 {
                    bandLum += 0.2126 * r + 0.7152 * g + 0.0722 * b
                    bandN += 1
                }
            }
        }
        let n = Double(swatches.count)
        return ((sr / n, sg / n, sb / n), swatches,
                bandN > 0 ? bandLum / bandN : 0)
    }
}

/// v3 异型画面卡（§6.9）：有横版图完整居中、不裁切；只有海报时
/// 海报居中 + 同源放大模糊铺满当环境底——消灭黑边和灰底。
/// Up Next、每日推荐这类 16:9 卡都用它。
///
/// 用 GeometryReader 强制填满被提议的尺寸：resizable 图片直接铺在
/// ZStack 里会被原图比例撑开布局（4K 横图 / 竖海报尤其明显），
/// 把外层横幅顶得比 frame 还高、文案整块溢出被裁。
struct AmbientArtwork: View {
    @EnvironmentObject private var state: AppState

    var url: String?
    var corner: CGFloat = 10
    /// 完全没图时的字母垫底（每日推荐可能连海报都没有）。
    var fallbackText: String = ""
    /// 只画模糊氛围层，不叠完整图（Hero 横幅底：海报卡已经负责露出整张图了）。
    var blurOnly: Bool = false
    /// 调用方已经取好的图：非 nil 时直接显示，不再走 `.task` 异步等图。
    var overrideImage: NSImage? = nil
    @State private var image: NSImage?
    /// 预生成的氛围模糊图：氛围层只贴位图，不做实时 blur——实时高斯在
    /// 视差 scaleEffect 每帧变化时会让栅格化缓存失效、逐帧重糊整张源图。
    @State private var blurred: NSImage?

    var body: some View {
        GeometryReader { geo in
            ZStack {
                if let shown = overrideImage ?? image {
                    // 环境层：同源放大裁切，贴预生成的模糊位图。
                    if let blurred {
                        Image(nsImage: blurred)
                            .resizable()
                            .interpolation(.high)
                            .scaledToFill()
                            .frame(width: geo.size.width, height: geo.size.height)
                            .opacity(0.85)
                    } else {
                        // 还没生成好时先垫清晰图（BlurredPoster 同款策略）：
                        // 短暂未模糊几乎看不出来，也避免空一块。
                        Image(nsImage: shown)
                            .resizable()
                            .scaledToFill()
                            .frame(width: geo.size.width, height: geo.size.height)
                            .opacity(0.85)
                    }
                    if !blurOnly {
                        // 主体：完整图居中，不裁切。
                        Image(nsImage: shown)
                            .resizable()
                            .scaledToFit()
                            .frame(width: geo.size.width, height: geo.size.height)
                    }
                } else {
                    Palette.gradient(for: url ?? fallbackText)
                    if !fallbackText.isEmpty {
                        Text(Palette.initial(for: fallbackText))
                            .font(.system(size: 40, weight: .semibold))
                            .foregroundStyle(.white.opacity(0.18))
                    }
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
            .task(id: blurTaskKey(geo.size.width)) {
                await generateBlur(width: geo.size.width)
            }
        }
        .clipped()
        .clipShape(RoundedRectangle(cornerRadius: corner))
        .task(id: url ?? "") {
            // 外部已经给了图（Hero 切换），别再多取一次。
            guard overrideImage == nil else { return }
            // 外链（TMDB）走设置里的代理；媒体服务器路径由核心自带代理。
            let loaded = await PosterStore.shared.image(path: url, core: state.core,
                                                        proxy: state.settings.tmdbProxy,
                                                        width: 1600)
            withAnimation(.easeOut(duration: 0.15)) { image = loaded }
        }
    }

    /// 模糊任务键：图源身份 + 显示宽。Hero 换帧（新 NSImage 实例）或宽度
    /// 变化时重跑；其余情况键不变，任务不重启、缓存命中不重算。
    private func blurTaskKey(_ width: CGFloat) -> String {
        let source: String
        if let overrideImage {
            source = "img:\(ObjectIdentifier(overrideImage))"
        } else {
            source = url ?? ""
        }
        return "\(source)|\(Int(width))"
    }

    private func generateBlur(width: CGFloat) async {
        guard width > 0 else { return }
        // 换图源先清空：旧图的模糊不能盖在新图上（半拍感）。
        blurred = nil
        let loaded: NSImage?
        if let overrideImage {
            // 图已在手：直接进预生成，不再按路径经 PosterStore 取一次。
            loaded = await BlurredArt.image(overrideImage, path: url,
                                            displayWidth: width, radius: 48)
        } else if let url, !url.isEmpty {
            loaded = await BlurredArt.image(path: url, core: state.core,
                                            displayWidth: width, radius: 48)
        } else {
            loaded = nil
        }
        guard !Task.isCancelled else { return }
        if let loaded { blurred = loaded }
    }
}
