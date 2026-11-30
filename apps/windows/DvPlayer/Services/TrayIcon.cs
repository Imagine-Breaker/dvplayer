using System.Runtime.InteropServices;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Controls.Primitives;
using System.Windows.Interop;

namespace DvPlayer.Services;

/// <summary>
/// 系统托盘图标：直接用 Shell_NotifyIcon 加一个消息窗，不引 WinForms
/// （发布包是自包含的，WinForms 要多带十几 MB）。
///
/// 图标常驻时不拦任何操作：左键单击 / 双击显示主界面，右键弹应用自己的
/// 深色菜单（显示主界面 / 退出）。
/// </summary>
internal sealed class TrayIcon : IDisposable
{
    private const int TrayMessage = 0x8000 + 1;

    private const int WM_LBUTTONUP = 0x0202;
    private const int WM_LBUTTONDBLCLK = 0x0203;
    private const int WM_RBUTTONUP = 0x0205;

    private const int NIM_ADD = 0x0;
    private const int NIM_DELETE = 0x2;
    private const int NIF_MESSAGE = 0x1;
    private const int NIF_ICON = 0x2;
    private const int NIF_TIP = 0x4;

    /// <summary>系统默认应用图标（IDI_APPLICATION），提取不到 exe 图标时兜底。</summary>
    private static readonly IntPtr DefaultAppIcon = new(32512);

    private const int HWND_MESSAGE = -3;

    [StructLayout(LayoutKind.Sequential)]
    private struct RECT
    {
        public int Left;
        public int Top;
        public int Right;
        public int Bottom;
    }

    [StructLayout(LayoutKind.Sequential)]
    private struct NOTIFYICONIDENTIFIER
    {
        public int cbSize;
        public IntPtr hWnd;
        public int uID;
        public Guid guidItem;
    }

    [StructLayout(LayoutKind.Sequential, CharSet = CharSet.Unicode)]
    private struct NOTIFYICONDATA
    {
        public int cbSize;
        public IntPtr hWnd;
        public int uID;
        public int uFlags;
        public int uCallbackMessage;
        public IntPtr hIcon;

        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 128)]
        public string szTip;

        public int dwState;
        public int dwStateMask;

        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 256)]
        public string szInfo;

        public int uVersion;

        [MarshalAs(UnmanagedType.ByValTStr, SizeConst = 64)]
        public string szInfoTitle;

        public int dwInfoFlags;
        public Guid guidItem;
        public IntPtr hBalloonIcon;
    }

    [DllImport("shell32.dll", CharSet = CharSet.Unicode, SetLastError = true)]
    private static extern bool Shell_NotifyIcon(int message, ref NOTIFYICONDATA data);

    /// <summary>从 exe / 文件里取出图标资源；LoadImage 只认 .ico / .bmp 文件，不能直接给 exe。</summary>
    [DllImport("shell32.dll", CharSet = CharSet.Unicode)]
    private static extern uint ExtractIconEx(string file, int index, out IntPtr large, out IntPtr small,
        uint count);

    [DllImport("user32.dll")]
    private static extern IntPtr LoadIcon(IntPtr instance, IntPtr name);

    [DllImport("shell32.dll")]
    private static extern int Shell_NotifyIconGetRect(ref NOTIFYICONIDENTIFIER identifier, out RECT rect);

    [DllImport("user32.dll", SetLastError = true)]
    private static extern bool DestroyIcon(IntPtr icon);

    private readonly HwndSource _source;
    private readonly ContextMenu _menu;
    private readonly bool _ownsIcon;
    private NOTIFYICONDATA _data;
    private bool _disposed;

    /// <summary>左键单击 / 双击 / 菜单里的「显示主界面」。</summary>
    public event Action? ShowRequested;

    /// <summary>菜单里的「退出」。</summary>
    public event Action? ExitRequested;

    public TrayIcon(string tooltip)
    {
        // 只收消息的隐藏窗口：Shell_NotifyIcon 的回调都发到它。
        var parameters = new HwndSourceParameters("DvPlayerTrayIcon")
        {
            WindowStyle = 0,
            ParentWindow = new IntPtr(HWND_MESSAGE),
        };
        _source = new HwndSource(parameters);
        _source.AddHook(WndProc);

        _menu = new ContextMenu
        {
            // 应用里的右键菜单都用这套深色模板（AppTheme 只有显式 x:Key 样式，
            // 不套就会落到 WPF-UI / 系统的浅色默认模板）。
            Style = (Style)Application.Current.FindResource("DarkContextMenu"),
        };
        var show = new MenuItem
        {
            Header = "显示主界面",
            Style = (Style)Application.Current.FindResource("DarkMenuItem"),
        };
        show.Click += (_, _) => ShowRequested?.Invoke();
        var exit = new MenuItem
        {
            Header = "退出",
            Style = (Style)Application.Current.FindResource("DarkMenuItem"),
        };
        exit.Click += (_, _) => ExitRequested?.Invoke();
        _menu.Items.Add(show);
        _menu.Items.Add(new Separator
        {
            Style = (Style)Application.Current.FindResource("DarkMenuSeparator"),
        });
        _menu.Items.Add(exit);

        var (icon, ownsIcon) = LoadAppIcon();
        _ownsIcon = ownsIcon;

        _data = new NOTIFYICONDATA
        {
            cbSize = Marshal.SizeOf<NOTIFYICONDATA>(),
            hWnd = _source.Handle,
            uID = 1,
            uFlags = NIF_MESSAGE | NIF_ICON | NIF_TIP,
            uCallbackMessage = TrayMessage,
            hIcon = icon,
            szTip = tooltip.Length > 127 ? tooltip[..127] : tooltip,
            szInfo = string.Empty,
            szInfoTitle = string.Empty,
        };

        if (!Shell_NotifyIcon(NIM_ADD, ref _data))
        {
            Trace.Write($"tray icon add failed error={Marshal.GetLastWin32Error()}");
        }
    }

    /// <summary>
    /// exe 里嵌的图标（csproj 的 ApplicationIcon）。hIcon 为 0 时通知区域那边
    /// 就是一块空白，所以拿不到也要退回系统默认图标。
    /// </summary>
    private static (IntPtr Icon, bool Owns) LoadAppIcon()
    {
        var path = Environment.ProcessPath;
        if (!string.IsNullOrEmpty(path) &&
            ExtractIconEx(path, 0, out var large, out var small, 1) > 0)
        {
            if (small != IntPtr.Zero)
            {
                if (large != IntPtr.Zero)
                {
                    DestroyIcon(large);
                }

                return (small, true);
            }

            if (large != IntPtr.Zero)
            {
                return (large, true);
            }
        }

        Trace.Write("tray icon fallback to default");
        // LoadIcon 的共享图标不能 DestroyIcon。
        return (LoadIcon(IntPtr.Zero, DefaultAppIcon), false);
    }

    /// <summary>巡检用：问系统这个图标在通知区域的实际位置（拿不到就是没显示）。</summary>
    public string TrayRectForTest()
    {
        var identifier = new NOTIFYICONIDENTIFIER
        {
            cbSize = Marshal.SizeOf<NOTIFYICONIDENTIFIER>(),
            hWnd = _data.hWnd,
            uID = _data.uID,
        };
        var hr = Shell_NotifyIconGetRect(ref identifier, out var rect);
        return hr == 0
            ? $"rect={rect.Left},{rect.Top} {rect.Right - rect.Left}x{rect.Bottom - rect.Top}"
            : $"missing hr=0x{hr:X8} ownIcon={_ownsIcon}";
    }

    private IntPtr WndProc(IntPtr hwnd, int message, IntPtr wParam, IntPtr lParam, ref bool handled)
    {
        if (message != TrayMessage)
        {
            return IntPtr.Zero;
        }

        // 低 16 位是鼠标消息；高 16 位是图标 id（这里只有一个）。
        var mouse = (int)(lParam.ToInt64() & 0xFFFF);
        switch (mouse)
        {
            case WM_LBUTTONUP:
            case WM_LBUTTONDBLCLK:
                ShowRequested?.Invoke();
                handled = true;
                break;

            case WM_RBUTTONUP:
                OpenMenu();
                handled = true;
                break;
        }

        return IntPtr.Zero;
    }

    private void OpenMenu()
    {
        _menu.Placement = PlacementMode.MousePoint;
        _menu.IsOpen = true;
    }

    /// <summary>巡检用：走一遍右键菜单（和托盘右键同一个入口）。</summary>
    public ContextMenu MenuForShot => _menu;

    public void OpenMenuForTest() => OpenMenu();

    public void Dispose()
    {
        if (_disposed)
        {
            return;
        }

        _disposed = true;
        _menu.IsOpen = false;
        Shell_NotifyIcon(NIM_DELETE, ref _data);
        if (_ownsIcon && _data.hIcon != IntPtr.Zero)
        {
            DestroyIcon(_data.hIcon);
        }

        _source.RemoveHook(WndProc);
        _source.Dispose();
    }
}
