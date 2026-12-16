import XCTest

@testable import DvCore
@testable import DvPlayer

/// 海报后台预解码（Fix：冷缓存首滚的解码突发）。
///
/// 钉三件事：
/// - `pixelSize(of:)` 从字节流解析宽高（PNG IHDR / JPEG SOF），不触发解码；
///   识别不了的格式返回 nil；
/// - `predecoded(_:pixels:)` 产出「已解码位图」表示，尺寸与原图一致，
///   像素内容正确；
/// - 拿不到像素尺寸时原样返回，绝不猜尺寸。
final class PosterPredecodeTests: XCTestCase {

    /// 造一张纯色位图并导出指定格式的数据。
    private func solidData(width: Int, height: Int, color: NSColor,
                           format: NSBitmapImageRep.FileType) -> Data? {
        let rep = NSBitmapImageRep(bitmapDataPlanes: nil,
                                   pixelsWide: width, pixelsHigh: height,
                                   bitsPerSample: 8, samplesPerPixel: 4,
                                   hasAlpha: true, isPlanar: false,
                                   colorSpaceName: .deviceRGB,
                                   bytesPerRow: 0, bitsPerPixel: 0)
        guard let rep, let ctx = NSGraphicsContext(bitmapImageRep: rep) else { return nil }
        let previous = NSGraphicsContext.current
        NSGraphicsContext.current = ctx
        color.setFill()
        NSRect(x: 0, y: 0, width: width, height: height).fill()
        NSGraphicsContext.current = previous
        let properties: [NSBitmapImageRep.PropertyKey: Any] =
            format == .jpeg ? [.compressionFactor: 0.9] : [:]
        return rep.representation(using: format, properties: properties)
    }

    // MARK: - pixelSize

    func testPixelSizeFromPng() throws {
        let data = try XCTUnwrap(solidData(width: 120, height: 180,
                                           color: .red, format: .png))
        XCTAssertEqual(PosterStore.pixelSize(of: data), CGSize(width: 120, height: 180))
    }

    func testPixelSizeFromJpeg() throws {
        // NSBitmapImageRep 的 JPEG 编码带 APP0/JFIF 段：扫描逻辑要能跳过它。
        let data = try XCTUnwrap(solidData(width: 320, height: 480,
                                           color: .blue, format: .jpeg))
        XCTAssertEqual(data.prefix(2), Data([0xFF, 0xD8]))
        XCTAssertEqual(PosterStore.pixelSize(of: data), CGSize(width: 320, height: 480))
    }

    func testPixelSizeUnknownFormatIsNil() {
        XCTAssertNil(PosterStore.pixelSize(of: Data([0x47, 0x49, 0x46, 0x38,
                                                     0x39, 0x61, 0x00, 0x00])))
        XCTAssertNil(PosterStore.pixelSize(of: Data([0x00, 0x01, 0x02, 0x03])))
        // 只有 PNG 签名、没有 IHDR 的截断数据。
        let truncated = Data([0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A])
        XCTAssertNil(PosterStore.pixelSize(of: truncated))
    }

    // MARK: - predecoded

    func testPredecodedProducesDecodedBitmapWithSamePixels() throws {
        let data = try XCTUnwrap(solidData(width: 40, height: 60,
                                           color: .red, format: .png))
        let image = try XCTUnwrap(NSImage(data: data))
        let pixels = PosterStore.pixelSize(of: data)
        let out = PosterStore.predecoded(image, pixels: pixels)

        // 输出只有一块表示，且是已解码的位图（主线程首绘直接贴图）。
        XCTAssertEqual(out.representations.count, 1)
        let rep = try XCTUnwrap(out.representations.first as? NSBitmapImageRep)
        XCTAssertEqual(rep.pixelsWide, 40)
        XCTAssertEqual(rep.pixelsHigh, 60)

        // 像素内容正确：中间取样是红色。
        let sampled = try XCTUnwrap(rep.colorAt(x: 20, y: 30)?
            .usingColorSpace(.deviceRGB))
        XCTAssertEqual(sampled.redComponent, 1.0, accuracy: 0.02)
        XCTAssertEqual(sampled.greenComponent, 0.0, accuracy: 0.02)
        XCTAssertEqual(sampled.blueComponent, 0.0, accuracy: 0.02)
    }

    func testPredecodedJpegRoundTrip() throws {
        let data = try XCTUnwrap(solidData(width: 64, height: 96,
                                           color: .green, format: .jpeg))
        let image = try XCTUnwrap(NSImage(data: data))
        let out = PosterStore.predecoded(image, pixels: PosterStore.pixelSize(of: data))
        let rep = try XCTUnwrap(out.representations.first as? NSBitmapImageRep)
        XCTAssertEqual(rep.pixelsWide, 64)
        XCTAssertEqual(rep.pixelsHigh, 96)
    }

    func testPredecodedWithoutPixelsReturnsOriginal() throws {
        let data = try XCTUnwrap(solidData(width: 10, height: 10,
                                           color: .white, format: .png))
        let image = try XCTUnwrap(NSImage(data: data))
        // 解析不出尺寸（动图 / 未知格式）或尺寸非法：原样返回，不猜。
        XCTAssertTrue(PosterStore.predecoded(image, pixels: nil) === image)
        XCTAssertTrue(PosterStore.predecoded(image, pixels: .zero) === image)
    }
}