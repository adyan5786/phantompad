function Install-Debug {
    $androidDir = Join-Path $PSScriptRoot '..\android'
    Push-Location $androidDir
    try {
        & .\gradlew.bat :app:installDebug
    }
    finally {
        Pop-Location
    }
}

function Open-App {
    adb shell am start -n io.github.adyan5786.phantompad/.MainActivity
}

function Show-Log {
    adb logcat -d -s PhantomPad:V | Select-Object -Last 60
}

function Pull-Stats {
    param(
        [string]$Date = (Get-Date).ToUniversalTime().ToString('yyyyMMdd'),
        [string]$OutDir = '.'
    )
    $fileName = "stats-phone-$Date.csv"
    $outPath = Join-Path $OutDir $fileName
    adb exec-out run-as io.github.adyan5786.phantompad cat "files/$fileName" > $outPath
    if ($LASTEXITCODE -eq 0) {
        Write-Host "Pulled $outPath"
    } else {
        Write-Error "Failed to pull $fileName via adb run-as."
    }
}

function Run-Host {
    param(
        [int]$Port = 0,
        [string]$Name = '',
        [switch]$AllowPublic,
        [switch]$DevLink
    )
    $cliProj = Join-Path $PSScriptRoot '..\host\src\PhantomPad.Cli\PhantomPad.Cli.csproj'
    $cliArgs = @()
    if ($DevLink) {
        $cliArgs += '--dev-link'
    } else {
        $cliArgs += '--listen'
    }
    if ($Port -gt 0) { $cliArgs += @('--port', $Port) }
    if ($Name) { $cliArgs += @('--name', $Name) }
    if ($AllowPublic) { $cliArgs += '--allow-public' }
    & dotnet run --project $cliProj -- @cliArgs
}

function Pair-Host {
    param(
        [int]$Port = 0,
        [string]$Name = '',
        [switch]$AllowPublic
    )
    $cliProj = Join-Path $PSScriptRoot '..\host\src\PhantomPad.Cli\PhantomPad.Cli.csproj'
    $cliArgs = @('--pair')
    if ($Port -gt 0) { $cliArgs += @('--port', $Port) }
    if ($Name) { $cliArgs += @('--name', $Name) }
    if ($AllowPublic) { $cliArgs += '--allow-public' }
    & dotnet run --project $cliProj -- @cliArgs
}

function Network-Check {
    $cliProj = Join-Path $PSScriptRoot '..\host\src\PhantomPad.Cli\PhantomPad.Cli.csproj'
    & dotnet run --project $cliProj -- --network-check
}
