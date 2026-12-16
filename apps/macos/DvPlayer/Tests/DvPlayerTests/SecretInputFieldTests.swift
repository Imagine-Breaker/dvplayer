import XCTest

@testable import DvPlayer

/// 密钥输入框的脱敏显示判定：眼睛切换不改绑定值、长凭据固定脱敏、
/// 固定文案不泄露内容与真实长度。
final class SecretInputFieldTests: XCTestCase {

    func testRevealedAlwaysShowsPlain() {
        // 明文态与长度、fixedMask 无关：切换只影响显示。
        XCTAssertEqual(SecretFieldLogic.maskState(value: "", revealed: true, fixedMask: false), .plain)
        XCTAssertEqual(SecretFieldLogic.maskState(value: "hunter2", revealed: true, fixedMask: false), .plain)
        XCTAssertEqual(
            SecretFieldLogic.maskState(value: String(repeating: "x", count: 500),
                                       revealed: true, fixedMask: true),
            .plain)
    }

    func testMaskedByDefault() {
        // 未切换：脱敏态按实际长度打点（值仍可读回）。
        XCTAssertEqual(SecretFieldLogic.maskState(value: "hunter2", revealed: false, fixedMask: false), .masked)
        XCTAssertEqual(SecretFieldLogic.maskState(value: "", revealed: false, fixedMask: false), .masked)
    }

    func testFixedMaskOnlyForLongValues() {
        // 不超过阈值：仍逐字打点，保住手工输入的体验。
        let atThreshold = String(repeating: "x", count: SecretFieldLogic.longCredentialThreshold)
        XCTAssertEqual(
            SecretFieldLogic.maskState(value: atThreshold, revealed: false, fixedMask: true),
            .masked)
        // 超过阈值（Cookie 等长凭据）：固定脱敏，固定圆点不报长度。
        let overThreshold = String(repeating: "x", count: SecretFieldLogic.longCredentialThreshold + 1)
        XCTAssertEqual(
            SecretFieldLogic.maskState(value: overThreshold, revealed: false, fixedMask: true),
            .fixed(SecretFieldLogic.fixedMaskText()))
        // 非固定脱敏模式：多长都逐字打点，不切固定文案。
        XCTAssertEqual(
            SecretFieldLogic.maskState(value: String(repeating: "x", count: 500),
                                       revealed: false, fixedMask: false),
            .masked)
    }

    func testFixedMaskIsFixedDotsWithoutLength() {
        let text = SecretFieldLogic.fixedMaskText()
        // 固定 12 圆点，与手机 / Windows 端 FixedMask 同口径。
        XCTAssertEqual(text, String(repeating: "•", count: 12))
        XCTAssertEqual(text.count, 12)
        // 不报字符数：文案里没有任何数字，也不带长度字样。
        XCTAssertFalse(text.contains(where: { $0.isNumber }))
        XCTAssertFalse(text.contains("字符"))
    }

    func testRevealToggleOnlyWhenValuePresent() {
        XCTAssertFalse(SecretFieldLogic.showsRevealToggle(value: ""))
        XCTAssertTrue(SecretFieldLogic.showsRevealToggle(value: "a"))
    }
}