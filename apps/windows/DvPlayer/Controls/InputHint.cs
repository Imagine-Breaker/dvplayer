using System.Windows;

namespace DvPlayer.Controls;

/// <summary>
/// 输入框占位提示。WPF 的 TextBox / PasswordBox 没有原生 placeholder，
/// 在输入框上写 <c>controls:InputHint.Text="…"</c>，内容为空时框内叠加
/// 一层淡色提示文字，开始输入即消失；配色与顶栏搜索框、库目录搜索的
/// 既有占位做法（叠 TextBlock + 空值触发）一致，只是收进共享样式模板，
/// 各个输入框不必再各自包一层 Grid。
/// </summary>
public static class InputHint
{
    public static readonly DependencyProperty TextProperty =
        DependencyProperty.RegisterAttached(
            "Text", typeof(string), typeof(InputHint),
            new PropertyMetadata(string.Empty));

    public static string GetText(DependencyObject obj) => (string)obj.GetValue(TextProperty);

    public static void SetText(DependencyObject obj, string value) => obj.SetValue(TextProperty, value);
}