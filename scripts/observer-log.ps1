param([string]$Serial)
$ErrorActionPreference = "Stop"
$adb = Join-Path $env:LOCALAPPDATA "Android\Sdk\platform-tools\adb.exe"
if (-not (Test-Path $adb)) { $adb = (Get-Command adb -ErrorAction Stop).Source }
if (-not $Serial) {
    $devices = @(& $adb devices | ForEach-Object { if ($_ -match '^(\S+)\s+device\s*$') { $Matches[1] } })
    if ($devices.Count -ne 1) { throw "Select a connected device with -Serial. Run adb devices first." }
    $Serial = $devices[0]
}
$appPid = ((& $adb -s $Serial shell pidof com.typefocus.app.observer) -join " ").Trim()
if ($appPid -notmatch '^\d+$') { throw "Open TypeFocus Observer and enable its accessibility service first." }
$log = Join-Path $env:TEMP ("TypeFocus-Observer-" + (Get-Date -Format "yyyyMMdd-HHmmss") + ".log")
Write-Host "Device: $Serial | PID: $appPid | Log: $log"
Write-Host "Test on the phone. Ctrl+C stops monitoring. Rerun if the app restarts."
& $adb -s $Serial logcat --pid=$appPid -v time -T 1 -s TypeFocus:I TypeFocusObserver:I | Tee-Object -FilePath $log
