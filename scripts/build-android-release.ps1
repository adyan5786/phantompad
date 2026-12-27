[CmdletBinding()]
param(
    [switch]$RequireSigned
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$versionPath = Join-Path $repoRoot 'VERSION'
$androidDir = Join-Path $repoRoot 'android'
$gradlewPath = Join-Path $androidDir 'gradlew.bat'
$keystorePropsPath = Join-Path $androidDir 'keystore.properties'
$apkDir = Join-Path $androidDir 'app\build\outputs\apk\release'

function Find-ApkSignerPath {
    $sdkCandidates = @(
        $env:ANDROID_HOME,
        $env:ANDROID_SDK_ROOT,
        $(if ($env:LOCALAPPDATA) { Join-Path $env:LOCALAPPDATA 'Android\Sdk' } else { $null })
    ) | Where-Object { -not [string]::IsNullOrWhiteSpace($_) } | Select-Object -Unique

    foreach ($sdk in $sdkCandidates) {
        $buildToolsDir = Join-Path $sdk 'build-tools'
        if (-not (Test-Path -LiteralPath $buildToolsDir)) {
            continue
        }

        $versions = Get-ChildItem -LiteralPath $buildToolsDir -Directory |
            Sort-Object -Property {
                $parsed = $null
                if ([version]::TryParse($_.Name, [ref]$parsed)) { $parsed } else { [version]'0.0.0' }
            } -Descending

        foreach ($verDir in $versions) {
            $candidate = Join-Path $verDir.FullName 'apksigner.bat'
            if (Test-Path -LiteralPath $candidate) {
                return $candidate
            }
        }
    }

    return $null
}

# 1. Read version (single source of truth)
if (-not (Test-Path -LiteralPath $versionPath)) {
    throw "VERSION file not found at '$versionPath'."
}
$appVersion = (Get-Content -LiteralPath $versionPath -Raw).Trim()
if ([string]::IsNullOrWhiteSpace($appVersion)) {
    throw "VERSION file is empty."
}
Write-Output "PhantomPad Android release version: $appVersion"

# 2. Decide whether signing is required for this run
$hasSigningEnv =
    -not [string]::IsNullOrWhiteSpace($env:PHANTOMPAD_STORE_FILE) -or
    -not [string]::IsNullOrWhiteSpace($env:PHANTOMPAD_STORE_PASSWORD) -or
    -not [string]::IsNullOrWhiteSpace($env:PHANTOMPAD_KEY_ALIAS) -or
    -not [string]::IsNullOrWhiteSpace($env:PHANTOMPAD_KEY_PASSWORD)
$shouldRequireSigning = $RequireSigned -or (Test-Path -LiteralPath $keystorePropsPath) -or $hasSigningEnv

$assembleArgs = @(':app:assembleRelease')
if ($shouldRequireSigning) {
    $assembleArgs += '-PrequireReleaseSigning=true'
}

# 3. Clear any stale release APKs before building
if (Test-Path -LiteralPath $apkDir) {
    Get-ChildItem -LiteralPath $apkDir -Filter '*.apk' -File | Remove-Item -Force
}

# 4. Run unit tests sequentially before release packaging so R8/lintVital do not starve test timings
if (-not (Test-Path -LiteralPath $gradlewPath)) {
    throw "Gradle wrapper not found at '$gradlewPath'."
}

Push-Location -LiteralPath $androidDir
try {
    Write-Output "Running gradlew.bat :core:test..."
    & $gradlewPath ':core:test'
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle :core:test failed with exit code $LASTEXITCODE."
    }

    Write-Output "Running gradlew.bat $($assembleArgs -join ' ')..."
    & $gradlewPath @assembleArgs
    if ($LASTEXITCODE -ne 0) {
        throw "Gradle build failed with exit code $LASTEXITCODE."
    }
}
finally {
    Pop-Location
}

# 4. Locate built release APK
$signedApkPath = Join-Path $apkDir 'app-release.apk'
$unsignedApkPath = Join-Path $apkDir 'app-release-unsigned.apk'

$isSigned = $false
$apkPath = $null
if (Test-Path -LiteralPath $signedApkPath) {
    $apkPath = $signedApkPath
    $isSigned = $true
}
elseif (Test-Path -LiteralPath $unsignedApkPath) {
    $apkPath = $unsignedApkPath
    $isSigned = $false
}
else {
    throw "No release APK found in '$apkDir' (expected app-release.apk or app-release-unsigned.apk)."
}

if ($RequireSigned -and -not $isSigned) {
    throw "Signed APK required (-RequireSigned), but only unsigned APK was produced at '$apkPath'."
}

# 5. Verify signature when signed
if ($isSigned) {
    $apksignerPath = Find-ApkSignerPath
    if (-not $apksignerPath) {
        throw "apksigner.bat not found under ANDROID_HOME, ANDROID_SDK_ROOT, or %LOCALAPPDATA%\Android\Sdk\build-tools."
    }

    Write-Output "Verifying APK signature with: $apksignerPath"
    $verifyArgs = @('verify', '--verbose', '--print-certs', $apkPath)
    & $apksignerPath @verifyArgs
    if ($LASTEXITCODE -ne 0) {
        throw "apksigner verify failed with exit code $LASTEXITCODE."
    }
}
else {
    Write-Warning "Skipping apksigner verify: APK is UNSIGNED ($apkPath)."
}

# 6. Print size and SHA-256
$apkInfo = Get-Item -LiteralPath $apkPath
$apkSizeMb = [math]::Round($apkInfo.Length / 1MB, 2)
$apkSha256 = (Get-FileHash -LiteralPath $apkPath -Algorithm SHA256).Hash.ToUpperInvariant()

Write-Output "Release APK ready:"
Write-Output "  Version: $appVersion"
Write-Output "  Signed:  $isSigned"
Write-Output "  Path:    $apkPath"
Write-Output "  Size:    $($apkInfo.Length) bytes ($apkSizeMb MB)"
Write-Output "  SHA256:  $apkSha256"
