param(
    [Parameter(Mandatory = $true)]
    [ValidateSet("WindowsToAndroid", "AndroidToWindows")]
    [string]$Direction,
    [long]$SizeBytes = 2147483965,
    [ValidateSet("AdbBridge", "WiFi")]
    [string]$Transport = "AdbBridge"
)

$ErrorActionPreference = "Stop"
$workspace = (Resolve-Path (Join-Path $PSScriptRoot "..\..")).Path
$localDotnet = (Join-Path $env:USERPROFILE ".dotnet10\dotnet.exe")
$dotnetCommand = Get-Command dotnet -ErrorAction SilentlyContinue
$dotnet = if (Test-Path -LiteralPath $localDotnet) { $localDotnet } elseif ($dotnetCommand) { $dotnetCommand.Source } else { throw "The .NET SDK is not installed." }
$adb = (Get-Command adb -ErrorAction Stop).Source
$hostProject = Join-Path $PSScriptRoot "FastShare.InteropHost\FastShare.InteropHost.csproj"
$hostDll = Join-Path $PSScriptRoot "FastShare.InteropHost\bin\Release\net10.0-windows\FastShare.InteropHost.dll"
$runner = "com.fastshare.android.test/androidx.test.runner.AndroidJUnitRunner"
$logRoot = Join-Path $PSScriptRoot "logs"
$runId = [Guid]::NewGuid().ToString("N")
$runDirectory = Join-Path $logRoot $runId
$port = 39771
$wifiAddress = $null
if ($Transport -eq "WiFi") {
    $wifiAddress = [Net.NetworkInformation.NetworkInterface]::GetAllNetworkInterfaces() |
        Where-Object { $_.OperationalStatus -eq [Net.NetworkInformation.OperationalStatus]::Up -and $_.NetworkInterfaceType -eq [Net.NetworkInformation.NetworkInterfaceType]::Wireless80211 } |
        ForEach-Object { $_.GetIPProperties().UnicastAddresses } |
        Where-Object { $_.Address.AddressFamily -eq [Net.Sockets.AddressFamily]::InterNetwork -and -not [Net.IPAddress]::IsLoopback($_.Address) -and -not $_.Address.ToString().StartsWith("169.254.") } |
        Select-Object -First 1
    if (-not $wifiAddress) { throw "Connect this PC to Wi-Fi before running a Wi-Fi transfer test." }
    $wifiAddress = $wifiAddress.Address.ToString()
}

if ($SizeBytes -lt 2147483648) { throw "SizeBytes must be greater than 2 GiB." }
New-Item -ItemType Directory -Path $runDirectory -Force | Out-Null
Push-Location $workspace

function Wait-ForLine([string]$Path, [string]$Prefix, [System.Diagnostics.Process]$Process, [int]$TimeoutSeconds) {
    $deadline = [DateTimeOffset]::UtcNow.AddSeconds($TimeoutSeconds)
    while ([DateTimeOffset]::UtcNow -lt $deadline) {
        if (Test-Path -LiteralPath $Path) {
            $line = Get-Content -LiteralPath $Path -ErrorAction SilentlyContinue | Where-Object { $_.IndexOf($Prefix) -ge 0 } | Select-Object -First 1
            if ($line) { return $line.Substring($line.IndexOf($Prefix)) }
        }
        if ($Process.HasExited) {
            $output = if (Test-Path -LiteralPath $Path) { Get-Content -LiteralPath $Path -Raw } else { "" }
            throw "Process exited before announcing a session. Output: $output"
        }
        Start-Sleep -Milliseconds 200
    }
    throw "Timed out waiting for $Prefix from process $($Process.Id)."
}

$androidProcess = $null
$hostProcess = $null
$logcatProcess = $null
try {
    & $adb get-state | Out-Null
    if ($LASTEXITCODE -ne 0) { throw "No Android device is available through ADB." }
    & $dotnet build $hostProject -c Release
    if ($LASTEXITCODE -ne 0) { throw "Interop host build failed." }
    & (Join-Path $workspace "gradlew.bat") :app:installDebug :app:installDebugAndroidTest
    if ($LASTEXITCODE -ne 0) { throw "Could not install the Android app and instrumentation tests." }
    & $adb shell am force-stop com.fastshare.android

    if ($Direction -eq "WindowsToAndroid") {
        if ($Transport -eq "AdbBridge") {
            & $adb forward "tcp:$port" "tcp:$port"
            if ($LASTEXITCODE -ne 0) { throw "Could not forward the Android receiver port." }
        }

        $androidOut = Join-Path $runDirectory "android-instrumentation.txt"
        $androidErr = Join-Path $runDirectory "android-instrumentation-error.txt"
        $logcatOut = Join-Path $runDirectory "android-session-log.txt"
        $logcatErr = Join-Path $runDirectory "android-session-log-error.txt"
        & $adb logcat -c
        $logcatProcess = Start-Process -FilePath $adb -WindowStyle Hidden -PassThru `
            -ArgumentList @("logcat", "-v", "brief", "-s", "System.out:I", "FastShareInterop:I") `
            -RedirectStandardOutput $logcatOut -RedirectStandardError $logcatErr
        Start-Sleep -Milliseconds 250
        $instrumentClass = "com.fastshare.android.LargeFileInteropTest#receivesLargeWindowsTransferOverPinnedTls"
        $androidProcess = Start-Process -FilePath $adb -WindowStyle Hidden -PassThru `
            -ArgumentList @("shell", "am", "instrument", "-w", "-r", "-e", "class", $instrumentClass, "-e", "interopMode", "windows-to-android", "-e", "networkMode", $(if ($Transport -eq "WiFi") { "wifi" } else { "adb" }), "-e", "sizeBytes", "$SizeBytes", $runner) `
            -RedirectStandardOutput $androidOut -RedirectStandardError $androidErr

        $sessionLine = Wait-ForLine $logcatOut "INTEROP_SESSION|" $logcatProcess 90
        $session = $sessionLine.Split('|')
        if ($session.Length -ne 7) { throw "Android receiver returned an invalid session line: $sessionLine" }

        $senderOut = Join-Path $runDirectory "windows-sender.txt"
        if ($Transport -eq "WiFi") {
            $sendResult = & $dotnet $hostDll send $session[1] $session[2] $session[3] "$SizeBytes" $session[5] $session[4] $port "true"
        } else {
            $sendResult = & $dotnet $hostDll send $session[1] $session[2] $session[3] "$SizeBytes" $session[5]
        }
        $sendResult | Set-Content -LiteralPath $senderOut
        $sendResult | Write-Output
        if ($LASTEXITCODE -ne 0) { throw "Windows-to-Android transfer failed. Logs: $runDirectory" }
        $androidProcess.WaitForExit(300000) | Out-Null
        if (-not $androidProcess.HasExited) { throw "Android receiver test did not finish. Logs: $runDirectory" }
        if ($logcatProcess -and -not $logcatProcess.HasExited) { Stop-Process -Id $logcatProcess.Id -Force; $logcatProcess.WaitForExit() }
        & $adb logcat -d -v brief -s System.out:I FastShareInterop:I | Set-Content -LiteralPath $logcatOut
        $androidText = Get-Content $androidOut -Raw
        if ($androidText -notmatch "OK \(1 test\)" -or $androidText -match "FAILURES!!!") { throw "Android receiver did not report a passing test. Logs: $runDirectory" }
        $throughput = Wait-ForLine $logcatOut "THROUGHPUT|WindowsToAndroid|" $logcatProcess 10
        Write-Output $throughput
        Write-Output "PASS|WindowsToAndroid|$SizeBytes|$runDirectory"
    }
    else {
        $privateRoot = Join-Path $runDirectory "private"
        $destination = Join-Path $runDirectory "received"
        $hostOut = Join-Path $runDirectory "windows-receiver.txt"
        $hostErr = Join-Path $runDirectory "windows-receiver-error.txt"
        $receiverBind = if ($Transport -eq "WiFi") { $wifiAddress } else { "127.0.0.1" }
        $hostProcess = Start-Process -FilePath $dotnet -WindowStyle Hidden -PassThru `
            -ArgumentList @($hostDll, "receive", "$SizeBytes", $privateRoot, $destination, $receiverBind) `
            -RedirectStandardOutput $hostOut -RedirectStandardError $hostErr
        $sessionLine = Wait-ForLine $hostOut "INTEROP_SESSION|" $hostProcess 30
        $session = $sessionLine.Split('|')
        if ($session.Length -ne 6) { throw "Windows receiver returned an invalid session line: $sessionLine" }

        if ($Transport -eq "AdbBridge") {
            & $adb reverse "tcp:$port" "tcp:$port"
            if ($LASTEXITCODE -ne 0) { throw "Could not reverse the Android sender port." }
        }

        $androidOut = Join-Path $runDirectory "android-instrumentation.txt"
        $androidErr = Join-Path $runDirectory "android-instrumentation-error.txt"
        $logcatOut = Join-Path $runDirectory "android-session-log.txt"
        $logcatErr = Join-Path $runDirectory "android-session-log-error.txt"
        & $adb logcat -c
        $logcatProcess = Start-Process -FilePath $adb -WindowStyle Hidden -PassThru `
            -ArgumentList @("logcat", "-v", "brief", "-s", "System.out:I", "FastShareInterop:I") `
            -RedirectStandardOutput $logcatOut -RedirectStandardError $logcatErr
        Start-Sleep -Milliseconds 250
        $instrumentClass = "com.fastshare.android.LargeFileInteropTest#sendsLargeAndroidTransferToWindowsOverPinnedTls"
        $androidProcess = Start-Process -FilePath $adb -WindowStyle Hidden -PassThru `
            -ArgumentList @("shell", "am", "instrument", "-w", "-r", "-e", "class", $instrumentClass, "-e", "interopMode", "android-to-windows", "-e", "networkMode", $(if ($Transport -eq "WiFi") { "wifi" } else { "adb" }), "-e", "sizeBytes", "$SizeBytes", "-e", "sessionId", $session[1], "-e", "fingerprint", $session[2], "-e", "host", "127.0.0.1", "-e", "port", "$port", $runner) `
            -RedirectStandardOutput $androidOut -RedirectStandardError $androidErr

        $hostWaited = $hostProcess.WaitForExit(300000)
        $hostProcess.Refresh()
        if (-not $hostWaited -or -not $hostProcess.HasExited) { throw "Windows receiver did not finish. Logs: $runDirectory" }
        $hostText = Get-Content $hostOut -Raw
        if ($hostText -notmatch "RECEIVED\|$SizeBytes\|[0-9a-f]{64}\|") { throw "Windows receiver did not verify the expected size and SHA-256. Logs: $runDirectory" }
        $throughput = $hostText -split "`r?`n" | Where-Object { $_ -match "THROUGHPUT\|AndroidToWindows\|" } | Select-Object -First 1
        if (-not $throughput) { throw "Windows receiver did not record transfer speed. Logs: $runDirectory" }
        $androidProcess.WaitForExit(300000) | Out-Null
        if (-not $androidProcess.HasExited) { throw "Android sender test did not finish. Logs: $runDirectory" }
        $androidText = Get-Content $androidOut -Raw
        if ($androidText -notmatch "OK \(1 test\)" -or $androidText -match "FAILURES!!!") { throw "Android sender did not report a passing test. Logs: $runDirectory" }
        $receiveRoot = (Resolve-Path -LiteralPath $destination).Path
        foreach ($receivedFile in Get-ChildItem -LiteralPath $receiveRoot -File) {
            if (-not $receivedFile.FullName.StartsWith($receiveRoot + [IO.Path]::DirectorySeparatorChar, [StringComparison]::OrdinalIgnoreCase)) {
                throw "Refusing to remove a file outside the interop receive folder."
            }
            Remove-Item -LiteralPath $receivedFile.FullName -Force
        }
        Write-Output $throughput
        Write-Output "PASS|AndroidToWindows|$SizeBytes|$runDirectory"
    }
}
finally {
    if ($androidProcess -and -not $androidProcess.HasExited) { Stop-Process -Id $androidProcess.Id -Force }
    if ($hostProcess -and -not $hostProcess.HasExited) { Stop-Process -Id $hostProcess.Id -Force }
    if ($logcatProcess -and -not $logcatProcess.HasExited) { Stop-Process -Id $logcatProcess.Id -Force }
    try { & $adb forward --remove "tcp:$port" 2>$null | Out-Null } catch { }
    try { & $adb reverse --remove "tcp:$port" 2>$null | Out-Null } catch { }
    Pop-Location
}
