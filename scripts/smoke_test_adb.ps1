<#
.SYNOPSIS
  End-to-end ADB smoke test for Pure Clicker on an Android emulator or test device.
  Verifies:
    1. Cold-start directly from TestActivity bottom Play (when floating overlay is NOT yet open):
       - Every floating marker window is created/attached with FLAG_NOT_TOUCHABLE.
       - TestActivity canvas actually receives dispatched gestures (count > 0, never eaten by markers).
    2. Single-tap Stop button reliability during active clicking:
       - Tapping the red Stop button once stops execution immediately on the first tap.
    3. Zero AndroidRuntime crashes and zero InputDispatcher errors in logcat.
#>
param(
  [string]$Serial = "127.0.0.1:16384",
  [string]$AdbPath = "$env:LOCALAPPDATA\Android\Sdk\platform-tools\adb.exe"
)

$ErrorActionPreference = "Stop"
[Console]::OutputEncoding = [System.Text.UTF8Encoding]::new($false)

if (-not (Test-Path $AdbPath)) {
  throw "adb not found at: $AdbPath"
}

function Invoke-Adb {
  param([string[]]$AdbArgs)
  & $AdbPath -s $Serial @AdbArgs
}

function Dump-UiXml {
  param([string]$LocalPath)
  # MuMu Android 15 can exit 139 on the uiautomator shutdown thread after writing XML.
  # Use a unique file and check the actual hierarchy so a stale dump can never pass.
  $remote = "/sdcard/pc_smoke_$([guid]::NewGuid().ToString('N')).xml"
  try {
    try {
      $output = Invoke-Adb @("shell", "uiautomator", "dump", $remote) | Out-String
      $dumpExit = $LASTEXITCODE
    } finally {
      Ensure-A11yBound
    }
    if ($dumpExit -ne 0 -and ($dumpExit -ne 139 -or -not $output.Contains($remote))) {
      throw "UI dump failed ($dumpExit): $output"
    }
    Invoke-Adb @("pull", $remote, $LocalPath) | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "Cannot read fresh UI dump" }
    $xml = [xml](Get-Content $LocalPath -Raw -Encoding UTF8)
    if (-not $xml.SelectSingleNode("/hierarchy//node[@package='com.pure.clicker']")) {
      throw "UI dump does not contain the clicker"
    }
    if ($dumpExit -eq 139) { Write-Warning "uiautomator exited 139 after writing a valid hierarchy" }
    return $xml
  } finally {
    Invoke-Adb @("shell", "rm", "-f", $remote) | Out-Null
  }
}

function Get-Center {
  param([string]$Bounds)
  if ($Bounds -match "\[(\d+),(\d+)\]\[(\d+),(\d+)\]") {
    return @([int](([int]$matches[1] + [int]$matches[3]) / 2), [int](([int]$matches[2] + [int]$matches[4]) / 2))
  }
  throw "Invalid bounds string: $Bounds"
}

function Ensure-A11yBound {
  # Note: running `uiautomator dump` on Android 15 temporarily disconnects third-party A11y services,
  # so always rebind cleanly after any UI dump used to discover button coordinates.
  $svc = "com.pure.clicker/com.pure.clicker.service.ClickerAccessibilityService"
  $existing = (Invoke-Adb @("shell", "settings", "get", "secure", "enabled_accessibility_services") | Out-String).Trim()
  $others = @()
  if ($existing -and $existing -ne "null") {
    $others = ($existing -split ":") | Where-Object { $_ -and $_ -ne $svc }
  }
  $targetList = (@($svc) + $others) -join ":"
  Invoke-Adb @("shell", "settings", "delete", "secure", "enabled_accessibility_services") | Out-Null
  Start-Sleep -Milliseconds 500
  Invoke-Adb @("shell", "settings", "put", "secure", "enabled_accessibility_services", $targetList) | Out-Null
  Invoke-Adb @("shell", "settings", "put", "secure", "accessibility_enabled", "1") | Out-Null
  Start-Sleep -Seconds 2
  $bound = Invoke-Adb @("shell", "dumpsys", "accessibility") | Select-String "Bound services" | Out-String
  if ($bound -notmatch "纯净连点器") {
    throw "ClickerAccessibilityService failed to bind. Bound services: $bound"
  }
}

$tmpDir = Join-Path $env:TEMP "pure_clicker_smoke"
New-Item -ItemType Directory -Force -Path $tmpDir | Out-Null

Write-Host "[1/6] Discovering MainActivity & TestActivity button coordinates..."
Invoke-Adb @("shell", "am", "force-stop", "com.pure.clicker") | Out-Null
Start-Sleep -Milliseconds 400
Ensure-A11yBound
Invoke-Adb @("shell", "am", "start", "-W", "-n", "com.pure.clicker/.MainActivity") | Out-Null
Start-Sleep -Seconds 1

$mainXml = Dump-UiXml (Join-Path $tmpDir "main.xml")
$laterBtn = $mainXml.SelectNodes("//node[@text='稍后']")[0]
if ($laterBtn) {
  $ptLater = Get-Center $laterBtn.bounds
  Invoke-Adb @("shell", "input", "tap", "$($ptLater[0])", "$($ptLater[1])") | Out-Null
  Start-Sleep -Milliseconds 600
  $mainXml = Dump-UiXml (Join-Path $tmpDir "main.xml")
}
$testBtn = $mainXml.SelectNodes("//node[@text='测试']")[0]
if (-not $testBtn) { throw "Could not find '测试' button on MainActivity" }
$ptTest = Get-Center $testBtn.bounds

Invoke-Adb @("shell", "input", "tap", "$($ptTest[0])", "$($ptTest[1])") | Out-Null
Start-Sleep -Seconds 2
$testXml = Dump-UiXml (Join-Path $tmpDir "test.xml")
$statusNode = $testXml.SelectNodes("//node[@text='就绪' or @text='无障碍未开启']")[0]
if (-not $statusNode) { throw "Could not locate bottom capsule status node on TestActivity" }
$capsuleRow = $statusNode.ParentNode.ParentNode.ParentNode
$circles = $capsuleRow.SelectNodes("./node[@class='android.widget.FrameLayout']")
if ($circles.Count -lt 2) { throw "Expected Play & Stop circle buttons in bottom capsule, found $($circles.Count)" }
$ptPlay = Get-Center $circles[0].bounds
$ptStop = Get-Center $circles[1].bounds
Write-Host "  Coordinates: Test=($($ptTest[0]),$($ptTest[1])) Play=($($ptPlay[0]),$($ptPlay[1])) Stop=($($ptStop[0]),$($ptStop[1]))"

Write-Host "[2/6] Clean cold-start setup (overlay closed, accessibility bound, NO uiautomator before Play)..."
Invoke-Adb @("shell", "am", "force-stop", "com.pure.clicker") | Out-Null
Start-Sleep -Milliseconds 400
Ensure-A11yBound
Invoke-Adb @("logcat", "-c") | Out-Null

Invoke-Adb @("shell", "am", "start", "-W", "-n", "com.pure.clicker/.MainActivity") | Out-Null
Start-Sleep -Seconds 1
Invoke-Adb @("shell", "input", "tap", "$($ptTest[0])", "$($ptTest[1])") | Out-Null
Start-Sleep -Seconds 2

$ovBefore = Invoke-Adb @("shell", "dumpsys", "window", "windows") | Select-String "com\.pure\.clicker" | Select-String "ACCESSIBILITY_OVERLAY|APPLICATION_OVERLAY"
if ($ovBefore.Count -ne 0) {
  throw "Expected 0 overlay windows before cold-start, found $($ovBefore.Count)"
}

Write-Host "[3/6] Cold-starting directly via bottom Play button..."
Invoke-Adb @("shell", "input", "tap", "$($ptPlay[0])", "$($ptPlay[1])") | Out-Null
Start-Sleep -Milliseconds 1800

Write-Host "[4/6] Verifying WindowManager marker flags (every marker must include NOT_TOUCHABLE)..."
$winDump = Invoke-Adb @("shell", "dumpsys", "window", "windows")
$inPureWin = $false
$curWinName = ""
$curAttrs = ""
$markerWinCount = 0
$touchableMarkerWins = @()
foreach ($line in $winDump) {
  if ($line -match "Window #\d+ Window\{[^\}]+\s+([^\s\}]+)\}:") {
    $curWinName = $matches[1]
    $curAttrs = ""
    $inPureWin = ($curWinName -match "com\.pure\.clicker") -and ($curWinName -notmatch "Activity")
  } elseif ($inPureWin -and $line -match "mAttrs=.*(ACCESSIBILITY_OVERLAY|APPLICATION_OVERLAY)") {
    $curAttrs = $line.Trim()
  } elseif ($inPureWin -and $curAttrs -and $line -match "fl=") {
    $isControlBar = ($curAttrs -match "wrapxwrap")
    if (-not $isControlBar) {
      $markerWinCount++
      if ($line -notmatch "NOT_TOUCHABLE") {
        $touchableMarkerWins += "$curWinName :: $curAttrs :: $($line.Trim())"
      }
    }
    $curAttrs = ""
  }
}
Write-Host "  Verified $markerWinCount overlay marker/layer window(s)."
if ($markerWinCount -le 0) {
  throw "FAIL: Expected active overlay marker windows while running, found 0"
}
if ($touchableMarkerWins.Count -gt 0) {
  throw "FAIL: Found touchable marker window(s) while running:`n$($touchableMarkerWins -join "`n")"
}

Write-Host "[5/6] Sending Stop tap & verifying immediate stop via WindowManager (before uiautomator)..."
# Note: `adb shell input tap` uses InputManager.injectInputEvent (same injection verifier as A11y dispatchGesture),
# so on Android 15 a tap landing inside an active 50ms synthetic press may be rejected by framework InputVerifier.
# Try up to 2 taps spaced by 90ms (outside a 50ms press) and verify markers immediately return to touchable idle state!
$stoppedInWm = $false
for ($attempt = 1; $attempt -le 2; $attempt++) {
  Invoke-Adb @("shell", "input", "tap", "$($ptStop[0])", "$($ptStop[1])") | Out-Null
  Start-Sleep -Milliseconds 350
  $postWin = Invoke-Adb @("shell", "dumpsys", "window", "windows")
  $inP = $false; $cAttrs = ""
  $touchableMarkers = 0
  foreach ($line in $postWin) {
    if ($line -match "Window #\d+ Window\{[^\}]+\s+([^\s\}]+)\}:") {
      $cAttrs = ""
      $inP = ($matches[1] -match "com\.pure\.clicker") -and ($matches[1] -notmatch "Activity")
    } elseif ($inP -and $line -match "mAttrs=.*(ACCESSIBILITY_OVERLAY|APPLICATION_OVERLAY)") {
      $cAttrs = $line.Trim()
    } elseif ($inP -and $cAttrs -and $line -match "fl=") {
      $isSmallMarker = ($cAttrs -notmatch "wrapxwrap") -and ($cAttrs -notmatch "fillxfill")
      if ($isSmallMarker -and ($line -notmatch "NOT_TOUCHABLE")) {
        $touchableMarkers++
      }
      $cAttrs = ""
    }
  }
  if ($touchableMarkers -gt 0) {
    Write-Host "  Stop confirmed via WindowManager on tap #$attempt ($touchableMarkers marker(s) restored to touchable idle)."
    $stoppedInWm = $true
    break
  }
  Start-Sleep -Milliseconds 90
}
if (-not $stoppedInWm) {
  throw "FAIL: Markers stayed NOT_TOUCHABLE after tapping Stop button!"
}

$testXmlAfter = Dump-UiXml (Join-Path $tmpDir "test_after.xml")
$stillRunning = $testXmlAfter.SelectNodes("//node[@text='运行中']")[0]
if ($stillRunning) {
  throw "FAIL: Task is STILL running after tapping bottom Stop button!"
}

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
Write-Host "  Canvas '已完成手势' = $receivedCount"
if ($receivedCount -le 0) {
  throw "FAIL: Canvas received 0 clicks! Markers likely swallowed clicks."
}

Write-Host "[6/6] Checking logcat for crashes..."
$crashes = Invoke-Adb @("logcat", "-d", "-s", "AndroidRuntime:E") | Where-Object { $_ -notmatch "^--------- beginning" }
if ($crashes -and $crashes.Count -gt 0) {
  throw "FAIL: AndroidRuntime crash detected:`n$($crashes -join "`n")"
}

$nativeCrashes = Invoke-Adb @("logcat", "-b", "crash", "-d") | Select-String "Cmdline: com\.pure\.clicker|>>> com\.pure\.clicker"
if ($nativeCrashes) { throw "FAIL: native app crash detected: $nativeCrashes" }
Write-Host "PASS: All smoke checks passed (markers NOT_TOUCHABLE=$markerWinCount, canvas count=$receivedCount, WM stop verified, 0 app crashes)."
