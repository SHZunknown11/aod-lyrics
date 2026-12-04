# Publishes the latest version to https://github.com/SHZunknown11/aod-lyrics using YOUR git login.
# New commits and version tags arrive in tools\aod-lyrics.bundle (author: SHAZAN).
$ErrorActionPreference = 'Stop'
$Root = Split-Path -Parent $PSScriptRoot
Set-Location $Root
if (-not (Get-Command git -ErrorAction SilentlyContinue)) {
    Write-Host "Git is not installed. Get it from https://git-scm.com/download/win (default options), then run this again." -ForegroundColor Yellow
    exit 1
}
$bundle = Join-Path $PSScriptRoot 'aod-lyrics.bundle'
if (-not (Test-Path '.git')) { git init -q -b main }
git config user.name "SHAZAN"
git config user.email "mohammadtaha1824@gmail.com"
if (-not (git remote | Select-String -Quiet '^origin$')) {
    git remote add origin https://github.com/SHZunknown11/aod-lyrics.git
}
git fetch -q $bundle '+main:refs/remotes/bundle/main' '+refs/tags/*:refs/tags/*'
git reset -q --hard bundle/main     # project files = latest version; logs and builds are untouched
$version = (Select-String -Path version.properties -Pattern '^VERSION_NAME=(.+)$').Matches[0].Groups[1].Value
Write-Host "Publishing version $version ..."
git push -u origin main --tags
if ($LASTEXITCODE -eq 0) {
    Write-Host "Done: https://github.com/SHZunknown11/aod-lyrics/releases" -ForegroundColor Green
}
