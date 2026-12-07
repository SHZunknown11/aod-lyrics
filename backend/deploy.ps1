# Deploys the AOD Lyrics backend to Cloudflare Workers and pushes its secrets.
# Prereqs (one time):
#   1. Install Node.js 18+ (https://nodejs.org).
#   2. A Cloudflare account. Either run `npx wrangler login` once, OR set an API token:
#        setx CLOUDFLARE_API_TOKEN "your-token"   (token needs the "Edit Workers" template)
# Secrets come from ..\AodLyrics-signing\backend-secrets.env (never committed).
$ErrorActionPreference = 'Continue'   # wrangler prints progress on stderr
Set-Location $PSScriptRoot
Start-Transcript -Path (Join-Path $PSScriptRoot '..\logs\deploy-log.txt') -Force | Out-Null
$envFile = Join-Path (Split-Path (Split-Path $PSScriptRoot -Parent) -Parent) 'AodLyrics-signing\backend-secrets.env'
if (-not (Test-Path $envFile)) { $envFile = Join-Path $PSScriptRoot '..\..\AodLyrics-signing\backend-secrets.env' }
if (-not (Test-Path $envFile)) { Write-Host "Missing backend-secrets.env in the AodLyrics-signing folder." -ForegroundColor Red; exit 1 }
Write-Host "Installing dependencies..."
npm install --no-audit --no-fund
# Sign in to Cloudflare once (opens the browser) unless an API token is set.
if (-not $env:CLOUDFLARE_API_TOKEN) {
  $who = (npx wrangler whoami 2>&1 | Out-String)
  if ($who -match 'not authenticated|You are not') { npx wrangler login }
}
Write-Host "Deploying..."
npx wrangler deploy 2>&1 | Tee-Object -Variable out
if ($LASTEXITCODE -ne 0) { Write-Host "Deploy failed." -ForegroundColor Red; exit 1 }
Write-Host "Pushing secrets to the Worker..."
Get-Content $envFile | ForEach-Object {
  if ($_ -match '^\s*([A-Z_]+)=(.*)$') {
    $name = $Matches[1]; $val = $Matches[2]
    $val | npx wrangler secret put $name
  }
}

Write-Host "Done. Open the Workers URL shown above; the dashboard is at that URL." -ForegroundColor Green
Stop-Transcript | Out-Null
