import SwiftUI

/// 页面级切换过渡：主导航换页 / 详情进出两处共用（播放窗是独立窗口，
/// 淡入接管 / 淡出交还在窗口层做，见 PlayerWindowFade）。
///
/// 统一口径：淡入为主 + 轻微位移（10–20 量级），减速曲线，150–250ms；
/// 动画期间不锁输入，连点 / 快速返回由 SwiftUI 的事务重定向接管
/// （新的切换从当前中间状态重新起算，不会堆叠或崩溃）。
///
/// 系统「减少动态效果」开启时退化为直接切换：过渡用 `.identity`，
/// 动画驱动传 `nil`（`.animation(nil, value:)` 不产生过渡事务）。
enum PageTransitions {
    /// 主导航换页：新页淡入并从下方轻微升起，旧页原地淡出。
    static let page: AnyTransition = .asymmetric(
        insertion: .opacity.combined(with: .offset(y: Theme.pageSwitchShift)),
        removal: .opacity)

    /// 详情进出：进详情从前进方向（右侧）轻推入 + 淡入；出详情朝反方向
    /// 轻移淡出。两个方向共用同一个「出场状态」（右移 + 透明），
    /// 进出动画互为逆向，来处退路可辨。
    static let detail: AnyTransition =
        .opacity.combined(with: .offset(x: Theme.pageSwitchShift))

    /// 减少动态效果开启时一切过渡退化为直接切换。
    static func transition(_ transition: AnyTransition, reduceMotion: Bool) -> AnyTransition {
        reduceMotion ? .identity : transition
    }

    /// 页面切换的动画驱动：减少动态效果开启时返回 nil（直接切换）。
    static func animation(reduceMotion: Bool) -> Animation? {
        reduceMotion ? nil : Theme.pageSwitch
    }
}
