$ErrorActionPreference = "Stop"

$Root = (Resolve-Path (Join-Path $PSScriptRoot "..")).Path

function Show-Help {
    @"
Usage: .\scripts\build.ps1 [flags]

Flags may be combined and in any order (e.g. -rd, -dr, -rn).

  (no flags)   Build the dev build and deploy to connected emulator(s)
  -r           Build the release variant instead of dev
  -d           Deploy to all connected devices (emulator and phone)
  -n           Do not deploy (takes priority over -d)
  -h, --help   Show this help

Outputs:
  Dev:     app/build/outputs/apk/debug/app-debug.apk
  Release: app/build/outputs/apk/release/MangaJisho-<version>-{arm64-v8a,universal}.apk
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
                'r' { [void]$flags.Add('r') }
                'd' { [void]$flags.Add('d') }
                'n' { [void]$flags.Add('n') }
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

$isRelease = $flags.Contains('r')
$deployAll = $flags.Contains('d')
$noDeploy = $flags.Contains('n')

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
            Fail "Gradle build failed (exit $LASTEXITCODE)"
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

function Get-ReleaseApks {
    $meta = Join-Path $Root "app\build\outputs\apk\release\output-metadata.json"
    if (-not (Test-Path -LiteralPath $meta)) {
        Fail "release output metadata not found at $meta"
    }
    $dir = Split-Path -Parent $meta
    $json = Get-Content -LiteralPath $meta -Raw | ConvertFrom-Json
    $files = @()
    foreach ($element in $json.elements) {
        $path = Join-Path $dir $element.outputFile
        if (Test-Path -LiteralPath $path) {
            $files += [pscustomobject]@{
                Name = $element.outputFile
                Path = $path
            }
        }
    }
    if ($files.Count -eq 0) {
        Fail "no release APKs were produced"
    }
    return @($files)
}

function Select-ReleaseApk($Files, [string]$Adb, [string]$Serial) {
    $primaryAbi = ""
    try {
        $primaryAbi = ((& $Adb -s $Serial shell getprop ro.product.cpu.abi 2>$null) | Out-String).Trim()
    } catch { }
    if ([string]::IsNullOrWhiteSpace($primaryAbi)) {
        try {
            $abiList = ((& $Adb -s $Serial shell getprop ro.product.cpu.abilist 2>$null) | Out-String).Trim()
            if ($abiList) { $primaryAbi = ($abiList -split ',')[0].Trim() }
        } catch { }
    }
    if ($primaryAbi -eq 'arm64-v8a') {
        $match = $Files | Where-Object { $_.Name -match 'arm64-v8a' } | Select-Object -First 1
        if ($match) { return $match.Path }
    }
    $universal = $Files | Where-Object { $_.Name -match 'universal' } | Select-Object -First 1
    if ($universal) { return $universal.Path }
    return $Files[0].Path
}

Set-JavaHomeIfNeeded

if ($isRelease) {
    Write-Host "Building release APKs..."
    Invoke-Gradle @("assembleRelease")
    $releaseApks = @(Get-ReleaseApks)
    foreach ($apk in $releaseApks) {
        Write-Host "Built: $($apk.Name)"
    }
} else {
    Write-Host "Building dev APK..."
    Invoke-Gradle @("assembleDebug")
}

if ($noDeploy) {
    Write-Host "Skipping deploy (-n)."
    exit 0
}

$adb = Find-Adb
if (-not $adb) {
    Fail "adb not found. Set ANDROID_HOME or install platform-tools."
}

$connected = @(Get-ConnectedDevices $adb)
$targets = if ($deployAll) {
    $connected
} else {
    @($connected | Where-Object { $_.IsEmulator })
}

if ($targets.Count -eq 0) {
    if ($deployAll) {
        Fail "no connected devices found"
    }
    Fail "no connected emulator found (use -d to target all connected devices)"
}

$debugApk = Join-Path $Root "app\build\outputs\apk\debug\app-debug.apk"
$component = if ($isRelease) {
    "app.mangajisho/app.mangajisho.MainActivity"
} else {
    "app.mangajisho.dev/app.mangajisho.MainActivity"
}

foreach ($device in $targets) {
    $serial = $device.Serial
    if ($isRelease) {
        $apk = Select-ReleaseApk $releaseApks $adb $serial
    } else {
        if (-not (Test-Path -LiteralPath $debugApk)) {
            Fail "dev APK not found at $debugApk"
        }
        $apk = $debugApk
    }

    Write-Host "Installing on $serial ($(Split-Path -Leaf $apk))..."
    & $adb -s $serial install -r $apk
    if ($LASTEXITCODE -ne 0) {
        Fail "install failed on $serial"
    }

    Write-Host "Launching on $serial..."
    & $adb -s $serial shell am start -n $component
    if ($LASTEXITCODE -ne 0) {
        Fail "launch failed on $serial"
    }
}

Write-Host "Done: $((($targets | ForEach-Object { $_.Serial }) -join ', '))"
