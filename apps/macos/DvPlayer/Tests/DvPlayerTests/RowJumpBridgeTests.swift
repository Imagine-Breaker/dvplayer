import XCTest
import AppKit

@testable import DvPlayer

/// RowJumpBridge 的瞬时跳段（jumpToken 路径）：`apply(animated: false)` 直接把
/// 行推到目标偏移。首页横向行改 LazyHStack 后，未物化的项 `scrollTo(id)` 够不到，
/// 选集跳段（jumpToken）与箭头翻页都改走这里。瞬时分支与改前逐字节一致，这里
/// 钉住它在惰性行结构下仍能认出行自己的 NSScrollView 并设对偏移。
final class RowJumpBridgeTests: XCTestCase {

    @MainActor
    func testInstantJumpMovesRow() async throws {
        let window = NSWindow(contentRect: NSRect(x: 0, y: 0, width: 200, height: 100),
                              styleMask: [.borderless, .resizable], backing: .buffered, defer: true)
        let scroll = NSScrollView(frame: NSRect(x: 0, y: 0, width: 200, height: 100))
        scroll.hasHorizontalScroller = false
        scroll.hasVerticalScroller = false
        scroll.autoresizingMask = [.width, .height]
        // documentView 比 clip 宽：才是「能横滚」的行。maxX = 1000 - 200 = 800。
        let doc = NSView(frame: NSRect(x: 0, y: 0, width: 1000, height: 100))
        scroll.documentView = doc
        window.contentView = scroll
        window.makeKeyAndOrderFront(nil)
        window.layoutIfNeeded()
        scroll.layoutSubtreeIfNeeded()

        // 桥贴在 clip 里（生产里它是行的背景视图）；rowScroll 的兜底
        // horizontalScrollAncestor 顺 superview 往上找横向可滚的 NSScrollView。
        let jump = RowJumpView(frame: .zero)
        scroll.contentView.addSubview(jump)

        // 瞬时跳段（jumpToken 用 animated 默认 false）：推到 300。
        // apply 里是 DispatchQueue.main.async，等它落定。
        jump.apply(targetX: 300, token: 1, animated: false)
        try? await Task.sleep(nanoseconds: 400_000_000)
        XCTAssertEqual(scroll.contentView.bounds.origin.x, 300,
                       "瞬时跳段应把行推到目标偏移 300")

        // 越界目标应钳到 maxX（doc 1000 - clip 200 = 800）。
        jump.apply(targetX: 5000, token: 2, animated: false)
        try? await Task.sleep(nanoseconds: 400_000_000)
        XCTAssertEqual(scroll.contentView.bounds.origin.x, 800,
                       "越界目标应钳到 maxX=800")
    }
}