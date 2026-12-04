# Records the app's log from the phone to logs\phone-log.txt (and shows it here).
# Close the window to stop.
$Root = Split-Path -Parent $PSScriptRoot
$adb  = Join-Path $env:LOCALAPPDATA 'AodLyricsTools\sdk\platform-tools\adb.exe'
if (-not (Test-Path $adb)) { Write-Host "Run 'Build and install.bat' first."; exit 1 }
$Logs = Join-Path $Root 'logs'
New-Item -ItemType Directory -Force -Path $Logs | Out-Null
$out = Join-Path $Logs 'phone-log.txt'

& $adb logcat -c
Write-Host "Recording to $out ... play music, lock the phone, try things. Close this window to stop."
& $adb logcat -v time -s 'AodLyrics:*' 'AndroidRuntime:E' 'ActivityTaskManager:I' 2>&1 |
    ForEach-Object { $_; $_ | Out-File -FilePath $out -Append -Encoding utf8 }
