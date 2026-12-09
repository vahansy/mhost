# G2 emulator smoke test.
# Boots a headless AVD (software TCG, no GPU), installs the APK, drives the
# main flows by accessibility text, captures screenshots, and fails on crash.
[CmdletBinding()]
param(
    [string]$Apk = "",
    [string]$Avd = "mhost",
    [string]$Sdk = "C:\android-sdk",
    [string]$Out = ""
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $scriptDir
if (-not $Apk) { $Apk = Join-Path $root "build\mhost-debug.apk" }
if (-not $Out) { $Out = Join-Path $root "build\smoke" }

$adb = Join-Path $Sdk "platform-tools\adb.exe"
$emu = Join-Path $Sdk "emulator\emulator.exe"
if (-not (Test-Path $adb)) { throw "adb not found: $adb" }
if (-not (Test-Path $emu)) { throw "emulator not found: $emu" }
New-Item -ItemType Directory -Force -Path $Out | Out-Null

$script:failures = @()
function Fail($msg) { $script:failures += $msg; Write-Host "FAIL  $msg" }
function Pass($msg) { Write-Host "PASS  $msg" }

function Wait-Boot([int]$timeoutSec = 1800) {
    $deadline = (Get-Date).AddSeconds($timeoutSec)
    while ((Get-Date) -lt $deadline) {
        $state = (& $adb get-state 2>$null)
        if ($state -eq "device") {
            $boot = (& $adb shell getprop sys.boot_completed 2>$null).Trim()
            if ($boot -eq "1") { return $true }
        }
        Start-Sleep -Seconds 10
    }
    return $false
}

function Ensure-Emulator() {
    $devices = & $adb devices
    if ($devices -match "emulator-\d+\s+device") { return }
    Write-Host "starting emulator $Avd ..."
    Start-Process -FilePath $emu -ArgumentList @(
        "-avd", $Avd,
        "-no-window", "-no-audio", "-no-boot-anim",
        "-gpu", "swiftshader_indirect",
        "-accel", "off",
        "-memory", "2048",
        "-cores", "2"
    ) | Out-Null
    if (-not (Wait-Boot)) { throw "emulator boot timeout" }
}

function Dump-Ui() {
    & $adb shell uiautomator dump /sdcard/ui.xml 2>$null | Out-Null
    $tmp = Join-Path $Out "ui.xml"
    & $adb pull /sdcard/ui.xml $tmp 2>$null | Out-Null
    if (-not (Test-Path $tmp)) { return $null }
    return [xml](Get-Content $tmp -Encoding UTF8)
}

function Find-Node($text) {
    $doc = Dump-Ui
    if ($null -eq $doc) { return $null }
    $nodes = $doc.SelectNodes("//node")
    foreach ($n in $nodes) {
        if ($n.text -eq $text) { return $n }
    }
    return $null
}

function Tap-Text($text) {
    $node = Find-Node $text
    if ($null -eq $node) { Fail "text not found: $text"; return $false }
    $b = $node.bounds
    if ($b -match "\[(\d+),(\d+)\]\[(\d+),(\d+)\]") {
        $x = ([int]$matches[1] + [int]$matches[3]) / 2
        $y = ([int]$matches[2] + [int]$matches[4]) / 2
        & $adb shell input tap ([int]$x) ([int]$y) | Out-Null
        Pass "tap: $text"
        return $true
    }
    Fail "bad bounds for $text : $b"
    return $false
}

function Has-Text($text) {
    $node = Find-Node $text
    if ($null -ne $node) { Pass "screen contains: $text"; return $true }
    Fail "screen missing: $text"
    return $false
}

function Shot($name) {
    $path = Join-Path $Out "$name.png"
    & cmd /c "`"$adb`" exec-out screencap -p > `"$path`""
    Pass "screenshot: $path"
}

function Check-Crash() {
    $log = (& $adb logcat -d -b crash 2>$null) -join "`n"
    if ($log -match "io\.mhost") { Fail "crash log mentions io.mhost"; return }
    $anr = (& $adb logcat -d 2>$null | Select-String -Pattern "ANR in io.mhost")
    if ($anr) { Fail "ANR detected"; return }
    Pass "no crash / ANR"
}

Ensure-Emulator

Write-Host "== install =="
& $adb install -r -t $Apk 2>&1 | ForEach-Object { Write-Host $_ }
if ($LASTEXITCODE -ne 0) { throw "install failed" }
Pass "install"

& $adb shell pm grant io.mhost.host android.permission.POST_NOTIFICATIONS 2>$null | Out-Null
& $adb shell am force-stop io.mhost.host | Out-Null
& $adb shell am start -n io.mhost.host/.MainActivity | Out-Null
Start-Sleep -Seconds 5

Write-Host "== phone portrait =="
Has-Text "MHost" | Out-Null
Has-Text "启动引擎" | Out-Null
Shot "phone-01-home"

Tap-Text "启动引擎" | Out-Null
Start-Sleep -Seconds 8
Has-Text "引擎就绪" | Out-Null
Shot "phone-02-engine"

Tap-Text "发消息" | Out-Null
Start-Sleep -Seconds 3
Has-Text "走查版模拟引擎" | Out-Null
Shot "phone-03-stream"

Tap-Text "发消息" | Out-Null
Start-Sleep -Seconds 3
Has-Text "需要批准" | Out-Null
Shot "phone-04-approval"
Tap-Text "允许" | Out-Null
Start-Sleep -Seconds 1

Tap-Text "导出诊断" | Out-Null
Start-Sleep -Seconds 2
Has-Text "已导出" | Out-Null

Check-Crash

Write-Host "== tablet landscape (2560x1600 @320dpi, sw800dp) =="
& $adb shell wm size 2560x1600 | Out-Null
& $adb shell wm density 320 | Out-Null
& $adb shell am force-stop io.mhost.host | Out-Null
& $adb shell am start -n io.mhost.host/.MainActivity | Out-Null
Start-Sleep -Seconds 5
Has-Text "平板双栏" | Out-Null
Has-Text "启动引擎" | Out-Null
Shot "tablet-01-landscape"

& $adb shell wm size reset | Out-Null
& $adb shell wm density reset | Out-Null

Write-Host ""
if ($script:failures.Count -gt 0) {
    Write-Host "G2 FAILED ($($script:failures.Count))"
    $script:failures | ForEach-Object { Write-Host "  - $_" }
    exit 1
}
Write-Host "G2 PASSED"
exit 0