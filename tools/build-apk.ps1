# Manual toolchain build: javac -> d8 -> aapt2 -> apksigner
# No Gradle/AGP, for the current cloud PC (no Kotlin/Compose toolchain).
[CmdletBinding()]
param(
    [string]$Toolchain = "",
    [string]$OutDir = "",
    [switch]$SkipSign
)

$ErrorActionPreference = "Stop"

$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $scriptDir
if (-not $Toolchain) {
    $Toolchain = Join-Path (Split-Path -Parent $root) ".temp\tc"
}
if (-not $OutDir) {
    $OutDir = Join-Path $root "build"
}

$jdk = Join-Path $Toolchain "jdk"
$bt = Join-Path $Toolchain "build-tools"
$javac = Join-Path $jdk "bin\javac.exe"
$jarExe = Join-Path $jdk "bin\jar.exe"

if (-not (Test-Path $javac)) { throw "javac not found: $javac" }
if (-not (Test-Path $bt)) { throw "build-tools not found: $bt" }

$androidJar = Get-ChildItem (Join-Path $Toolchain "sdk-platform") -Recurse -Filter "android.jar" -ErrorAction SilentlyContinue |
    Select-Object -First 1
if (-not $androidJar) { throw "android.jar not found" }

$env:JAVA_HOME = $jdk
$env:Path = $jdk + "\bin;" + $bt + ";" + $env:Path

Write-Host "toolchain = $Toolchain"
Write-Host "platform  = $($androidJar.FullName)"

# Only clean our own compile outputs; never wipe the whole build dir
# (it also holds rootfs-work/ and released artifacts).
foreach ($sub in @("classes", "dex")) {
    $p = Join-Path $OutDir $sub
    if (Test-Path $p) { Remove-Item -Recurse -Force $p }
}
foreach ($f in @("classes.jar", "mhost-debug.apk", "sources.txt")) {
    $p = Join-Path $OutDir $f
    if (Test-Path $p) { Remove-Item -Force $p }
}
$classes = Join-Path $OutDir "classes"
$dexDir = Join-Path $OutDir "dex"
New-Item -ItemType Directory -Force -Path $classes, $dexDir | Out-Null

$srcRoot = Join-Path $root "host-app\src"
$sources = Get-ChildItem $srcRoot -Recurse -Filter *.java | ForEach-Object { $_.FullName }
if (-not $sources) { throw "no java sources" }
Write-Host "sources   = $($sources.Count)"

$argFile = Join-Path $OutDir "sources.txt"
$sources | ForEach-Object { '"' + $_ + '"' } | Set-Content -Encoding ASCII $argFile

Write-Host "== javac =="
# Pass sources as real argv entries. An @argfile would escape backslashes and
# mangle the non-ASCII workspace path.
& $javac -encoding UTF-8 -source 11 -target 11 -nowarn -classpath $androidJar.FullName -d $classes $sources
if ($LASTEXITCODE -ne 0) { throw "javac failed: $LASTEXITCODE" }

Write-Host "== jar =="
$classesJar = Join-Path $OutDir "classes.jar"
& $jarExe cf $classesJar -C $classes .
if ($LASTEXITCODE -ne 0) { throw "jar failed" }

Write-Host "== d8 =="
& (Join-Path $bt "d8.bat") --min-api 26 --lib $androidJar.FullName --output $dexDir $classesJar
if ($LASTEXITCODE -ne 0) { throw "d8 failed" }

Write-Host "== aapt2 compile res =="
# aapt2 is a C++ tool that cannot open non-ASCII paths, so stage manifest,
# resources and android.jar into an ASCII-only directory first.
$stage = "C:\mhost-stage"
if (Test-Path $stage) { Remove-Item -Recurse -Force $stage }
New-Item -ItemType Directory -Force -Path $stage | Out-Null
Copy-Item (Join-Path $root "host-app\AndroidManifest.xml") (Join-Path $stage "AndroidManifest.xml")
Copy-Item $androidJar.FullName (Join-Path $stage "android.jar")
$resDir = Join-Path $root "host-app\res"
$resArgs = @()
if (Test-Path $resDir) {
    Copy-Item $resDir (Join-Path $stage "res") -Recurse
    & (Join-Path $bt "aapt2.exe") compile --dir (Join-Path $stage "res") -o (Join-Path $stage "res.zip")
    if ($LASTEXITCODE -ne 0) { throw "aapt2 compile failed" }
    $resArgs = @("-R", (Join-Path $stage "res.zip"))
}

Write-Host "== aapt2 link =="
$manifest = Join-Path $stage "AndroidManifest.xml"
$baseApk = Join-Path $stage "base.apk"
& (Join-Path $bt "aapt2.exe") link `
    -o $baseApk `
    --manifest $manifest `
    -I (Join-Path $stage "android.jar") `
    --min-sdk-version 26 `
    --target-sdk-version 28 `
    --version-code 15 `
    --version-name "0.3.1-walk" `
    --auto-add-overlay @resArgs
if ($LASTEXITCODE -ne 0) { throw "aapt2 link failed" }

Write-Host "== add dex + native libs =="
Push-Location $dexDir
try {
    & (Join-Path $bt "aapt.exe") add $baseApk "classes.dex"
    if ($LASTEXITCODE -ne 0) { throw "aapt add failed" }
} finally {
    Pop-Location
}
$jniDir = Join-Path $root "host-app\jniLibs"
if (Test-Path $jniDir) {
    $stagedJni = Join-Path $stage "lib"
    if (Test-Path $stagedJni) { Remove-Item -Recurse -Force $stagedJni }
    Copy-Item $jniDir $stagedJni -Recurse
    Push-Location $stage
    try {
        $libs = (Get-ChildItem $stagedJni -Recurse -File | ForEach-Object { $_.FullName.Replace($stage + "\", "") })
        if ($libs) {
            & (Join-Path $bt "aapt.exe") add $baseApk @libs
            if ($LASTEXITCODE -ne 0) { throw "aapt add libs failed" }
        }
    } finally {
        Pop-Location
    }
}

# Bundle rootfs into assets: one APK = app + full runtime, zero downloads.
# NOTE: aapt add mangles the long filename via Windows 8.3 short names,
# so we inject the entry with .NET ZipArchive instead (STORED: payload is gzip).
Write-Host "== bundle rootfs into assets =="
$srcRootfs = Join-Path $root "build\rootfs-arm64-0.3.0.tar.gz"
if (-not (Test-Path $srcRootfs)) { throw "rootfs pack not found: $srcRootfs" }
Add-Type -AssemblyName System.IO.Compression
Add-Type -AssemblyName System.IO.Compression.FileSystem
$apkStream = [System.IO.File]::Open($baseApk, [System.IO.FileMode]::Open, [System.IO.FileAccess]::ReadWrite)
$zip = New-Object System.IO.Compression.ZipArchive($apkStream, [System.IO.Compression.ZipArchiveMode]::Update)
$entry = $zip.CreateEntry("assets/rootfs/rootfs-arm64-0.3.0.tar.gz", [System.IO.Compression.CompressionLevel]::NoCompression)
$es = $entry.Open()
$fs = [System.IO.File]::OpenRead($srcRootfs)
$fs.CopyTo($es)
$fs.Close()
$es.Close()
$zip.Dispose()
$apkStream.Close()
Write-Host "rootfs bundled (stored, no recompress)"

Write-Host "== zipalign =="
$aligned = Join-Path $stage "aligned.apk"
& (Join-Path $bt "zipalign.exe") -f 4 $baseApk $aligned
if ($LASTEXITCODE -ne 0) { throw "zipalign failed" }

$signed = Join-Path $stage "mhost-debug.apk"
$final = Join-Path $OutDir "mhost-debug.apk"
if ($SkipSign) {
    Copy-Item $aligned $final
} else {
    $ksDir = Join-Path $root ".keystore"
    New-Item -ItemType Directory -Force -Path $ksDir | Out-Null
    $ks = Join-Path $ksDir "debug.keystore"
    if (-not (Test-Path $ks)) {
        Write-Host "== keytool (first run) =="
        & (Join-Path $jdk "bin\keytool.exe") -genkeypair `
            -keystore $ks -storepass android -keypass android `
            -alias androiddebugkey -keyalg RSA -keysize 2048 -validity 10000 `
            -dname "CN=MHost Debug,O=MHost,C=CN"
        if ($LASTEXITCODE -ne 0) { throw "keytool failed" }
    }
    Write-Host "== apksigner =="
    & (Join-Path $bt "apksigner.bat") sign `
        --ks $ks --ks-pass pass:android --key-pass pass:android `
        --out $signed $aligned
    if ($LASTEXITCODE -ne 0) { throw "apksigner failed" }
    Copy-Item $signed $final -Force
}

$size = [math]::Round((Get-Item $final).Length / 1KB, 1)
Write-Host ""
Write-Host "OK -> $final ($size KB)"
& (Join-Path $bt "aapt.exe") dump badging $signed | Select-Object -First 3
