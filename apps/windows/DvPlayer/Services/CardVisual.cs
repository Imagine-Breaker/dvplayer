using System.ComponentModel;
using System.Text.Json.Serialization;
using System.Windows;
using System.Windows.Media;
using System.Windows.Media.Imaging;

namespace DvPlayer.Services;

/// <summary>
/// 卡片/缩略图的底图：先用渐变占位，海报下载完成后换成真图。
/// 用 ImageBrush 当 Border 的背景，圆角裁剪才正常。
/// </summary>
public abstract class CardVisual : INotifyPropertyChanged
{
    private Brush _background = Brushes.DimGray;
    private Visibility _placeholderVisibility = Visibility.Visible;

    public event PropertyChangedEventHandler? PropertyChanged;

    [JsonIgnore]
    public Brush Background
    {
        get => _background;
        protected set
        {
            _background = value;
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(Background)));
        }
    }

    /// <summary>没有海报时显示首字占位。</summary>
    [JsonIgnore]
    public Visibility PlaceholderVisibility
    {
        get => _placeholderVisibility;
        protected set
        {
            _placeholderVisibility = value;
            PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(nameof(PlaceholderVisibility)));
        }
    }

    /// <summary>
    /// v3 氛围卡的宽高比（宽 / 高）：图居中不裁切 + 同源模糊铺底，
    /// 继续观看 / 每日推荐这类横卡用。null = 裁切铺满（媒体库竖版海报）。
    /// </summary>
    protected virtual double? AmbientAspect => null;

    private BitmapSource? _ambientTile;
    private BitmapSource? _ambientFull;

    /// <summary>氛围卡铺底层：32px 低清图，模板里 Stretch=Fill 线性放大 = 模糊。</summary>
    [JsonIgnore]
    public BitmapSource? AmbientTile
    {
        get => _ambientTile;
        private set
        {
            _ambientTile = value;
            Raise(nameof(AmbientTile));
        }
    }

    /// <summary>氛围卡主体层：原图，模板里 Stretch=Uniform 居中。</summary>
    [JsonIgnore]
    public BitmapSource? AmbientFull
    {
        get => _ambientFull;
        private set
        {
            _ambientFull = value;
            Raise(nameof(AmbientFull));
        }
    }

    public void UseGradient(string key) => Background = Palette.GradientFor(key);

    /// <summary>派生类改了绑定属性后叫一声。</summary>
    protected void Raise(string name) =>
        PropertyChanged?.Invoke(this, new PropertyChangedEventArgs(name));

    [JsonIgnore]
    public string ArtworkStatus { get; private set; } = "暂无封面";
    private int _artworkGeneration;

    public Task ApplyPosterAsync(string? posterPath) => ApplyPosterAsync(posterPath, null);

    public async Task ApplyPosterAsync(string? posterPath, string? fallback)
    {
        var generation = ++_artworkGeneration;
        if (string.IsNullOrWhiteSpace(posterPath)) posterPath = fallback;
        if (string.IsNullOrWhiteSpace(posterPath)) return;
        ArtworkStatus = "正在加载封面";
        Raise(nameof(ArtworkStatus));
        var bitmap = await PosterLoader.LoadAsync(posterPath).ConfigureAwait(true);
        if (generation != _artworkGeneration) return;
        if (bitmap is null && !string.IsNullOrWhiteSpace(fallback) && fallback != posterPath)
            bitmap = await PosterLoader.LoadAsync(fallback).ConfigureAwait(true);
        if (generation != _artworkGeneration) return;
        if (bitmap is null)
        {
            ArtworkStatus = "封面加载失败";
            Raise(nameof(ArtworkStatus));
            return;
        }
        ApplyBitmap(bitmap);
    }

    /// <summary>图已拿到（走自己的下载器时用），按 AmbientAspect 决定画面风格。</summary>
    protected void ApplyBitmap(BitmapSource bitmap)
    {
        if (AmbientAspect is not null)
        {
            // 两层 Image 方案（同 mac AmbientArtwork）：低清铺底 + 原图居中。
            AmbientTile = AmbientCard.Tile(bitmap);
            AmbientFull = bitmap;
        }
        else
        {
            var brush = new ImageBrush(bitmap) { Stretch = Stretch.UniformToFill };
            brush.Freeze();
            Background = brush;
        }

        PlaceholderVisibility = Visibility.Collapsed;
    }
}
