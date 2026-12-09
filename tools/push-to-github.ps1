# Push workspace files to GitHub via Contents API (upsert: fetch sha when file exists).
[CmdletBinding()]
param(
    [string]$Repo = "vahansy/mhost",
    [string]$Root = "",
    [string]$TokenFile = "C:\tools\.gh_token",
    [string]$Branch = "main"
)

$ErrorActionPreference = "Stop"
if (-not $Root) { $Root = Split-Path -Parent (Split-Path -Parent $MyInvocation.MyCommand.Path) }
$token = [IO.File]::ReadAllText($TokenFile).Trim()
$headers = @{
    Authorization          = "Bearer $token"
    Accept                 = "application/vnd.github+json"
    "X-GitHub-Api-Version" = "2022-11-28"
}

$skip = '^(build|\.temp|\.keystore|runtime-artifacts|\.git)(\\|/)'
$exts = @('.apk', '.aab', '.zip', '.log', '.tar.gz', '.zst')

$all = Get-ChildItem $Root -Recurse -File | Where-Object {
    $rel = $_.FullName.Substring($Root.Length + 1)
    if ($rel -match $skip) { return $false }
    foreach ($e in $exts) { if ($rel.EndsWith($e)) { return $false } }
    return $true
}

Write-Host "files to push: $($all.Count)"
$ok = 0
$fail = 0
foreach ($f in $all) {
    $rel = $f.FullName.Substring($Root.Length + 1).Replace('\', '/')
    $b64 = [Convert]::ToBase64String([IO.File]::ReadAllBytes($f.FullName))
    $sha = $null
    try {
        $existing = Invoke-RestMethod -Uri "https://api.github.com/repos/$Repo/contents/$rel`?ref=$Branch" -Headers $headers
        if ($existing.sha) { $sha = $existing.sha }
    } catch { <# not present: create #> }
    $obj = @{ message = "update $rel"; content = $b64; branch = $Branch }
    if ($sha) { $obj.sha = $sha }
    $body = $obj | ConvertTo-Json -Compress
    try {
        Invoke-RestMethod -Method Put -Uri "https://api.github.com/repos/$Repo/contents/$rel" `
            -Headers $headers -Body ([Text.Encoding]::UTF8.GetBytes($body)) `
            -ContentType 'application/json' | Out-Null
        Write-Host "OK   $rel"
        $ok++
    } catch {
        Write-Host "FAIL $rel : $($_.Exception.Message)"
        $fail++
    }
    Start-Sleep -Milliseconds 150
}
Write-Host "uploaded=$ok failed=$fail"
if ($fail -gt 0) { exit 1 }