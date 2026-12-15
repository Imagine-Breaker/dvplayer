import AppKit
import CoreImage
import CoreImage.CIFilterBuiltins
import SwiftUI
import DvCore

/// 详情页背景用的「预生成模糊图」。
///
/// 以前详情页把同一张全屏海报再叠一层 `.blur(radius: 36)`：这一层在每个滚动帧
/// 都要重新栅格化整页像素，是详情页滚动卡顿的主要来源之一。模糊是低频信息，
/// 所以这里先降采样到最多 640px 宽，用 Core Image 做一次高斯模糊，再按
/// 「路径 + 显示尺寸 + 半径」缓存成普通位图；滚动时只是位图平移，不再实时模糊。
enum BlurredArt {
    private static let cache: NSCache<NSString, NSImage> = {
        let cache = NSCache<NSString, NSImage>()
        cache.countLimit = 24
        return cache
    }()
    private static let context = CIContext(options: [.useSoftwareRenderer: false])

    /// 取一张模糊版的图；同一份图 + 尺寸只算一次。
    static func image(path: String, core: Core?, displayWidth: CGFloat,
                      radius: CGFloat) async -> NSImage? {
        guard !path.isEmpty, displayWidth > 0 else { return nil }

        let outWidth = outputWidth(for: displayWidth)
        let key = "\(Int(outWidth))|\(Int(radius.rounded()))|\(path)" as NSString
        if let hit = cache.object(forKey: key) { return hit }

        // 和清晰层共用同一个缓存键（PosterImage 也按 640px 取图），
        // 背景不会为模糊层再下载 / 解码一张大图。
        let loadWidth = min(640, max(120, Int(displayWidth * 2)))
        guard let source = await PosterStore.shared.image(path: path, core: core,
                                                          width: loadWidth) else {
            return nil
        }

        let blurred = await Task.detached(priority: .userInitiated) {
            make(source, displayWidth: displayWidth, outWidth: outWidth, radius: radius)
        }.value

        if let blurred { cache.setObject(blurred, forKey: key) }
        return blurred
    }

    /// 调用方已经取好的图直接预生成（跳过按路径经 PosterStore 取图一步），
    /// 其余与 path 入口同款：降采样 → 半径换算 → 高斯 → 裁回。
    /// 无路径时用对象标识当缓存键的一部分。注意：NSCache 强持有的是结果图
    /// 而非源图，源图释放后其地址可能被别的对象复用，img:<地址> 键理论上
    /// 可能命中旧条目；该兜底仅在 path 为 nil/空时触达，实际风险可接受。
    static func image(_ source: NSImage, path: String?, displayWidth: CGFloat,
                      radius: CGFloat) async -> NSImage? {
        guard displayWidth > 0 else { return nil }

        let outWidth = outputWidth(for: displayWidth)
        let pathKey = (path?.isEmpty == false) ? path! : "img:\(ObjectIdentifier(source))"
        let key = "\(Int(outWidth))|\(Int(radius.rounded()))|\(pathKey)" as NSString
        if let hit = cache.object(forKey: key) { return hit }

        let blurred = await Task.detached(priority: .userInitiated) {
            make(source, displayWidth: displayWidth, outWidth: outWidth, radius: radius)
        }.value

        if let blurred { cache.setObject(blurred, forKey: key) }
        return blurred
    }

    /// 输出宽度上限：模糊图不需要按屏幕原始分辨率存，640px 已经足够。
    private static func outputWidth(for displayWidth: CGFloat) -> CGFloat {
        min(640, max(240, displayWidth))
    }

    private static func make(_ image: NSImage, displayWidth: CGFloat,
                             outWidth: CGFloat, radius: CGFloat) -> NSImage? {
        guard let cg = image.cgImage(forProposedRect: nil, context: nil, hints: nil),
              cg.width > 1, cg.height > 1 else {
            return nil
        }

        let input = CIImage(cgImage: cg)
        let scale = outWidth / input.extent.width
        let scaled = input.transformed(by: CGAffineTransform(scaleX: scale, y: scale))

        let filter = CIFilter.gaussianBlur()
        // 先扩边再模糊，裁回来时四边不会出现一条被当成透明的黑边。
        filter.inputImage = scaled.clampedToExtent()
        // 半径按缩略图换算：屏幕上 36pt 的模糊，在 640px 的图上约 16px。
        filter.radius = Float(max(1, radius * outWidth / max(displayWidth, 1)))

        guard let output = filter.outputImage?.cropped(to: scaled.extent),
              let cgOut = context.createCGImage(output, from: scaled.extent) else {
            return nil
        }
        return NSImage(cgImage: cgOut,
                       size: NSSize(width: scaled.extent.width, height: scaled.extent.height))
    }
}

/// 背景的模糊层：只是显示一张已经模糊好的位图，滚动时不再触发实时模糊。
struct BlurredPoster: View {
    @EnvironmentObject private var state: AppState

    let path: String
    var title: String = ""
    var width: CGFloat
    var height: CGFloat
    /// 期望的屏幕模糊半径（pt）；实际按缩略图尺寸换算。
    var radius: CGFloat = 36
    @State private var image: NSImage?

    var body: some View {
        ZStack {
            if let image {
                Image(nsImage: image)
                    .resizable()
                    .interpolation(.high)
                    .scaledToFill()
                    .frame(width: width, height: height)
                    .clipped()
            } else {
                // 还没生成好时先用清晰图垫底：这一层大部分被渐变遮罩盖住，
                // 短暂未模糊几乎看不出来，也避免滚动前空一块。
                PosterImage(path: path, title: title)
            }
        }
        .frame(width: width, height: height)
        .task(id: "\(path)|\(Int(width))x\(Int(height))") {
            let loaded = await BlurredArt.image(path: path, core: state.core,
                                                displayWidth: width, radius: radius)
            if let loaded { image = loaded }
        }
    }
}
