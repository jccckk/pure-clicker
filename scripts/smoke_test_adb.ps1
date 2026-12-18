<#
.SYNOPSIS
  End-to-end ADB smoke test for Pure Clicker on an Android emulator or test device.
  Verifies:
    1. Cold-start directly from TestActivity bottom Play (when floating overlay is NOT yet open):
       - Every floating marker window is created/attached with FLAG_NOT_TOUCHABLE (0x10).
       - TestActivity canvas actually receives dispatched gestures (count > 0, never eaten by markers).
    2. Single-tap Stop button reliability during active clicking:
       - Tapping the red Stop button once stops execution immediately on the first tap.
    3. Zero AndroidRuntime crashes in logcat.
#>
param(
  [string]$Serial = "127.0.0.1:16384",
  [string]$AdbPath = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
)

$ErrorActionPreference = "Stop"

if (-not (Test-Path $AdbPath)) {
  throw "adb not found at: $AdbPath"
}

function Invoke-Adb {
  param([string[]]$Args)
  & $AdbPath -s $Serial @Args
}

function Dump-UiXml {
  param([string]$LocalPath)
  Invoke-Adb @("shell", "uiautomator", "dump", "/sdcard/pc_smoke_ui.xml") | Out-Null
  Invoke-Adb @("pull", "/sdcard/pc_smoke_ui.xml", $LocalPath) | Out-Null
  return [xml](Get-Content $LocalPath -Encoding UTF8)
}

function Get-Center {
  param([string]$Bounds)
  if ($Bounds -match "\[(\d+),(\d+)\]\[(\d+),(\d+)\]") {
    return @([int](([int]$matches[1] + [int]$matches[3]) / 2), [int](([int]$matches[2] + [int]$matches[4]) / 2))
  }
  throw "Invalid bounds string: $Bounds"
}

$tmpDir = Join-Path $env:TEMP "pure_clicker_smoke"
New-Item -ItemType Directory -Force -Path $tmpDir | Out-Null

Write-Host "[1/6] Clearing logcat & force-closing any existing overlay..."
Invoke-Adb @("logcat", "-c") | Out-Null
Invoke-Adb @("shell", "am", "start", "-n", "com.pure.clicker/.MainActivity") | Out-Null
Start-Sleep -Seconds 2

# Ensure overlay is closed before entering TestActivity (cold-start test!)
$mainXml = Dump-UiXml (Join-Path $tmpDir "main.xml")
$closeLabel = $mainXml.SelectNodes("//node[@text='关闭浮窗']")[0]
if ($closeLabel) {
  Write-Host "  Overlay currently open on Home; tapping main orb to close it first..."
  $orb = $mainXml.SelectNodes("//node[@class='com.pure.clicker.MainActivity`$AppleHeroOrbView']")[0]
  if ($orb) {
    $pt = Get-Center $orb.bounds
    Invoke-Adb @("shell", "input", "tap", "$($pt[0])", "$($pt[1])") | Out-Null
    Start-Sleep -Seconds 1
  }
}

Write-Host "[2/6] Opening TestActivity with overlay closed..."
$mainXml2 = Dump-UiXml (Join-Path $tmpDir "main2.xml")
$testBtn = $mainXml2.SelectNodes("//node[@text='测试']")[0]
if (-not $testBtn) { throw "Could not find '测试' button on MainActivity" }
$ptTest = Get-Center $testBtn.bounds
Invoke-Adb @("shell", "input", "tap", "$($ptTest[0])", "$($ptTest[1])") | Out-Null
Start-Sleep -Seconds 2

# Clear canvas stats first if non-zero
$testXml0 = Dump-UiXml (Join-Path $tmpDir "test0.xml")
$clearBtn = $testXml0.SelectNodes("//node[@text='清空']")[0]
if ($clearBtn) {
  $ptClr = Get-Center $clearBtn.bounds
  Invoke-Adb @("shell", "input", "tap", "$($ptClr[0])", "$($ptClr[1])") | Out-Null
  Start-Sleep -Milliseconds 400
}

# Locate bottom glass capsule Play and Stop buttons cleanly from FrameLayout circles in the bottom dock
$testXml1 = Dump-UiXml (Join-Path $tmpDir "test1.xml")
$statusNode = $testXml1.SelectNodes("//node[@text='就绪']")[0]
if (-not $statusNode) { throw "TestActivity bottom capsule did not show '就绪' state" }
$capsuleRow = $statusNode.ParentNode.ParentNode.ParentNode
$circles = $capsuleRow.SelectNodes("./node[@class='android.widget.FrameLayout']")
if ($circles.Count -lt 2) { throw "Expected Play & Stop circle FrameLayouts in bottom capsule, found $($circles.Count)" }
$ptPlay = Get-Center $circles[0].bounds
$ptStop = Get-Center $circles[1].bounds
Write-Host "  Bottom Play=($($ptPlay[0]),$($ptPlay[1])) Stop=($($ptStop[0]),$($ptStop[1]))"

Write-Host "[3/6] Cold-starting directly via bottom Play button..."
Invoke-Adb @("shell", "input", "tap", "$($ptPlay[0])", "$($ptPlay[1])") | Out-Null
Start-Sleep -Milliseconds 1600

Write-Host "[4/6] Verifying WindowManager marker flags (must include NOT_TOUCHABLE)..."
$winDump = Invoke-Adb @("shell", "dumpsys", "window", "windows")
$inPureWin = $false
$curWinName = ""
$markerWinCount = 0
$touchableMarkerWins = @()
foreach ($line in $winDump) {
  if ($line -match "Window #\d+ Window\{[^\}]+\s+([^\s\}]+)\}:") {
    $curWinName = $matches[1]
    $inPureWin = ($curWinName -match "com\.pure\.clicker") -and ($curWinName -notmatch "TestActivity|MainActivity|SettingsActivity|TaskEditorActivity")
  } elseif ($inPureWin -and $line -match "mAttrs=.*ty=ACCESSIBILITY_OVERLAY|mAttrs=.*ty=APPLICATION_OVERLAY") {
    # Small square/area marker windows (not the control bar rail) must have NOT_TOUCHABLE while running
    $isControlBar = ($line -match "w=WRAP_CONTENT" -or $line -match "h=WRAP_CONTENT")
    if (-not $isControlBar) {
      $markerWinCount++
      if ($line -notmatch "NOT_TOUCHABLE") {
        $touchableMarkerWins += "$curWinName :: $line"
      }
    }
  }
}
Write-Host "  Checked $markerWinCount active overlay marker/layer window(s)."
if ($touchableMarkerWins.Count -gt 0) {
  throw "FAIL: Found touchable marker window(s) while running:`n$($touchableMarkerWins -join "`n")"
}

Write-Host "[5/6] Verifying single-tap Stop stops immediately & canvas received real clicks..."
Invoke-Adb @("shell", "input", "tap", "$($ptStop[0])", "$($ptStop[1])") | Out-Null
Start-Sleep -Milliseconds 900

$testXmlAfter = Dump-UiXml (Join-Path $tmpDir "test_after.xml")
$stillRunning = $testXmlAfter.SelectNodes("//node[@text='运行中']")[0]
if ($stillRunning) {
  throw "FAIL: Task is STILL running after a single tap on bottom Stop button!"
}

# Read canvas count (TextView right below '已完成手势')
$countLabel = $testXmlAfter.SelectNodes("//node[@text='已完成手势']")[0]
$countParent = $countLabel.ParentNode
$countNums = $countParent.SelectNodes(".//node[@class='android.widget.TextView']") | ForEach-Object { $_.text }
$receivedCount = 0
foreach ($txt in $countNums) {
  if ($txt -match "^\d+$") {
    $receivedCount = [int]$txt
    break
  }
}
Write-Host "  Canvas '已完成手势' = $receivedCount (single-tap Stop succeeded!)"
if ($receivedCount -le 0) {
  throw "FAIL: Canvas received 0 clicks! Markers likely swallowed clicks."
}

Write-Host "[6/6] Checking logcat for crashes..."
$crashes = Invoke-Adb @("logcat", "-d", "-s", "AndroidRuntime:E")
if ($crashes -and $crashes.Count -gt 0) {
  throw "FAIL: AndroidRuntime crash detected:`n$($crashes -join "`n")"
}

Write-Host "PASS: All smoke checks passed (markers NOT_TOUCHABLE, canvas count=$receivedCount, 1-tap stop OK, 0 crashes)."
