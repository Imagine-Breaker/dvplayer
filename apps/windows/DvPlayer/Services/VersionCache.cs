namespace DvPlayer.Services;

/// <summary>仅记住本次运行实际发现过的服务端版本。断网可显示来源，不能据此播放。</summary>
internal static class VersionCache
{
    private readonly record struct Key(string Source, string? Tmdb, string? Imdb, string? Year);
    private static readonly Dictionary<Key, (long At, ItemSourceDto[] Rows)> Recent = new();
    private static readonly Dictionary<string, SourceConfig> Servers = new();
    private static int _generation;

    public static void Bind(int generation, List<SourceConfig> configs)
    {
        lock (Recent)
        {
            _generation = generation;
            foreach (var key in Recent.Keys.ToArray())
                if (!Servers.TryGetValue(key.Source, out var old) || !configs.Contains(old)) Recent.Remove(key);
            Servers.Clear();
            foreach (var config in configs.Where(c => c.Kind is "plex" or "emby" or "jellyfin" or "fnos"))
                Servers[config.Id] = config;
        }
    }

    public static void IncludeOffline(int generation, MediaDetailDto movie, List<ItemSourceDto> rows)
    {
        if (string.IsNullOrWhiteSpace(movie.TmdbId) && string.IsNullOrWhiteSpace(movie.ImdbId)) return;
        var year = movie.ReleaseDate is { Length: >= 4 } date ? date[..4] : null;
        var now = Environment.TickCount64;
        var connections = AppServices.Instance.Connections;
        lock (Recent)
        {
            if (generation != _generation) return;
            foreach (var connection in connections)
            {
                if (!Servers.ContainsKey(connection.Id)) continue;
                var key = new Key(connection.Id, movie.TmdbId, movie.ImdbId, year);
                if (connection.Ok)
                {
                    var found = rows.Where(r => r.SourceId == connection.Id && r.Available).Take(32).ToArray();
                    if (found.Length == 0) { Recent.Remove(key); continue; }
                    if (Recent.Count >= 128) Recent.Remove(Recent.MinBy(x => x.Value.At).Key);
                    Recent[key] = (now, found);
                }
                else if (!connection.Connecting && connection.Error is { } error &&
                         (error.Contains("timeout", StringComparison.OrdinalIgnoreCase) || error.Contains("超时") ||
                          error.Contains("连接被拒绝") || error.Contains("网络不可用")) &&
                         Recent.TryGetValue(key, out var cached) && now - cached.At < 30 * 60 * 1000)
                {
                    foreach (var row in cached.Rows)
                        if (!rows.Any(r => r.ItemId == row.ItemId))
                            rows.Add(row with { Available = false, Label = "离线，请重新连接", Progress = 0 });
                }
                else if (!connection.Connecting) Recent.Remove(key);
            }
        }
    }
}
