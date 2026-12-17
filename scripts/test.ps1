$ErrorActionPreference = "Stop"

$Root = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path
$SmokeClasses = @(
    "app.mangajisho.BaberuSmokeTest",
    "app.mangajisho.HayaiSmokeTest",
    "app.mangajisho.LensFuriganaSmokeTest",
    "app.mangajisho.Ppocrv6DetectorTest",
    "app.mangajisho.Ppocrv6MangaSmokeTest",
    "app.mangajisho.TextDetectorSmokeTest"
) -join ","

function Show-Help {
    @"
Usage: .\scripts\test.ps1 [flags]

No flags and -u are identical: both run the fast JVM unit tests (no device needed).
Flags may be combined and in any order.

  -u           JVM unit tests (default)
  -i           Full instrumentation suite on device (safe install + am instrument)
  -s           Instrumentation smoke tests (OCR model loading on device)
  -p           For -i/-s: target connected physical devices instead of emulator
  -d           For -i/-s: target all connected devices (emulator and phone)
  -h, --help   Show this help

If both -i and -s are given, the full instrumentation suite runs.
"@ | Write-Host
}

function Fail([string]$Message) {
    Write-Host "Error: $Message" -ForegroundColor Red
    exit 1
}

$flags = New-Object 'System.Collections.Generic.HashSet[char]'
$showHelp = $false

foreach ($arg in $args) {
    $value = [string]$arg
    if ($value -eq "--help") {
        $showHelp = $true
        continue
    }
    if ($value -match '^-[A-Za-z]+$') {
        foreach ($raw in $value.Substring(1).ToCharArray()) {
            $flag = [char]::ToLowerInvariant($raw)
            switch ($flag) {
                'u' { [void]$flags.Add('u') }
                'i' { [void]$flags.Add('i') }
                's' { [void]$flags.Add('s') }
                'p' { [void]$flags.Add('p') }
                'd' { [void]$flags.Add('d') }
                'h' { $showHelp = $true }
                default { Fail "unknown flag -$raw" }
            }
        }
        continue
    }
    Fail "unexpected argument '$value'"
}

if ($showHelp) {
    Show-Help
    exit 0
}

$runInstrumented = $flags.Contains('i')
$runSmoke = $flags.Contains('s') -and -not $runInstrumented
$runPhysical = $flags.Contains('p')
$runAllDevices = $flags.Contains('d')
$runUnit = $flags.Contains('u') -or (-not $runInstrumented -and -not $runSmoke)

function Set-JavaHomeIfNeeded {
    if ($env:JAVA_HOME -and (Test-Path -LiteralPath (Join-Path $env:JAVA_HOME "bin"))) {
        return
    }
    $candidates = @()
    if ($env:OS -eq "Windows_NT") {
        if ($env:ProgramFiles) { $candidates += (Join-Path $env:ProgramFiles "Android\Android Studio\jbr") }
        if (${env:ProgramFiles(x86)}) { $candidates += (Join-Path ${env:ProgramFiles(x86)} "Android\Android Studio\jbr") }
        if ($env:LOCALAPPDATA) { $candidates += (Join-Path $env:LOCALAPPDATA "Programs\Android Studio\jbr") }
    } else {
        $candidates += "/Applications/Android Studio.app/Contents/jbr/Contents/Home"
        $candidates += (Join-Path $HOME "android-studio/jbr")
        $candidates += "/opt/android-studio/jbr"
    }
    foreach ($candidate in $candidates) {
        if ($candidate -and (Test-Path -LiteralPath (Join-Path $candidate "bin"))) {
            $env:JAVA_HOME = $candidate
            return
        }
    }
}

function Invoke-Gradle([string[]]$Tasks) {
    $gradlew = if ($env:OS -eq "Windows_NT") {
        Join-Path $Root "gradlew.bat"
    } else {
        Join-Path $Root "gradlew"
    }
    Push-Location $Root
    try {
        & $gradlew @Tasks
        if ($LASTEXITCODE -ne 0) {
            Fail "Gradle task failed (exit $LASTEXITCODE)"
        }
    } finally {
        Pop-Location
    }
}

function Find-Adb {
    $sdkDirs = @()
    if ($env:ANDROID_HOME) { $sdkDirs += $env:ANDROID_HOME }
    if ($env:ANDROID_SDK_ROOT) { $sdkDirs += $env:ANDROID_SDK_ROOT }
    $props = Join-Path $Root "local.properties"
    if (Test-Path -LiteralPath $props) {
        foreach ($line in Get-Content -LiteralPath $props) {
            if ($line -match '^\s*sdk\.dir\s*=\s*(.+)$') {
                $value = $Matches[1].Trim()
                $value = $value -replace '\\\\', '\' -replace '\\:', ':' -replace '\\=', '='
                $sdkDirs += $value
            }
        }
    }
    $names = if ($env:OS -eq "Windows_NT") { @("adb.exe", "adb") } else { @("adb") }
    foreach ($sdk in $sdkDirs) {
        if ([string]::IsNullOrWhiteSpace($sdk)) { continue }
        foreach ($name in $names) {
            $candidate = Join-Path (Join-Path $sdk "platform-tools") $name
            if (Test-Path -LiteralPath $candidate) { return $candidate }
        }
    }
    $command = Get-Command adb -ErrorAction SilentlyContinue
    if ($command) { return $command.Source }
    return $null
}

function Get-ConnectedDevices([string]$Adb) {
    $result = @()
    $output = & $Adb devices
    if ($LASTEXITCODE -ne 0) {
        Fail "adb devices failed"
    }
    foreach ($line in $output) {
        if ($line -match '^(\S+)\s+device$') {
            $serial = $Matches[1]
            $result += [pscustomobject]@{
                Serial = $serial
                IsEmulator = $serial.StartsWith("emulator-")
            }
        }
    }
    return @($result)
}

Set-JavaHomeIfNeeded

if ($runUnit) {
    Write-Host "Running JVM unit tests..."
    Invoke-Gradle @("testDebugUnitTest")
    Write-Host "Unit tests passed."
    Write-Host "Report: app/build/reports/tests/testDebugUnitTest/index.html"
}

if ($runInstrumented -or $runSmoke) {
    Write-Host "Building debug and instrumentation test APKs..."
    Invoke-Gradle @("assembleDebug", "assembleDebugAndroidTest")

    $adb = Find-Adb
    if (-not $adb) {
        Fail "adb not found. Set ANDROID_HOME or install platform-tools."
    }

    $connected = @(Get-ConnectedDevices $adb)
    $targets = if ($runAllDevices) {
        $connected
    } elseif ($runPhysical) {
        @($connected | Where-Object { -not $_.IsEmulator })
    } else {
        @($connected | Where-Object { $_.IsEmulator })
    }

    if ($targets.Count -eq 0) {
        if ($runAllDevices) {
            Fail "no connected devices found"
        } elseif ($runPhysical) {
            Fail "no connected physical device found"
        }
        Fail "no connected emulator found (use -p for physical or -d for all devices)"
    }

    $appApk = Join-Path $Root "app\build\outputs\apk\debug\app-debug.apk"
    $testApk = Join-Path $Root "app\build\outputs\apk\androidTest\debug\app-debug-androidTest.apk"
    if (-not (Test-Path -LiteralPath $appApk)) { Fail "debug APK not found at $appApk" }
    if (-not (Test-Path -LiteralPath $testApk)) { Fail "test APK not found at $testApk" }

    $suiteName = if ($runInstrumented) { "full instrumentation" } else { "smoke instrumentation" }

    foreach ($device in $targets) {
        $serial = $device.Serial
        Write-Host "Installing app and test APKs on $serial..."
        & $adb -s $serial install -r $appApk
        if ($LASTEXITCODE -ne 0) { Fail "app install failed on $serial" }
        & $adb -s $serial install -r $testApk
        if ($LASTEXITCODE -ne 0) { Fail "test APK install failed on $serial" }

        Write-Host "Running $suiteName suite on $serial..."
        if ($runSmoke) {
            & $adb -s $serial shell am instrument -w -e class $SmokeClasses app.mangajisho.dev.test/androidx.test.runner.AndroidJUnitRunner
        } else {
            & $adb -s $serial shell am instrument -w app.mangajisho.dev.test/androidx.test.runner.AndroidJUnitRunner
        }
        if ($LASTEXITCODE -ne 0) {
            Fail "instrumentation tests failed on $serial"
        }
    }
    Write-Host "Done: $((($targets | ForEach-Object { $_.Serial }) -join ', '))"
}
