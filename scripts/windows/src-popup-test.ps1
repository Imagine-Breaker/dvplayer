# 源切换弹窗验证：起应用 → UIA 点顶栏源胶囊 → 截屏（弹窗要盖在服务器页上，
# 检查底色不透字）。跑在交互会话里（run-session2.ps1），SSH Session 0 无 D3D。
$ErrorActionPreference = "Continue"
$Exe = "D:\dvplayer\apps\windows\DvPlayer\bin\Release\net10.0-windows\DvPlayer.exe"

Add-Type -AssemblyName System.Windows.Forms, System.Drawing, UIAutomationClient, UIAutomationTypes
Add-Type @"
using System; using System.Runtime.InteropServices;
public static class U32 {
  [DllImport("user32.dll")] public static extern bool SetForegroundWindow(IntPtr h);
  [DllImport("user32.dll")] public static extern bool SetCursorPos(int x, int y);
}
"@

$dir = "D:\dvshots-srcpopup"
New-Item -ItemType Directory -Force -Path $dir | Out-Null
Remove-Item "$dir\*.png" -ErrorAction SilentlyContinue
$log = "$dir\log.txt"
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

Stop-Process -Name DvPlayer -Force -ErrorAction SilentlyContinue
Start-Sleep -m 500
$p = Start-Process $Exe -PassThru
for ($i = 0; $i -lt 30 -and -not $p.MainWindowHandle; $i++) { Start-Sleep -m 500; $p.Refresh() }
if (-not $p.MainWindowHandle) { Log "no window"; exit 1 }
Start-Sleep -s 14   # 等源连上、服务器列表就绪
[U32]::SetForegroundWindow($p.MainWindowHandle) | Out-Null

$auto = [System.Windows.Automation.AutomationElement]
$cond = New-Object System.Windows.Automation.PropertyCondition($auto::AutomationIdProperty, "SourcePillButton")
$el = $auto::RootElement.FindFirst([System.Windows.Automation.TreeScope]::Descendants, $cond)
if ($null -eq $el) { Log "uia MISSING SourcePillButton"; Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue; exit 1 }

# hover 态：鼠标移到胶囊中心，描边只允许一圈（曾出现错位双框，用户报）
$rect = $el.Current.BoundingRectangle
[U32]::SetCursorPos([int]($rect.X + $rect.Width / 2), [int]($rect.Y + $rect.Height / 2)) | Out-Null
Start-Sleep -m 700
Shot "k1-hover-pill"

try {
    $pat = $el.GetCurrentPattern([System.Windows.Automation.InvokePattern]::Pattern)
    $pat.Invoke()
    Log "popup opened"
} catch { Log "invoke fail: $_"; Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue; exit 1 }
Start-Sleep -m 1500
Shot "k2-source-popup"
Stop-Process -Id $p.Id -Force -ErrorAction SilentlyContinue
Log "DONE"
