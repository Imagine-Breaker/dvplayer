using System.Collections.Generic;
using System.Linq;

namespace DvPlayer.Services;

/// <summary>
/// 详情页背景图派生：选中的季有自己的横版图（backdrop）才换季图；
/// 没有就保持剧级现状（剧 backdrop ?? 海报兜底），与主流客户端一致。
/// 网络首载、缓存命中重进、显式切季三个入口都从这里派生，单一口径。
/// 纯函数，可单测（DvPlayer.CollageTests）。
/// </summary>
public static class DetailBackground
{
    /// <summary>横版图背景的解码宽度（与原 backdrop 口径一致）。</summary>
    public const int BackdropWidth = 1920;

    /// <summary>海报兜底的解码宽度（与原模糊背景口径一致）。</summary>
    public const int PosterWidth = 1280;

    /// <summary>
    /// 返回背景路径与解码宽度；完全没图时路径为 null。
    /// 季的 backdrop 非空白才算有；选中季 id 不在季列表里（或没选季）时落剧级。
    /// </summary>
    public static (string? Path, int Width) Resolve(
        MediaDetailDto? detail,
        IReadOnlyList<MediaItemDto>? seasons,
        string? currentSeasonId)
    {
        var season = currentSeasonId is { Length: > 0 } id
            ? seasons?.FirstOrDefault(s => s.Id == id)
            : null;

        var seasonBackdrop = season?.BackdropPath;
        if (!string.IsNullOrWhiteSpace(seasonBackdrop))
        {
            return (seasonBackdrop, BackdropWidth);
        }

        var detailBackdrop = detail?.BackdropPath;
        if (!string.IsNullOrWhiteSpace(detailBackdrop))
        {
            return (detailBackdrop, BackdropWidth);
        }

        var poster = detail?.PosterPath;
        return string.IsNullOrWhiteSpace(poster) ? (null, 0) : (poster, PosterWidth);
    }
}