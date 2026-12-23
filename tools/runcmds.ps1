# Runs the adb commands in tools\commands.txt and saves everything to logs\cmd-output.txt.
# Lines:  <adb args>  |  sleep <seconds>  |  screenshot <name>  |  push-to-github  |  delete-branch <name>   (# = comment)
$Root = Split-Path -Parent $PSScriptRoot
$adb  = Join-Path $env:LOCALAPPDATA 'AodLyricsTools\sdk\platform-tools\adb.exe'
$Logs = Join-Path $Root 'logs'
$out  = Join-Path $Logs 'cmd-output.txt'
"RUNNING" | Set-Content (Join-Path $Logs 'cmd-status.txt')
"" | Set-Content $out
# Start the phone bridge on its own first. Started by a command below, it would keep that command's
# output open and the helper would wait for ever.
if (Test-Path $adb) {
    $bridge = Start-Process $adb 'start-server' -WindowStyle Hidden -PassThru
    [void]$bridge.WaitForExit(15000)
}
foreach ($line in Get-Content (Join-Path $PSScriptRoot 'commands.txt')) {
    $line = $line.Trim()
    if (-not $line -or $line.StartsWith('#')) { continue }
    Write-Host "> $line"
    "`n> $line" | Add-Content $out -Encoding utf8
    if ($line -eq 'push-to-github') {
        & powershell -NoProfile -ExecutionPolicy Bypass -File (Join-Path $PSScriptRoot 'push.ps1') *>&1 |
            ForEach-Object { "$_" } | Add-Content $out -Encoding utf8
        continue
    }
    # Removes a finished branch from GitHub. Never main.
    if ($line -match '^delete-branch\s+([A-Za-z0-9][A-Za-z0-9._/-]*)$') {
        $branch = $Matches[1]
        if ($branch -eq 'main') { "main is never deleted" | Add-Content $out -Encoding utf8; continue }
        cmd /c "git -C `"$Root`" push origin --delete refs/heads/$branch 2>&1" | Add-Content $out -Encoding utf8
        continue
    }
    if ($line -match '^sleep\s+(\d+)') { Start-Sleep -Seconds $Matches[1]; continue }
    if ($line -match '^screenshot\s+(\S+)') {
        & $adb shell screencap -p /sdcard/aod_shot.png | Out-Null
        & $adb pull /sdcard/aod_shot.png (Join-Path $Logs "$($Matches[1]).png") 2>&1 | Add-Content $out -Encoding utf8
        continue
    }
    $res = cmd /c "`"$adb`" $line 2>&1"
    $res | Add-Content $out -Encoding utf8
    $res | Select-Object -First 15 | Write-Host
}
"DONE" | Set-Content (Join-Path $Logs 'cmd-status.txt')
