using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace DvPlayer.Services;

/// <summary>
/// v3 卡片画面（对齐 macOS AmbientArtwork）：海报居中不裁切 + 同源图模糊铺底。
/// 成品是「低清 32px 图 + 原图」两层位图，模板里两个 Image 各管一层：
/// 低清图 <c>UniformToFill</c> 等比裁切铺满（别用 Fill，横竖比会被拉歪），
/// 再叠 <c>BlurEffect</c> 真高斯模糊（半径 48，同 mac 的 blur radius）。
/// 只靠低清图线性放大是「插值糊」，能看出条块，用户报过不够糊（2026-12-02）。
/// 不用 RenderTargetBitmap 预合成——实测 DrawingContext.DrawImage(BitmapSource)
/// 在 RTB 管线里不生效。
/// </summary>
public static class AmbientCard
{
    /// <summary>低清铺底层：整图压到 32px 宽（等比，别把横竖比拉歪）。</summary>
    public static BitmapSource Tile(BitmapSource source)
    {
        var scale = 32.0 / source.PixelWidth;
        var tile = new TransformedBitmap(source, new ScaleTransform(scale, scale));
        tile.Freeze();
        return tile;
    }
}
