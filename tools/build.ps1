# AOD Lyrics: one-click build + install for Windows.
# Downloads (once) Java 17, the Android SDK command-line tools and Gradle into
# %LOCALAPPDATA%\AodLyricsTools, builds the app, installs it on the USB-connected
# phone and opens it. Everything is logged to <project>\logs\last-run.txt.
#
#   -SkipInstall   build only, don't touch the phone

param([switch]$SkipInstall)

$ErrorActionPreference = 'Stop'
$ProgressPreference = 'SilentlyContinue'

$Root  = Split-Path -Parent $PSScriptRoot
$Tools = Join-Path $env:LOCALAPPDATA 'AodLyricsTools'
$Logs  = Join-Path $Root 'logs'
New-Item -ItemType Directory -Force -Path $Tools, $Logs | Out-Null
Start-Transcript -Path (Join-Path $Logs 'last-run.txt') -Force | Out-Null

function Step($msg) { Write-Host ""; Write-Host "==> $msg" -ForegroundColor Cyan }
function Fail($msg) {
    Write-Host ""; Write-Host "FAILED: $msg" -ForegroundColor Red
    "FAILED: $msg" | Set-Content (Join-Path $Logs 'status.txt')
    Stop-Transcript | Out-Null; exit 1
}
function Download($url, $out) {
    Write-Host "    downloading $url"
    & curl.exe -L --fail --retry 3 -o $out $url
    if ($LASTEXITCODE -ne 0 -or -not (Test-Path $out)) { Fail "Download failed: $url" }
}
function Unzip($zip, $dest) {
    New-Item -ItemType Directory -Force -Path $dest | Out-Null
    & tar.exe -xf $zip -C $dest
    if ($LASTEXITCODE -ne 0) { Fail "Could not extract $zip" }
}

"RUNNING" | Set-Content (Join-Path $Logs 'status.txt')
Write-Host "Project: $Root"
Write-Host "Tools:   $Tools"

# ---------------------------------------------------------------- Java 17
Step "Java 17"
$jdk = Get-ChildItem $Tools -Directory -Filter 'jdk-17*' -ErrorAction SilentlyContinue | Select-Object -First 1
if (-not $jdk) {
    $zip = Join-Path $Tools 'jdk17.zip'
    Download 'https://api.adoptium.net/v3/binary/latest/17/ga/windows/x64/jdk/hotspot/normal/eclipse?project=jdk' $zip
    Unzip $zip $Tools
    Remove-Item $zip
    $jdk = Get-ChildItem $Tools -Directory -Filter 'jdk-17*' | Select-Object -First 1
    if (-not $jdk) { Fail "Java was downloaded but not found in $Tools" }
}
$env:JAVA_HOME = $jdk.FullName
$env:Path = "$($jdk.FullName)\bin;$env:Path"
Write-Host "    using $($jdk.FullName)"

# ---------------------------------------------------------------- Android SDK
Step "Android SDK"
$Sdk = Join-Path $Tools 'sdk'
$sdkManager = Join-Path $Sdk 'cmdline-tools\latest\bin\sdkmanager.bat'
if (-not (Test-Path $sdkManager)) {
    $zip = Join-Path $Tools 'cmdline-tools.zip'
    Download 'https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip' $zip
    $tmp = Join-Path $Tools 'cmdline-tmp'
    if (Test-Path $tmp) { Remove-Item -Recurse -Force $tmp }
    Unzip $zip $tmp
    New-Item -ItemType Directory -Force -Path (Join-Path $Sdk 'cmdline-tools') | Out-Null
    $latest = Join-Path $Sdk 'cmdline-tools\latest'
    if (Test-Path $latest) { Remove-Item -Recurse -Force $latest }
    Move-Item (Join-Path $tmp 'cmdline-tools') $latest
    Remove-Item -Recurse -Force $tmp; Remove-Item $zip
}
$env:ANDROID_HOME = $Sdk
$env:ANDROID_SDK_ROOT = $Sdk

$needed = @('platform-tools', 'platforms;android-36', 'build-tools;35.0.0')
$missing = @($needed | Where-Object {   # @() keeps a single item a list
    -not (Test-Path (Join-Path $Sdk ($_ -replace ';', '\')))
})
if ($missing) {
    Write-Host "    accepting SDK licences"
    ("y`n" * 30) | & $sdkManager --sdk_root=$Sdk --licenses | Out-Null
    Write-Host "    installing: $($missing -join ', ')  (this is the big download)"
    & $sdkManager --sdk_root=$Sdk @missing
    if ($LASTEXITCODE -ne 0) { Fail "sdkmanager could not install $($missing -join ', ')" }
}
$adb = Join-Path $Sdk 'platform-tools\adb.exe'

# local.properties tells Gradle where the SDK is
$escaped = $Sdk -replace '\\', '\\' -replace ':', '\:'
"sdk.dir=$escaped" | Set-Content -Encoding ASCII (Join-Path $Root 'local.properties')

# ---------------------------------------------------------------- Gradle
Step "Gradle"
$gradleDir = Join-Path $Tools 'gradle-8.11.1'
$gradle = Join-Path $gradleDir 'bin\gradle.bat'
if (-not (Test-Path $gradle)) {
    $zip = Join-Path $Tools 'gradle.zip'
    Download 'https://services.gradle.org/distributions/gradle-8.11.1-bin.zip' $zip
    Unzip $zip $Tools
    Remove-Item $zip
}

# ---------------------------------------------------------------- Build
Step "Building the app (first build downloads libraries, a few minutes)"
$buildLog = Join-Path $Logs 'build-log.txt'
$ErrorActionPreference = 'Continue'
& $gradle -p $Root assembleGithubRelease bundlePlayRelease --console=plain --no-daemon 2>&1 | Tee-Object -FilePath $buildLog
$buildExit = $LASTEXITCODE
$ErrorActionPreference = 'Stop'
if ($buildExit -ne 0) { Fail "Build failed. Details: logs\build-log.txt" }
$apk = Join-Path $Root 'app\build\outputs\apk\github\release\app-github-release.apk'
Copy-Item $apk (Join-Path $Root 'AodLyrics.apk') -Force
# The file people download (signed with the permanent key when it's on this computer).
New-Item -ItemType Directory -Force -Path (Join-Path $Root 'download') | Out-Null
Copy-Item $apk (Join-Path $Root 'download\AodLyrics.apk') -Force
# The file for the Play Store (Play Console > your app > Create new release).
Copy-Item (Join-Path $Root 'app\build\outputs\bundle\playRelease\app-play-release.aab') (Join-Path $Root 'AodLyrics-PlayStore.aab') -Force
Write-Host "    built: $apk" -ForegroundColor Green

if ($SkipInstall) { "BUILD_OK" | Set-Content (Join-Path $Logs 'status.txt'); Stop-Transcript | Out-Null; exit 0 }

# ---------------------------------------------------------------- Install on phone
Step "Installing on the phone"
& $adb start-server | Out-Null
$devices = & $adb devices
$devices | Set-Content (Join-Path $Logs 'adb-devices.txt')
$lines = $devices | Select-Object -Skip 1 | Where-Object { $_ -match '\S' }
if (-not $lines) { Fail "No phone found. Plug it in, pick 'File transfer', and make sure USB debugging is on." }
if ($lines -match 'unauthorized') { Fail "The phone hasn't allowed this laptop yet. Unlock it, tap 'Allow' on the USB debugging popup, then run again." }
if (-not ($lines -match '\tdevice$')) { Fail "Phone state: $($lines -join ' | ')" }

$install = & $adb install -r -d $apk 2>&1
$install | Set-Content (Join-Path $Logs 'install-log.txt')
$install | Write-Host
if (-not ($install -match 'Success')) {
    if ($install -match 'USER_RESTRICTED|INSTALL_FAILED_ABORTED') {
        Fail "The phone blocked the install. In Developer options turn on 'Disable permission monitoring' and 'Install via USB' if present, and tap Install on the phone's popup, then run again."
    }
    Fail "Install failed, see logs\install-log.txt"
}

Step "Opening AOD Lyrics on the phone"
& $adb shell am start -n dev.aodlyrics/.MainActivity | Out-Null
& $adb shell getprop ro.build.version.release | ForEach-Object { "Android $_" } | Set-Content (Join-Path $Logs 'phone-info.txt')
& $adb shell getprop ro.build.display.id | Add-Content (Join-Path $Logs 'phone-info.txt')

"OK" | Set-Content (Join-Path $Logs 'status.txt')
Write-Host ""
Write-Host "Done! AOD Lyrics is installed and open on your phone." -ForegroundColor Green
Stop-Transcript | Out-Null
