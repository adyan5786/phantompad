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
