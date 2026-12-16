namespace DvPlayer.Services;

/// <summary>
/// 起播点裁决与进度上报保护（纯函数，不碰 WPF / 核心，可单测）。
/// 与 macOS 的 <c>ResumeGuard</c> 同构，语义对齐 Android 的续播取法：
///
/// 1. 显式起播点优先：「继续观看」类显式续播入口（底条 / Hero / 右键「播放」/
///    观看记录页底条）把记录里的位置作为显式起播点传下来，**不受**
///    「从上次位置继续」开关门控——那个开关只约束「从媒体库 / 详情点开时
///    要不要按服务端续播点自动续播」这条兜底链；
/// 2. 片尾守卫对所有起播点生效：起点落在片尾（>= 时长 - 1 秒）就从头放，
///    防 mpv 一加载就 EOF（看完的集照播会当场关窗、剧集会立刻跳下一集）。
///    显式续播点同样适用，与 Android「停在片尾就从头放」同意图；
/// 3. 进度上报只增不减：服务端续播点取「起播那一刻的位置」与「本次会话
///    上报过的最大位置」里较晚的一个（<see cref="PlaybackReportFloor"/>），
///    从头看 / 回退后关窗不会把更大的已有续播点洗成小位置（丢失不可逆）。
///    「移除记录 / 标记未看」等显式重置走各自的核心接口，不受此约束。
/// </summary>
public static class PlaybackStart
{
    /// <summary>续播点小于这个秒数就从头发（片头通常几十秒）。</summary>
    public const long ResumeThresholdSeconds = 5;

    /// <summary>
    /// 裁决起播点。<paramref name="startOverride"/> 非空时以它为准（详情页
    /// 「重头看」传 0，显式续播入口传记录位置），否则按「从上次位置继续」
    /// 开关 + 阈值取服务端续播点。
    /// </summary>
    public static double Resolve(PlaySourceDto source, double? startOverride, bool resumeEnabled)
    {
        var start = startOverride
            ?? (resumeEnabled && source.PositionSeconds >= ResumeThresholdSeconds
                ? source.PositionSeconds
                : 0);

        // 片尾守卫：起点落在片尾就从头放。显式续播点也适用——记录停在片尾
        // 的条目照播会一加载就 EOF。「重头看」的 0 不受影响（0 从头放）。
        if (start > 0 && source.DurationSeconds > 0 &&
            start >= source.DurationSeconds - 1)
        {
            start = 0;
        }

        return start;
    }
}

/// <summary>
/// 进度上报地板：服务端续播点只增不减（取较晚者）。
/// 每个条目起播 / 切集时重置为起播那一刻的服务端位置；会话内地板只随上报
/// 位置前进，从头看、回退后关窗都不会把更大的已有续播点写小。
/// </summary>
public sealed class PlaybackReportFloor
{
    private double _floor;

    /// <summary>新条目起播 / 切集时调用：地板重置为起播那一刻的服务端位置。</summary>
    public void Reset(double serverPositionSeconds)
    {
        _floor = Math.Max(0, serverPositionSeconds);
    }

    /// <summary>
    /// 夹取要上报的位置：低于地板就报地板本身（等于不写回退值），
    /// 同时让地板前进，保证会话内单调不减。
    /// </summary>
    public double Clamp(double position)
    {
        _floor = Math.Max(_floor, position);
        return _floor;
    }
}