using System.Windows;
using System.Windows.Controls.Primitives;
using System.Windows.Input;
using System.Windows.Media;
using DvPlayer.Controls;

namespace DvPlayer.Dialogs;

/// <summary>
/// 深色输入框：给「我的媒体」里改显示名用。
///
/// 返回空字符串表示恢复服务器原名；取消返回 <c>null</c>。
/// </summary>
public partial class RenameLibraryDialog : Window
{
    public RenameLibraryDialog()
    {
        InitializeComponent();
    }

    /// <summary>确认返回新别名（空 = 恢复原名）；取消返回 null。</summary>
    public static string? Ask(Window? owner, string displayTitle, string originalTitle, string alias)
    {
        var dialog = new RenameLibraryDialog();
        dialog.TitleText.Text = $"重命名「{displayTitle}」";
        dialog.OriginalText.Text = $"服务器原名：{originalTitle}";
        dialog.AliasBox.Text = alias;
        // 占位显示服务器原名：清空输入框即恢复原名（与下方说明文字同义）。
        InputHint.SetText(dialog.AliasBox, originalTitle);

        if (owner is not null && !ReferenceEquals(owner, dialog))
        {
            dialog.Owner = owner;
        }

        dialog.Loaded += (_, _) =>
        {
            dialog.AliasBox.Focus();
            dialog.AliasBox.SelectAll();
        };

        return dialog.ShowDialog() == true ? dialog.AliasBox.Text.Trim() : null;
    }

    /// <summary>截图巡检用：带示例数据非模态打开（Ask 走 ShowDialog 会卡住截图流程）。
    /// 别名留空，便于核对占位提示与输入框尺寸。</summary>
    public static RenameLibraryDialog ShowForShot(Window? owner)
    {
        var dialog = new RenameLibraryDialog();
        dialog.TitleText.Text = "重命名「我的媒体库」";
        dialog.OriginalText.Text = "服务器原名：我的媒体库";
        dialog.AliasBox.Text = "";
        InputHint.SetText(dialog.AliasBox, "我的媒体库");
        if (owner is not null && !ReferenceEquals(owner, dialog))
        {
            dialog.Owner = owner;
        }
        dialog.Show();
        return dialog;
    }

    private void OnSaveClick(object sender, RoutedEventArgs e) => DialogResult = true;

    private void OnRestoreClick(object sender, RoutedEventArgs e)
    {
        AliasBox.Text = "";
        DialogResult = true;
    }

    private void OnCancelClick(object sender, RoutedEventArgs e) => DialogResult = false;

    private void OnWindowMouseDown(object sender, MouseButtonEventArgs e)
    {
        if (e.ChangedButton != MouseButton.Left)
        {
            return;
        }

        // 点按钮 / 输入框时不能拖窗口，否则一次点击会被 DragMove 吃掉。
        if (e.OriginalSource is DependencyObject source &&
            (InsideButton(source) || InsideInput(source)))
        {
            return;
        }

        try
        {
            DragMove();
        }
        catch (InvalidOperationException)
        {
            // 快速点击时鼠标已经抬起，忽略。
        }
    }

    private static bool InsideButton(DependencyObject? node)
    {
        while (node is not null)
        {
            if (node is ButtonBase)
            {
                return true;
            }

            node = VisualTreeHelper.GetParent(node);
        }

        return false;
    }

    private static bool InsideInput(DependencyObject? node)
    {
        while (node is not null)
        {
            if (node is TextBoxBase or ToggleButton)
            {
                return true;
            }

            node = VisualTreeHelper.GetParent(node);
        }

        return false;
    }
}
