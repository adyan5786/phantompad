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
    adb shell am start -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p io.github.adyan5786.phantompad
}

function Show-Log {
    adb logcat -d -s PhantomPad:V | Select-Object -Last 60
}
