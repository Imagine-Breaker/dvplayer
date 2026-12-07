using System.Runtime.InteropServices;
using System.Threading;
using System.Windows;

namespace DvPlayer;

public partial class App : Application
{
    /// <summary>
    /// 第二个实例唤起已运行实例用的窗口消息。注册成同一个字符串，
    /// 两边拿到同一个消息号（广播给所有顶层窗口）。
    /// </summary>
    internal static readonly int ActivateMessage =
        RegisterWindowMessage("DvPlayer.ActivateMainWindow");

    private static readonly IntPtr BroadcastHandle = new(0xFFFF); // HWND_BROADCAST

    /// <summary>单实例互斥；带 -- 的自检不参与，所以可能为 null。</summary>
    private Mutex? _instanceMutex;

    protected override void OnStartup(StartupEventArgs e)
    {
        base.OnStartup(e);

        // Emby / Jellyfin 认证头要带设备名和应用版本：建源之前注入。
        Services.MediaCore.SetClientInfo(
            "Windows",
            System.Reflection.Assembly.GetExecutingAssembly().GetName().Version?.ToString(3) ?? "");

        // 单实例：双击第二次时把已经在跑的那个叫出来（可能在托盘里），
        // 不要多开一个主窗口和托盘图标。带 -- 的自检不参与——远程回归
        // 会连续跑，不能被上一个实例挡掉。
        if (!IsSelfCheckRun(e.Args))
        {
            _instanceMutex = new Mutex(true, @"Local\DvPlayer.SingleInstance", out var created);
            if (!created)
            {
                // 这里直接退出进程，不要走 Shutdown()：后者返回后 WPF 仍会按
                // StartupUri 建一次主窗（于是又多一个窗口实例，还会写隐藏日志）。
                Services.Trace.Write("single instance: already running, activating it");
                NotifyRunningInstance();
                Environment.Exit(0);
            }

            Services.Trace.Write("single instance: owner");
        }

        // 外观要在主窗口解析 XAML 之前定下来：--appearance / --accent 只影响这次运行
        // （截图自检用），不写回设置。色板换不起来也别让程序起不来。
        try
        {
            var settings = Services.AppServices.Instance.Settings;
            Services.ThemeService.ApplyAccent(AccentArgument() ?? settings.AccentColor);
            Services.ThemeService.Apply(AppearanceArgument() ?? settings.Appearance);
        }
        catch (Exception ex)
        {
            Services.Trace.Write("theme apply at startup failed: " + ex);
        }

        // 远程自检时没人看得到弹窗：崩溃原因直接写进 player.log。
        DispatcherUnhandledException += (_, args) =>
        {
            Services.Trace.Write("unhandled ui exception: " + args.Exception);

            // 重连换核心时，页面上还在飞的旧调用会撞上已释放的 SafeHandle。
            // 这不是程序错误：记一行就够，别把整个窗口退掉。其它异常照旧退出。
            args.Handled = args.Exception is ObjectDisposedException;
        };

        AppDomain.CurrentDomain.UnhandledException += (_, args) =>
        {
            if (args.ExceptionObject is Exception ex)
            {
                Services.Trace.Write("unhandled exception: " + ex);
            }
        };

        // 诊断用：一次启动的版本、核心、系统、配置位置和源数量。
        // 客服拿到的 player.log 第一屏就能对上环境。
        Services.Trace.Write(
            $"=== DvPlayer {Services.AppServices.AppVersion} | core {Services.MediaCore.Version()} | " +
            $"{Environment.OSVersion.VersionString} | 64bit={Environment.Is64BitProcess} | " +
            $"sources={Services.AppServices.Instance.Settings.Sources.Count} ===");
        Services.Trace.Write("settings " + Services.AppSettings.FilePath);
    }

    protected override void OnExit(ExitEventArgs e)
    {
        if (_instanceMutex is not null)
        {
            try
            {
                _instanceMutex.ReleaseMutex();
            }
            catch
            {
                // 退出时互斥没释放也没关系：进程结束句柄就没了。
            }

            _instanceMutex.Dispose();
            _instanceMutex = null;
        }

        base.OnExit(e);
    }

    /// <summary>带 -- 参数的是自检实例，跳开单实例检查。</summary>
    private static bool IsSelfCheckRun(string[] args) =>
        args.Any(arg => arg.StartsWith("--", StringComparison.Ordinal));

    /// <summary>
    /// 叫醒已经在跑的那个实例：广播消息让它的主窗口从托盘出来。
    /// 它可能刚启动、还没挂窗口钩子，隔一会儿多广播几次。
    /// </summary>
    private static void NotifyRunningInstance()
    {
        for (var i = 0; i < 3; i++)
        {
            PostMessage(BroadcastHandle, ActivateMessage, IntPtr.Zero, IntPtr.Zero);
            Thread.Sleep(250);
        }
    }

    [DllImport("user32.dll", CharSet = CharSet.Unicode)]
    private static extern int RegisterWindowMessage(string name);

    [DllImport("user32.dll")]
    private static extern bool PostMessage(IntPtr hwnd, int message, IntPtr wParam, IntPtr lParam);

    /// <summary>--appearance light|dark|system（也认 --appearance=light）。</summary>
    private static string? AppearanceArgument() => Argument("--appearance");

    /// <summary>--accent blue|7C3AED|custom:3B82F6（也认 --accent=blue）。</summary>
    private static string? AccentArgument() => Argument("--accent");

    /// <summary>取 --name value 或 --name=value；没给就返回 null。</summary>
    private static string? Argument(string name)
    {
        var args = Environment.GetCommandLineArgs();

        var inline = args.FirstOrDefault(
            arg => arg.StartsWith(name + "=", StringComparison.Ordinal));
        if (inline is not null)
        {
            return inline[(name.Length + 1)..];
        }

        var index = Array.IndexOf(args, name);
        return index >= 0 && index + 1 < args.Length ? args[index + 1] : null;
    }
}
