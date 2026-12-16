using System.Text.Json;

namespace DvPlayer.Views;

/// <summary>
/// 顶栏源胶囊下钻到某个库 / 快捷文件夹时的入口。
/// 首页自己的打开路径（ShowLibraryAsync / ShowCatalog）都在私有成员里，
/// 这里只做「先保证首页数据在，再走同一条路」，不另建一套渲染。
/// </summary>
public partial class LibrariesPage
{
    /// <summary>打开服务端的某个库：首页的库清单可能还没拉完。</summary>
    internal async Task OpenServerLibraryAsync(string libraryId)
    {
        SelectMediaTab();
        if (_libraries.All(library => library.Id != libraryId))
        {
            await LoadOverviewAsync().ConfigureAwait(true);
        }

        if (_libraries.All(library => library.Id != libraryId))
        {
            FlashStatus("媒体库还没准备好，请稍后重试");
            return;
        }

        await ShowLibraryAsync(libraryId).ConfigureAwait(true);
    }

    /// <summary>打开网盘媒体库：和首页点库卡共用 ShowCatalog。</summary>
    internal void OpenCatalogLibraryFromNav(string sourceId, long libraryId, string? title = null)
    {
        _initialScopeOpened = true;
        _catalogScope = sourceId;
        EnsureHomeScope(sourceId);
        OpenCatalogLibrary(libraryId, title);
    }

    /// <summary>打开网盘的某个固定文件夹（快捷入口）：直接以该节点为根开浏览器。</summary>
    internal void OpenCloudNodeFromNav(string sourceId, JsonElement node)
    {
        _initialScopeOpened = true;
        _catalogScope = sourceId;
        EnsureHomeScope(sourceId);
        OpenCloudBrowser(node);
    }
}
