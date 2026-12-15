import XCTest
import AppKit
@testable import DvPlayer

/// 预生成模糊图的 NSImage 入口口径：调用方已在手的图直接进预生成，
/// 缓存复用按「路径（或对象标识）+ 尺寸 + 半径」，同图不重算。
final class BlurredArtImageTests: XCTestCase {

    /// 一张有方向性颜色的合成图：渐变便于看出模糊确实发生过（不是原图）。
    private func gradientImage() -> NSImage {
        let width = 400, height = 300
        let space = CGColorSpace(name: CGColorSpace.sRGB)!
        let data = NSMutableData(length: width * height * 4)!
        let ptr = data.mutableBytes.bindMemory(to: UInt8.self, capacity: width * height * 4)
        for y in 0..<height {
            for x in 0..<width {
                let o = y * width * 4 + x * 4
                ptr[o] = UInt8(x % 256)
                ptr[o + 1] = UInt8(y % 256)
                ptr[o + 2] = 200
                ptr[o + 3] = 255
            }
        }
        let context = CGContext(data: data.mutableBytes, width: width, height: height,
                                bitsPerComponent: 8, bytesPerRow: width * 4,
                                space: space,
                                bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
        let cg = context.makeImage()!
        return NSImage(cgImage: cg, size: NSSize(width: width, height: height))
    }

    func testNsImageEntryGeneratesAndCachesPerImage() async {
        let image = gradientImage()
        let first = await BlurredArt.image(image, path: nil, displayWidth: 300, radius: 48)
        XCTAssertNotNil(first)
        // 同一张图（无路径，按对象标识当键）再取：命中缓存，不重算。
        let second = await BlurredArt.image(image, path: nil, displayWidth: 300, radius: 48)
        XCTAssertTrue(first === second)
    }

    func testNsImageEntryKeysByPathWhenProvided() async {
        let image = gradientImage()
        let fromFirst = await BlurredArt.image(image, path: "lib:poster-a",
                                               displayWidth: 300, radius: 48)
        // 路径相同：即使传进来的是另一张图的实例，也复用缓存（键看路径）。
        let fromSecond = await BlurredArt.image(gradientImage(), path: "lib:poster-a",
                                                displayWidth: 300, radius: 48)
        XCTAssertTrue(fromFirst === fromSecond)
        // 路径不同：另一条缓存，不串图。
        let otherPath = await BlurredArt.image(image, path: "lib:poster-b",
                                               displayWidth: 300, radius: 48)
        XCTAssertFalse(otherPath === fromFirst)
    }
}
