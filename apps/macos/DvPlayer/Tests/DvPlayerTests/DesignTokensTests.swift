import Foundation
import XCTest
import DvCoreC
@testable import DvPlayer

/// 设计令牌对账：macOS 的 `Tokens`（Theme.swift 里的换算副本）必须和共享核心
/// `core/media/src/layout.rs` 的 `Tokens` 逐值一致。数值单一来源在核心，
/// 这边改了一个数而核心没改（或反过来），这里直接红。
final class DesignTokensTests: XCTestCase {
    /// 拿核心 `dv_ui_layout()` 里的 tokens 段（JSON 数字 → Double）。
    private func coreTokens() throws -> [String: Double] {
        guard let raw = dv_ui_layout() else {
            XCTFail("dv_ui_layout() 返回空指针")
            return [:]
        }
        defer { dv_string_free(raw) }
        let text = String(cString: raw)
        struct Payload: Decodable { let tokens: [String: Double] }
        struct Envelope: Decodable { let ok: Bool; let data: Payload }
        let envelope = try JSONDecoder().decode(Envelope.self, from: Data(text.utf8))
        XCTAssertTrue(envelope.ok, "核心返回失败：\(text)")
        return envelope.data.tokens
    }

    private func expect(_ tokens: [String: Double],
                        _ key: String, equals swift: CGFloat,
                        file: StaticString = #filePath, line: UInt = #line) {
        guard let value = tokens[key] else {
            XCTFail("核心 tokens 缺少字段 \(key)", file: file, line: line)
            return
        }
        XCTAssertEqual(value, Double(swift), accuracy: 0.0001,
                       "令牌 \(key)：核心 \(value) ≠ macOS \(swift)",
                       file: file, line: line)
    }

    func testTypeScaleMatchesCore() throws {
        let tokens = try coreTokens()
        expect(tokens, "type_page", equals: Tokens.page)
        expect(tokens, "type_display", equals: Tokens.display)
        expect(tokens, "type_section", equals: Tokens.section)
        expect(tokens, "type_card", equals: Tokens.card)
        expect(tokens, "type_control", equals: Tokens.control)
        expect(tokens, "type_caption", equals: Tokens.caption)
        expect(tokens, "type_micro", equals: Tokens.micro)
    }

    func testRadiiMatchCore() throws {
        let tokens = try coreTokens()
        expect(tokens, "radius_card", equals: Tokens.radiusCard)
        expect(tokens, "radius_poster", equals: Tokens.radiusPoster)
        expect(tokens, "radius_control", equals: Tokens.radiusControl)
        expect(tokens, "radius_badge", equals: Tokens.radiusBadge)
        expect(tokens, "radius_capsule", equals: Tokens.radiusCapsule)
    }

    func testSpacingAndControlsMatchCore() throws {
        let tokens = try coreTokens()
        expect(tokens, "space_gutter", equals: Tokens.gutter)
        expect(tokens, "space_card_pad", equals: Tokens.cardPad)
        expect(tokens, "space_row_gap", equals: Tokens.rowGap)
        expect(tokens, "space_divider_margin", equals: Tokens.dividerMargin)
        expect(tokens, "ctrl_input_h", equals: Tokens.inputHeight)
        expect(tokens, "ctrl_menu_item_h", equals: Tokens.menuItemHeight)
        expect(tokens, "ctrl_switch_track_w", equals: Tokens.switchTrackWidth)
        expect(tokens, "ctrl_switch_track_h", equals: Tokens.switchTrackHeight)
        expect(tokens, "ctrl_switch_knob", equals: Tokens.switchKnob)
        expect(tokens, "panel_width", equals: Tokens.panelWidth)
        expect(tokens, "panel_max_h", equals: Tokens.panelMaxHeight)
        expect(tokens, "chrome_top_h", equals: Tokens.chromeTopHeight)
    }

    /// Theme 的对外常量就是 Tokens 的别名——这里钉住「不是另抄一份数」。
    func testThemeConstantsAreTokenAliases() {
        XCTAssertEqual(Theme.radiusCard, Tokens.radiusCard)
        XCTAssertEqual(Theme.radiusPoster, Tokens.radiusPoster)
        XCTAssertEqual(Theme.radiusControl, Tokens.radiusControl)
        XCTAssertEqual(Theme.radiusBadge, Tokens.radiusBadge)
        XCTAssertEqual(Theme.pageMargin, Tokens.gutter)
        XCTAssertEqual(Theme.chromeTopHeight, Tokens.chromeTopHeight)
        XCTAssertEqual(Theme.panelWidth, Tokens.panelWidth)
        XCTAssertEqual(Theme.panelMaxHeight, Tokens.panelMaxHeight)
    }

    /// 硬规则跟着 JSON 一起验：字号阶梯禁 12 / 13 / 15，圆角只有四档 + Capsule。
    func testHardRulesHoldInCoreJSON() throws {
        let tokens = try coreTokens()
        let ladder = ["type_page", "type_display", "type_section", "type_card",
                      "type_control", "type_caption", "type_micro"]
        for key in ladder {
            let value = try XCTUnwrap(tokens[key], "缺少 \(key)")
            XCTAssertNotEqual(value, 12, "\(key) 踩了禁用档 12")
            XCTAssertNotEqual(value, 13, "\(key) 踩了禁用档 13")
            XCTAssertNotEqual(value, 15, "\(key) 踩了禁用档 15")
        }
        let radii = ["radius_card", "radius_poster", "radius_control",
                     "radius_badge", "radius_capsule"]
        for key in radii {
            let value = try XCTUnwrap(tokens[key], "缺少 \(key)")
            XCTAssertTrue([14, 12, 9, 6, 99].contains(value),
                          "\(key) = \(value) 不在四档 + Capsule")
        }
    }
}
