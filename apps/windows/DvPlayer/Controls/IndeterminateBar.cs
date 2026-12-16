using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Media;
using System.Windows.Media.Animation;

namespace DvPlayer.Controls;

// 不确定进度条：细轨道 + 强调色滑块往复滑动，用于没有总数的工作。
public sealed class IndeterminateBar : Grid
{
    private readonly Border _thumb;
    private readonly TranslateTransform _shift = new();

    public IndeterminateBar()
    {
        Height = 2;
        ClipToBounds = true;
        IsHitTestVisible = false;
        Visibility = Visibility.Collapsed;

        var track = new Border { CornerRadius = new CornerRadius(1) };
        track.SetResourceReference(Border.BackgroundProperty, "HairlineBrush");

        _thumb = new Border
        {
            Width = 120,
            Height = 2,
            CornerRadius = new CornerRadius(1),
            HorizontalAlignment = HorizontalAlignment.Left,
            RenderTransform = _shift,
        };
        _thumb.SetResourceReference(Border.BackgroundProperty, "AccentBrush");

        Children.Add(track);
        Children.Add(_thumb);
        Loaded += (_, _) => { if (_active) Start(); };
    }

    private bool _active;

    public bool Active
    {
        get => _active;
        set
        {
            if (_active == value)
            {
                return;
            }
            _active = value;
            Visibility = value ? Visibility.Visible : Visibility.Collapsed;
            if (value)
            {
                if (IsLoaded)
                {
                    Start();
                }
            }
            else
            {
                _shift.BeginAnimation(TranslateTransform.XProperty, null);
            }
        }
    }

    private void Start()
    {
        var width = ActualWidth;
        if (width <= 1)
        {
            return;
        }
        var thumb = Math.Min(160, width * 0.34);
        _thumb.Width = thumb;
        var animation = new DoubleAnimation(-thumb, width, TimeSpan.FromMilliseconds(1500))
        {
            RepeatBehavior = RepeatBehavior.Forever,
            EasingFunction = new SineEase { EasingMode = EasingMode.EaseInOut },
        };
        _shift.BeginAnimation(TranslateTransform.XProperty, animation);
    }

    protected override void OnRenderSizeChanged(SizeChangedInfo sizeInfo)
    {
        base.OnRenderSizeChanged(sizeInfo);
        if (_active)
        {
            Start();
        }
    }
}
