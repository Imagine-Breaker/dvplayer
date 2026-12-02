using System;
using System.Diagnostics;
using System.IO;
using System.Net.Http;
using System.Security.Cryptography;
using System.Threading;
using System.Threading.Tasks;

namespace DvPlayer.Services;

/// <summary>
/// 应用内更新（Windows）：下载 win-x64-setup.exe，校验 GitHub API 给出的
/// SHA-256，静默启动 Inno 安装。
///
/// 安装需要管理员权限，会弹一次 UAC；Inno 脚本带 <c>CloseApplications=yes</c>，
/// 本进程先退出，安装器替换文件后再由安装器自己拉起新版本。
/// </summary>
public static class UpdateInstaller
{
    private static readonly HttpClient Http = new() { Timeout = TimeSpan.FromMinutes(10) };

    public static string TempSetupPath(string version) => Path.Combine(
        Path.GetTempPath(), "dvplayer-update", $"DvPlayer-{version}-win-x64-setup.exe");

    /// <summary>
    /// 下载安装包到临时目录并校验；返回本机路径。
    /// <paramref name="expectedSha256"/> 来自直连 GitHub API，代理换了包也过不去。
    /// </summary>
    public static async Task<string> DownloadAsync(
        string assetUrl, string? proxy, string version,
        string? expectedSha256, long? expectedSize, CancellationToken cancel)
    {
        if (string.IsNullOrWhiteSpace(expectedSha256))
        {
            throw new InvalidOperationException("更新包缺少校验信息，请点「自己下载」。");
        }

        var path = TempSetupPath(version);
        var directory = Path.GetDirectoryName(path)!;
        Directory.CreateDirectory(directory);
        CleanupOldSetups(directory, path);
        try
        {
            File.Delete(path);
        }
        catch (Exception)
        {
            // 旧文件被占用就算了，下面会写失败并提示。
        }

        var url = UpdateProxy.Apply(assetUrl, proxy);
        using var response = await Http
            .GetAsync(url, HttpCompletionOption.ResponseHeadersRead, cancel)
            .ConfigureAwait(false);
        response.EnsureSuccessStatusCode();

        await using (var source = await response.Content.ReadAsStreamAsync(cancel)
                         .ConfigureAwait(false))
        await using (var target = File.Create(path))
        {
            await source.CopyToAsync(target, cancel).ConfigureAwait(false);
        }

        var length = new FileInfo(path).Length;
        if (expectedSize is > 0 && length != expectedSize)
        {
            DeleteQuietly(path);
            throw new InvalidOperationException("下载的安装包大小不对。");
        }

        string actual;
        await using (var stream = File.OpenRead(path))
        {
            var hash = await SHA256.HashDataAsync(stream, cancel).ConfigureAwait(false);
            actual = Convert.ToHexString(hash).ToLowerInvariant();
        }

        if (!string.Equals(actual, expectedSha256, StringComparison.OrdinalIgnoreCase))
        {
            DeleteQuietly(path);
            throw new InvalidOperationException("安装包校验失败（SHA-256 不一致）。");
        }

        return path;
    }

    /// <summary>
    /// 启动静默安装并退出本进程；安装完成后由 Inno 的 [Run] 项重新打开应用。
    /// 用户取消 UAC 时抛 <see cref="System.ComponentModel.Win32Exception"/>。
    /// </summary>
    public static void RunAndExit(string setupPath)
    {
        var info = new ProcessStartInfo(setupPath)
        {
            UseShellExecute = true,
            Verb = "runas",
            Arguments = "/SILENT /SUPPRESSMSGBOXES /NORESTART /CLOSEAPPLICATIONS /SP-",
            WorkingDirectory = Path.GetDirectoryName(setupPath) ?? "",
        };

        _ = Process.Start(info)
            ?? throw new InvalidOperationException("无法启动安装程序。");

        System.Windows.Application.Current.Shutdown();
    }

    /// <summary>清掉以前版本残留的安装包，避免 %TEMP% 越积越多。</summary>
    private static void CleanupOldSetups(string directory, string current)
    {
        try
        {
            foreach (var file in Directory.EnumerateFiles(
                         directory, "DvPlayer-*-win-x64-setup.exe"))
            {
                if (string.Equals(file, current, StringComparison.OrdinalIgnoreCase))
                {
                    continue;
                }

                DeleteQuietly(file);
            }
        }
        catch (Exception)
        {
            // 清理失败不影响本次更新。
        }
    }

    private static void DeleteQuietly(string path)
    {
        try
        {
            File.Delete(path);
        }
        catch (Exception)
        {
            // 安装器还在用旧文件时删不掉，下次再清。
        }
    }
}
