namespace DvPlayer.Services;

/// <summary>
/// 「继续观看」记录进详情的入口 id（首页 / 记录页共用；纯判定，方便单测）。
/// macOS 的参照实现是 <c>AppState.continueDetailId(for:)</c>，两端语义必须一致。
///
/// 单集 / 季记录（带集号或季号）：parentId 是它所在的季 / 剧，优先跟着上溯，
/// 详情页会上溯到整部剧并默认选中那一季；没有 parentId 才退回 seriesId。
/// 电影 / 单视频等其余记录不能跟 parentId——Emby 等源的 ParentId 恒为条目
/// 所在的库 / 目录（如「电影」库根），跟过去进的是目录浏览器，看起来就是
/// 「点继续观看跳到了媒体库列表」；这类记录取它自己。
/// </summary>
public static class ContinueDetailTarget
{
    /// <summary>详情页入口 id：单集 / 季跟季 / 剧父级上溯，电影等取记录自己。</summary>
    public static string For(PlayRecordDto record)
    {
        if ((record.EpisodeNumber ?? 0) > 0 || (record.SeasonNumber ?? 0) > 0)
        {
            if (record.ParentId is { Length: > 0 } parentId)
            {
                return parentId;
            }

            if (record.SeriesId is { Length: > 0 } seriesId)
            {
                return seriesId;
            }
        }

        return record.ItemId;
    }
}