# Background helper: builds and tests the app on request, without using the screen.
# Watches tools\request.txt. Its content says what to run:
#   build      -> build + install the app        (logs\status.txt, logs\build-log.txt)
#   commands   -> run tools\commands.txt on phone (logs\cmd-status.txt, logs\cmd-output.txt)
#   build+commands -> both, in that order
# Only these two project scripts are ever run. Close this window to stop the helper.
$Tools = $PSScriptRoot
$Root  = Split-Path -Parent $Tools
$Logs  = Join-Path $Root 'logs'
$req   = Join-Path $Tools 'request.txt'
$state = Join-Path $Logs 'helper-status.txt'
New-Item -ItemType Directory -Force -Path $Logs | Out-Null
$host.UI.RawUI.WindowTitle = 'AOD Lyrics helper (close to stop)'
"IDLE $(Get-Date -Format HH:mm:ss)" | Set-Content $state
Write-Host "AOD Lyrics helper is running. You can minimise this window."
while ($true) {
    if (Test-Path $req) {
        $job = (Get-Content $req -Raw).Trim().ToLower()
        Remove-Item $req -Force
        "BUSY $job $(Get-Date -Format HH:mm:ss)" | Set-Content $state
        Write-Host "$(Get-Date -Format HH:mm:ss)  running: $job"
        if ($job -like '*build*') {
            & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $Tools 'build.ps1') | Out-Null
        }
        if ($job -like '*commands*') {
            & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $Tools 'runcmds.ps1') | Out-Null
        }
        "DONE $job $(Get-Date -Format HH:mm:ss)" | Set-Content $state
        Write-Host "$(Get-Date -Format HH:mm:ss)  done: $job"
    }
    Start-Sleep -Seconds 2
}
