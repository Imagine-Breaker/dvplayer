# v3.1 纯点击开合验证（UIA 版）：☰ 胶囊展开 → 面板头部 ☰ 收回 → Ctrl+B 双向。
# 悬停不再改变任何状态。用 UI Automation 按 AutomationProperties.Name 调按钮，
# 免得在远程桌面上算 DPI 坐标。每一步外部截屏。
$ErrorActionPreference = "Continue"
$Exe = "D:\dvplayer\apps\windows\DvPlayer\bin\Release\net10.0-windows\DvPlayer.exe"

Add-Type -AssemblyName System.Windows.Forms, System.Drawing, UIAutomationClient, UIAutomationTypes
Add-Type @"
using System;
using System.Runtime.InteropServices;
public static class U32 {
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
  [DllImport("user32.dll")] public static extern void keybd_event(byte k, byte s, uint f, UIntPtr e);
  [DllImport("user32.dll")] public static extern IntPtr GetConsoleWindow();
  [DllImport("user32.dll")] public static extern bool ShowWindow(IntPtr h, int cmd);
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
  [DllImport("user32.dll", CharSet=CharSet.Unicode)] public static extern int GetWindowText(IntPtr h, System.Text.StringBuilder s, int n);
}
"@
[U32]::ShowWindow([U32]::GetConsoleWindow(), 6) | Out-Null

$dir = "D:\dvshots-v3-win-p5\07-hover"
New-Item -ItemType Directory -Force -Path $dir | Out-Null
Remove-Item "$dir\*.png" -ErrorAction SilentlyContinue
Stop-Process -Name DvPlayer -Force -ErrorAction SilentlyContinue
Start-Sleep -m 500

$log = "D:\dvshots-v3-win-p5\uia.log"
Remove-Item $log -ErrorAction SilentlyContinue
function Log([string]$m) { Add-Content -Path $log -Value $m; Write-Host $m }
function Shot([string]$name) {
    $b = [Windows.Forms.Screen]::PrimaryScreen.Bounds
    $bmp = New-Object Drawing.Bitmap $b.Width, $b.Height
    $g = [Drawing.Graphics]::FromImage($bmp)
    $g.CopyFromScreen(0, 0, 0, 0, $b.Size)
    $bmp.Save("$dir\$name.png")
    $g.Dispose(); $bmp.Dispose()
    Log "shot $name"
}
function Move([int]$x, [int]$y) { [U32]::SetCursorPos($x, $y) | Out-Null; Start-Sleep -m 250 }
function CtrlB {
    # 主快捷键 Ctrl+B：Ctrl+. 会被微软拼音全局吞掉，测不了。
    [U32]::keybd_event(0x11, 0, 0, [UIntPtr]::Zero)
    [U32]::keybd_event(0x42, 0, 0, [UIntPtr]::Zero)
    Start-Sleep -m 80
    [U32]::keybd_event(0x42, 0, 2, [UIntPtr]::Zero)
    [U32]::keybd_event(0x11, 0, 2, [UIntPtr]::Zero)
    Start-Sleep -m 250
}
function ForegroundTitle() {
    $sb = New-Object System.Text.StringBuilder 256
    [U32]::GetWindowText([U32]::GetForegroundWindow(), $sb, 256) | Out-Null
    return $sb.ToString()
}
$auto = [System.Windows.Automation.AutomationElement]
$root = $auto::RootElement

function Invoke-NavButton([string]$name) {
    $cond = New-Object System.Windows.Automation.PropertyCondition `
        ([System.Windows.Automation.AutomationElement]::NameProperty, $name)
    $el = $root.FindFirst([System.Windows.Automation.TreeScope]::Descendants, $cond)
    if ($null -eq $el) { Log "uia MISSING $name"; return $false }
    try {
        $p = $el.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern)
        $p.Invoke()
        Log "uia invoked $name"
        Start-Sleep -m 800
        return $true
    } catch { Log "uia fail $name : $_"; return $false }
}

# 清掉上次的展开态持久化，保证从收起态开始测。
foreach ($f in (Get-ChildItem "$env:LOCALAPPDATA\dvplayer" -Filter settings.json -ErrorAction SilentlyContinue)) {
    $j = Get-Content $f.FullName -Raw -ErrorAction SilentlyContinue | ConvertFrom-Json -ErrorAction SilentlyContinue
    if ($j.PSObject.Properties.Name -contains "railPinned") {
        $j.railPinned = $false
        $j | ConvertTo-Json -Depth 8 | Set-Content $f.FullName
        Log "reset railPinned in $($f.Name)"
    }
}

$p = Start-Process $Exe -PassThru
for ($i = 0; $i -lt 30 -and -not $p.MainWindowHandle; $i++) { Start-Sleep -m 500; $p.Refresh() }
if (-not $p.MainWindowHandle) { Log "no window"; exit 1 }
Start-Sleep -s 10
[U32]::SetForegroundWindow($p.MainWindowHandle) | Out-Null
Log ("fg: " + (ForegroundTitle))

# s0：收起态基线（鼠标在屏幕角落，不在导航区）
Move 1300 850; Start-Sleep -m 500
Shot "s0-collapsed"

# s1：鼠标贴左缘悬停 1200ms —— v3.1 什么都不该发生
Move 6 300; Start-Sleep -m 1200
Shot "s1-hover-still"

# s2：UIA 调「展开导航栏」→ 应展开
Invoke-NavButton "展开导航栏" | Out-Null
Shot "s2-pill-expand"

# s3：UIA 调「收起导航栏」→ 应收回
Invoke-NavButton "收起导航栏" | Out-Null
Shot "s3-header-collapse"

# s4：Ctrl+B → 展开
CtrlB; Start-Sleep -m 900
Shot "s4-ctrl-dot-open"

# s5：Ctrl+B → 收回
CtrlB; Start-Sleep -m 900
Shot "s5-ctrl-dot-close"

# s6：UIA 展开后把鼠标挪到正文最远处，确认没有自动收回
Invoke-NavButton "展开导航栏" | Out-Null
Move 1300 850; Start-Sleep -m 1500
Shot "s6-stays-open"

Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue
Log "DONE"
