using System.Collections.Generic;
using System.Linq;
using System.Text.Json;

namespace DvPlayer.Services;

public sealed partial class MediaCore
{
    public ApiResult<List<ItemSourceDto>> ItemSources(string itemId, bool currentOnly = false)
    {
        currentOnly |= AppServices.Instance.Settings.DisableCrossSource;
        var ptr = currentOnly ? dv_hub_current_versions(_handle, itemId) : dv_hub_item_sources(_handle, itemId);
        var result = Read(ptr, root => root.Deserialize<List<ItemSourceDto>>(Json) ?? new());
        if (!currentOnly && result.Ok && result.Data is { Count: > 0 } rows &&
            AppServices.Instance.Connections.Any(c => c.Kind is "plex" or "emby" or "jellyfin" or "fnos"))
        {
            var detail = ItemDetail(itemId);
            if (detail.Ok && detail.Data is { Kind: "movie" } movie)
                VersionCache.IncludeOffline(InstanceId, movie, rows);
        }
        return result;
    }
}
