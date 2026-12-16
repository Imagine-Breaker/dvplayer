using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Input;
using System.Windows.Threading;

namespace DvPlayer.Controls;

/// <summary>
/// 凭据输入框：脱敏回显 + 眼睛图标切换查看。
///
/// 真实值始终在控件的 <see cref="Value"/> 字段里，显示层只承载显示文本：
/// 掩码态用 PasswordBox 按字符渲染圆点，明文态用 TextBox。保存一律读
/// <see cref="Value"/>，不读显示文本，所以「留空 = 不修改」的契约不受
/// 回显与查看切换影响；眼睛切换只换显示层，不改值，也不设二次验证门槛。
///
/// 掩码显示形态分两档：
/// - 普通凭据：按真实值长度等长圆点（PasswordBox 原生行为，值均可读回）；
/// - <see cref="FixedMask"/>（网盘 Cookie 这类长凭据）：固定圆点数，
///   不回显真实长度；用户一旦输入就按普通形态跟随新值。
///
/// 真实值与显示值分离：掩码态的显示文本可能是等长圆点（或固定圆点串），
/// 永远不作为保存来源；WPF 切页清空 PasswordBox 之类的显示层异动
/// 不会碰到 <see cref="Value"/>。
/// </summary>
[TemplatePart(Name = SecretBox.MaskPartName, Type = typeof(PasswordBox))]
[TemplatePart(Name = SecretBox.PlainPartName, Type = typeof(TextBox))]
[TemplatePart(Name = SecretBox.EyePartName, Type = typeof(Button))]
[TemplatePart(Name = SecretBox.EyeOpenPartName, Type = typeof(FrameworkElement))]
[TemplatePart(Name = SecretBox.EyeClosedPartName, Type = typeof(FrameworkElement))]
public class SecretBox : Control
{
    internal const string MaskPartName = "PART_Mask";
    internal const string PlainPartName = "PART_Plain";
    internal const string EyePartName = "PART_Eye";
    internal const string EyeOpenPartName = "PART_EyeOpen";
    internal const string EyeClosedPartName = "PART_EyeClosed";

    /// <summary>FixedMask 固定回显的圆点数：不泄露真实长度，也够读出「有值」。</summary>
    private const int FixedMaskDotCount = 12;

    private PasswordBox? _mask;
    private TextBox? _plain;
    private Button? _eye;
    private FrameworkElement? _eyeOpen;
    private FrameworkElement? _eyeClosed;

    /// <summary>正在程序化同步显示层：期间的控件变更事件不当作用户输入。</summary>
    private bool _syncing;
    /// <summary>当前显示层是明文（TextBox）。</summary>
    private bool _plainMode;
    /// <summary>FixedMask 回显生效中：框内是固定假圆点，真实值只在 Value 里。</summary>
    private bool _fixedEcho;
    /// <summary>最近一次 Value 变更来自用户输入：不要重置回显状态。</summary>
    private bool _userEdit;

    /// <summary>用户改动值（含清空）后冒泡触发；程序化赋值不触发。</summary>
    public static readonly RoutedEvent ValueChangedEvent = EventManager.RegisterRoutedEvent(
        nameof(ValueChanged), RoutingStrategy.Bubble, typeof(RoutedEventHandler), typeof(SecretBox));

    /// <summary>用户改动值（含清空）；保存方据此落盘，程序化赋值不触发。</summary>
    public event RoutedEventHandler ValueChanged
    {
        add => AddHandler(ValueChangedEvent, value);
        remove => RemoveHandler(ValueChangedEvent, value);
    }

    public static readonly DependencyProperty ValueProperty = DependencyProperty.Register(
        nameof(Value), typeof(string), typeof(SecretBox),
        new PropertyMetadata(string.Empty, OnValueChanged));

    /// <summary>
    /// 真实凭据值，保存时的唯一来源。程序化赋值会刷新显示层但不触发
    /// <see cref="ValueChanged"/>；显示层（圆点 / 明文）改了什么都不影响这里。
    /// </summary>
    public string Value
    {
        get => (string)GetValue(ValueProperty);
        set => SetValue(ValueProperty, value);
    }

    public static readonly DependencyProperty FixedMaskProperty = DependencyProperty.Register(
        nameof(FixedMask), typeof(bool), typeof(SecretBox),
        new PropertyMetadata(false, OnFixedMaskChanged));

    /// <summary>长凭据（网盘 Cookie 等）固定脱敏：掩码态显示固定圆点数，不回显真实长度。</summary>
    public bool FixedMask
    {
        get => (bool)GetValue(FixedMaskProperty);
        set => SetValue(FixedMaskProperty, value);
    }

    private string Current => Value ?? string.Empty;

    private static void OnValueChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        var box = (SecretBox)d;
        if (!box._userEdit)
        {
            // 程序化赋值（回显 / 清空）：FixedMask 且有值 → 进入固定回显态。
            box._fixedEcho = box.FixedMask && box.Current.Length > 0;
        }
        box._userEdit = false;
        box.SyncDisplay();
    }

    private static void OnFixedMaskChanged(DependencyObject d, DependencyPropertyChangedEventArgs e) =>
        ((SecretBox)d).SyncDisplay();

    public override void OnApplyTemplate()
    {
        base.OnApplyTemplate();

        if (_mask is not null)
        {
            _mask.PasswordChanged -= OnMaskPasswordChanged;
            _mask.GotKeyboardFocus -= OnMaskGotKeyboardFocus;
            _mask.PreviewMouseLeftButtonDown -= OnMaskPreviewMouseLeftButtonDown;
        }
        if (_plain is not null)
        {
            _plain.TextChanged -= OnPlainTextChanged;
        }
        if (_eye is not null)
        {
            _eye.Click -= OnEyeClick;
        }

        _mask = GetTemplateChild(MaskPartName) as PasswordBox;
        _plain = GetTemplateChild(PlainPartName) as TextBox;
        _eye = GetTemplateChild(EyePartName) as Button;
        _eyeOpen = GetTemplateChild(EyeOpenPartName) as FrameworkElement;
        _eyeClosed = GetTemplateChild(EyeClosedPartName) as FrameworkElement;

        if (_mask is not null)
        {
            _mask.PasswordChanged += OnMaskPasswordChanged;
            _mask.GotKeyboardFocus += OnMaskGotKeyboardFocus;
            _mask.PreviewMouseLeftButtonDown += OnMaskPreviewMouseLeftButtonDown;
        }
        if (_plain is not null)
        {
            _plain.TextChanged += OnPlainTextChanged;
        }
        if (_eye is not null)
        {
            _eye.Click += OnEyeClick;
        }

        SyncDisplay();
    }

    /// <summary>按 Value / 回显状态刷新显示层与眼睛图标；focus 为真时把焦点交给当前显示层。</summary>
    private void SyncDisplay(bool focus = false)
    {
        if (_mask is null || _plain is null)
        {
            // 模板还没套上：值已存在，套上模板时 OnApplyTemplate 会补一次同步。
            return;
        }

        _syncing = true;
        try
        {
            var text = Current;
            if (_plainMode)
            {
                if (_plain.Text != text)
                {
                    _plain.Text = text;
                }
                _plain.Visibility = Visibility.Visible;
                _mask.Visibility = Visibility.Collapsed;
            }
            else
            {
                var display = _fixedEcho ? new string('\u25CF', FixedMaskDotCount) : text;
                if (_mask.Password != display)
                {
                    _mask.Password = display;
                }
                _mask.Visibility = Visibility.Visible;
                _plain.Visibility = Visibility.Collapsed;
            }
            UpdateEye();
            if (focus)
            {
                if (_plainMode)
                {
                    _plain.Focus();
                }
                else
                {
                    _mask.Focus();
                }
            }
        }
        finally
        {
            _syncing = false;
        }
    }

    private void UpdateEye()
    {
        if (_eyeOpen is not null)
        {
            _eyeOpen.Visibility = _plainMode ? Visibility.Collapsed : Visibility.Visible;
        }
        if (_eyeClosed is not null)
        {
            _eyeClosed.Visibility = _plainMode ? Visibility.Visible : Visibility.Collapsed;
        }
        if (_eye is not null)
        {
            _eye.ToolTip = _plainMode ? "隐藏明文" : "显示明文";
        }
    }

    private void OnMaskPasswordChanged(object sender, RoutedEventArgs e)
    {
        if (_syncing || _mask is null)
        {
            return;
        }
        var text = _mask.Password;

        // WPF 切页时先清空 PasswordBox 再触发 Unloaded：无焦点时把非空值清成
        // 空串是离开页面的行为，不是用户输入，不能把真实值跟着清掉。
        if (text.Length == 0 && !_mask.IsKeyboardFocused && Current.Length > 0)
        {
            return;
        }

        if (_fixedEcho)
        {
            // 固定回显的圆点是假显示：用户一输入就当作替换整段。
            // 光标没全选时在圆点串首 / 尾接着输入的情况，把假圆点从对应端
            // 剥掉，避免假字符混进真实值。
            _fixedEcho = false;
            if (text.Length > FixedMaskDotCount)
            {
                var dots = new string('\u25CF', FixedMaskDotCount);
                if (text.StartsWith(dots, StringComparison.Ordinal))
                {
                    text = text[FixedMaskDotCount..];
                }
                else if (text.EndsWith(dots, StringComparison.Ordinal))
                {
                    text = text[..^FixedMaskDotCount];
                }
            }
        }

        _userEdit = true;
        Value = text;
        RaiseEvent(new RoutedEventArgs(ValueChangedEvent, this));
    }

    private void OnPlainTextChanged(object sender, TextChangedEventArgs e)
    {
        if (_syncing || _plain is null)
        {
            return;
        }
        // TextBox 没有 PasswordBox 那种切页清空行为，不需要焦点守卫。
        _userEdit = true;
        Value = _plain.Text;
        RaiseEvent(new RoutedEventArgs(ValueChangedEvent, this));
    }

    private void OnMaskGotKeyboardFocus(object sender, KeyboardFocusChangedEventArgs e) =>
        SelectAllMaskIfEchoing();

    private void OnMaskPreviewMouseLeftButtonDown(object sender, MouseButtonEventArgs e) =>
        SelectAllMaskIfEchoing();

    /// <summary>
    /// 固定回显态下框内是假圆点，光标位置没有意义：焦点进入 / 点击时整段选中，
    /// 输入或粘贴即替换整段。放到调度器里跑，等这次点击的光标落位处理完再选，
    /// 选中才不会被随后的光标放置收起。
    /// </summary>
    private void SelectAllMaskIfEchoing()
    {
        if (_mask is null || !_fixedEcho || _plainMode)
        {
            return;
        }
        Dispatcher.BeginInvoke(new Action(() =>
        {
            if (_mask is not null && _fixedEcho && !_plainMode)
            {
                _mask.SelectAll();
            }
        }), DispatcherPriority.Input);
    }

    /// <summary>眼睛切换：只换显示层（掩码 ↔ 明文），不改 Value。</summary>
    private void OnEyeClick(object sender, RoutedEventArgs e)
    {
        _plainMode = !_plainMode;
        SyncDisplay(focus: true);
    }
}