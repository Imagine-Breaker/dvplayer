using System.Windows.Media.Animation;
using Microsoft.Win32;

namespace DvPlayer.Services;

/// <summary>
/// 页面级切换动画的公共参数与系统「减少动态效果」开关。
///
/// 覆盖三类页面级切换：主导航换页、进出详情页、进出播放页。
/// 口径：淡入为主，位移 10-20 DIP，时长 150-250ms，缓动用设计语言
/// 现有的减速曲线（CubicEase EaseOut，与 SmoothScroll、页内行动画同款）。
/// 主导航换页为纯淡入（轻微垂直位移）；进详情从前进方向轻推入，
/// 出详情反向淡出；播放窗淡入接管、淡出交还，起播不被动画阻塞。
/// 动画期间不锁输入，连点 / 快速返回按打断语义处理（见 MainWindow 的
/// 转场中断逻辑）。
/// </summary>
public static class PageTransitions
{
    /// <summary>切换时长（毫秒），与播放窗既有淡入淡出同时长。</summary>
    public const int DurationMs = 180;

    /// <summary>进 / 出详情页的水平推入位移（DIP）。</summary>
    public const double SlideDip = 16;

    /// <summary>主导航换页的垂直位移（DIP），入场轻微上移。</summary>
    public const double RiseDip = 12;

    /// <summary>
    /// 本次运行是否播切换动画。两种情形退化为直接切换：
    /// 1. 自检运行（带 -- 参数）：截图 / 播放链路回归要确定性的帧，
    ///    不能截到淡入中途；
    /// 2. 系统关闭了动画效果（见 <see cref="SystemReducedMotion"/>）。
    /// </summary>
    public static bool AnimationsEnabled => !SelfCheckRun && !SystemReducedMotion;

    /// <summary>自检运行判定，与 MainWindow.SelfCheckRun 同口径。</summary>
    private static bool SelfCheckRun =>
        Environment.GetCommandLineArgs().Skip(1).Any(arg => arg.StartsWith("--", StringComparison.Ordinal));

    /// <summary>
    /// 系统「减少动态效果」：对应 设置 → 辅助功能 → 视觉特效 → 动画效果
    /// （Windows 10 为 设置 → 轻松使用 → 显示 → 在 Windows 中播放动画）。
    /// 该开关即 SPI_GETCLIENTAREAANIMATION，注册表形态是
    /// HKCU\Control Panel\Desktop\UserPreferencesMask 的第 33 位
    /// （第 5 个字节的 0x02 位，字节下标从 0 计）。值缺失或长度不足
    /// 按「开启动画」处理（系统默认）。每次导航前读一次，用户改开关
    /// 不需要重启应用。
    /// </summary>
    public static bool SystemReducedMotion
    {
        get
        {
            try
            {
                using var key = Registry.CurrentUser.OpenSubKey(@"Control Panel\Desktop");
                var mask = key?.GetValue("UserPreferencesMask") as byte[];
                return mask is { Length: >= 5 } && (mask[4] & 0x02) == 0;
            }
            catch
            {
                // 读不到不拦正常使用的动画。
                return false;
            }
        }
    }

    /// <summary>设计语言的减速曲线，与 SmoothScroll / 页内动画同款。</summary>
    public static CubicEase CreateEase() =>
        new() { EasingMode = EasingMode.EaseOut };
}
