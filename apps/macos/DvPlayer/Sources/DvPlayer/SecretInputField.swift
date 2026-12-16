import SwiftUI

/// 密钥输入框的脱敏显示形态。
enum SecretMaskState: Equatable {
    /// 明文态：显示真实值，可编辑。
    case plain
    /// 脱敏态：按实际长度打点（SecureField），可编辑。
    case masked
    /// 长凭据固定脱敏：只读固定圆点文案，不泄露内容与真实长度；
    /// 点按输入框切到明文查看 / 编辑。
    case fixed(String)
}

/// 密钥输入框的显示形态判定：纯逻辑，视图层只按结果渲染，便于单测。
enum SecretFieldLogic {
    /// 长凭据阈值：字符数超过它才用固定脱敏代替逐字打点。
    /// Cookie 这类凭据动辄几百字符；手工输入的短内容不触发阈值，
    /// 保持普通密文框的输入体验。
    static let longCredentialThreshold = 16

    /// 是否显示眼睛切换按钮：有值可切换才显示。
    static func showsRevealToggle(value: String) -> Bool { !value.isEmpty }

    /// 当前显示形态。`revealed` 只影响显示，永远不改绑定值。
    ///
    /// `fixedMask`（网盘 Cookie 等长凭据）开启时，脱敏态给固定 12 圆点、
    /// 不打完整长度的点；字符数没超过阈值时仍按逐字打点。
    static func maskState(value: String, revealed: Bool, fixedMask: Bool) -> SecretMaskState {
        if revealed { return .plain }
        if fixedMask, value.count > longCredentialThreshold {
            return .fixed(fixedMaskText())
        }
        return .masked
    }

    /// 固定脱敏文案：固定 12 个圆点（与手机 / Windows 端 FixedMask 同口径），
    /// 不报字符数，不泄露内容与真实长度。
    static func fixedMaskText() -> String { String(repeating: "•", count: 12) }
}

/// 密钥输入框：默认脱敏（按实际长度打点），右侧眼睛图标在脱敏 ↔ 明文间切换。
///
/// 切换只改显示，不改绑定值；「留空 = 不修改」契约由保存逻辑按绑定值判断——
/// 编辑态回填的脱敏内容未编辑即保存时，写回的就是原值，凭据不变。
///
/// 网盘 Cookie 等长凭据设 `fixedMask`：脱敏态显示固定 12 圆点（只读），
/// 点按输入框或眼睛图标切到明文查看 / 编辑；字符数未超过阈值时与普通凭据一致。
///
/// 普通（非敏感）输入继续用 `InputField`；敏感输入一律走这里，
/// 不要再给 `InputField` 加 secure 参数。
struct SecretInputField: View {
    let placeholder: String
    @Binding var text: String
    /// 与 `InputField` 的紧凑档一致：整框固定 34px 高。
    var compact: Bool = false
    /// 长凭据固定脱敏：脱敏态不逐字打点、不暴露真实长度。
    var fixedMask: Bool = false
    /// 等宽字体（Cookie 粘贴框等用）。
    var monospaced: Bool = false

    @State private var revealed = false

    private var maskState: SecretMaskState {
        SecretFieldLogic.maskState(value: text, revealed: revealed, fixedMask: fixedMask)
    }

    private var showToggle: Bool { SecretFieldLogic.showsRevealToggle(value: text) }

    private var fieldFont: Font {
        monospaced ? .system(size: 12, design: .monospaced) : .system(size: 13.5)
    }

    var body: some View {
        HStack(spacing: 6) {
            content
            if showToggle {
                Button {
                    revealed.toggle()
                } label: {
                    Image(systemName: revealed ? "eye.slash" : "eye")
                        .font(.system(size: 12.5))
                        .foregroundStyle(Theme.muted)
                        .frame(width: 24, height: 18)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .help(revealed ? "隐藏" : "显示")
            }
        }
        .padding(.leading, 11)
        .padding(.trailing, showToggle ? 7 : 11)
        .padding(.vertical, compact ? 6 : 8)
        .frame(height: compact ? 34 : nil)
        .background(Theme.surface, in: RoundedRectangle(cornerRadius: Theme.radiusControl))
        .overlay(
            RoundedRectangle(cornerRadius: Theme.radiusControl)
                .stroke(Theme.line, lineWidth: 1)
        )
    }

    @ViewBuilder
    private var content: some View {
        switch maskState {
        case .plain:
            TextField(placeholder, text: $text)
                .textFieldStyle(.plain)
                .font(fieldFont)
                .foregroundStyle(Theme.text)
        case .masked:
            SecureField(placeholder, text: $text)
                .textFieldStyle(.plain)
                .font(fieldFont)
                .foregroundStyle(Theme.text)
        case .fixed(let label):
            Text(label)
                .font(fieldFont)
                .foregroundStyle(Theme.muted)
                .lineLimit(1)
                .contentShape(Rectangle())
                .onTapGesture { revealed = true }
        }
    }
}