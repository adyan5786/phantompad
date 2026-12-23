[CmdletBinding()]
param(
    [switch]$SkipViGEmDownload,
    [switch]$SkipCompile
)

Set-StrictMode -Version Latest
$ErrorActionPreference = 'Stop'

$repoRoot = Split-Path -Parent $PSScriptRoot
$versionPath = Join-Path $repoRoot 'VERSION'
$csprojPath = Join-Path $repoRoot 'host\src\PhantomPad.App\PhantomPad.App.csproj'
$installerDir = Join-Path $repoRoot 'installer'
$depsDir = Join-Path $installerDir 'deps'
$outDir = Join-Path $installerDir 'out'
$publishDir = Join-Path $outDir 'publish'
$issPath = Join-Path $installerDir 'phantompad.iss'

$vigemFileName = 'ViGEmBus_1.22.0_x64_x86_arm64.exe'
$vigemUrl = 'https://github.com/nefarius/ViGEmBus/releases/download/v1.22.0/ViGEmBus_1.22.0_x64_x86_arm64.exe'
$vigemExpectedSha256 = '89220A7865076B342892F98865F3499FB7C4CFD673159E89D352C360FD014C6A'
$vigemPath = Join-Path $depsDir $vigemFileName

function Assert-FileSha256 {
    param(
        [Parameter(Mandatory)][string]$Path,
        [Parameter(Mandatory)][string]$ExpectedSha256,
        [switch]$DeleteOnMismatch
    )

    if (-not (Test-Path -LiteralPath $Path)) {
        throw "Expected file not found: $Path"
    }

    $actual = (Get-FileHash -LiteralPath $Path -Algorithm SHA256).Hash.ToUpperInvariant()
    $expected = $ExpectedSha256.ToUpperInvariant()
    if ($actual -ne $expected) {
        if ($DeleteOnMismatch) {
            Remove-Item -LiteralPath $Path -Force -ErrorAction SilentlyContinue
        }
        throw "SHA-256 mismatch for '$Path'. Expected $expected, got $actual."
    }

    return $actual
}

function Find-IsccPath {
    $cmd = Get-Command iscc -ErrorAction SilentlyContinue
    if ($cmd -and $cmd.Source -and (Test-Path -LiteralPath $cmd.Source)) {
        return $cmd.Source
    }

    $candidates = @(
        (Join-Path $env:LOCALAPPDATA 'Programs\Inno Setup 6\ISCC.exe'),
        (Join-Path ${env:ProgramFiles(x86)} 'Inno Setup 6\ISCC.exe')
    )

    foreach ($candidate in $candidates) {
        if ($candidate -and (Test-Path -LiteralPath $candidate)) {
            return $candidate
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
$numericVersion = ($appVersion -split '-')[0] + '.0'
Write-Output "PhantomPad version: $appVersion (numeric: $numericVersion)"

# 2. Publish self-contained single-file win-x64 build
if (Test-Path -LiteralPath $publishDir) {
    Remove-Item -LiteralPath $publishDir -Recurse -Force
}
New-Item -ItemType Directory -Path $publishDir -Force | Out-Null

Write-Output "Publishing PhantomPad.App (win-x64 self-contained single-file)..."
& dotnet publish $csprojPath -c Release -r win-x64 --self-contained true -p:PublishSingleFile=true -p:IncludeNativeLibrariesForSelfExtract=true -p:DebugType=none -o $publishDir
if ($LASTEXITCODE -ne 0) {
    throw "dotnet publish failed with exit code $LASTEXITCODE."
}

$exePath = Join-Path $publishDir 'PhantomPad.App.exe'
if (-not (Test-Path -LiteralPath $exePath)) {
    throw "Published executable not found at '$exePath'."
}

# 3. Verify embedded WPF resources (icon + Geist fonts)
$gResourcesPath = Join-Path $repoRoot 'host\src\PhantomPad.App\obj\Release\net10.0-windows\win-x64\PhantomPad.App.g.resources'
if (-not (Test-Path -LiteralPath $gResourcesPath)) {
    throw "Compiled WPF resources not found at '$gResourcesPath'."
}

$resourceKeys = New-Object 'System.Collections.Generic.HashSet[string]' ([System.StringComparer]::OrdinalIgnoreCase)
$reader = [System.Resources.ResourceReader]::new($gResourcesPath)
try {
    $enumerator = $reader.GetEnumerator()
    while ($enumerator.MoveNext()) {
        [void]$resourceKeys.Add([string]$enumerator.Key)
    }
}
finally {
    $reader.Close()
}

$requiredResources = @(
    'assets/phantompad.ico',
    'fonts/geist-regular.ttf',
    'fonts/geistmono-regular.ttf'
)
foreach ($key in $requiredResources) {
    if (-not $resourceKeys.Contains($key)) {
        throw "Missing embedded WPF resource '$key' in '$gResourcesPath'."
    }
}
Write-Output "Verified embedded WPF resources: $($requiredResources -join ', ')"

# 4. Smoke-check single-file exe launches cleanly (invalid CLI arg returns ElevatedTaskRunner.ExitInvalidArgs = 2)
$smokeProc = Start-Process -FilePath $exePath -ArgumentList '--verify-single-file' -Wait -PassThru -NoNewWindow
$smokeExit = $smokeProc.ExitCode
if ($smokeExit -ne 2) {
    throw "Single-file smoke launch failed: expected exit code 2 (ExitInvalidArgs), got $smokeExit."
}
Write-Output "Verified single-file launch (exit code 2 for unknown CLI arg)."

# 5. Fetch & verify ViGEmBus 1.22.0 installer
if (-not (Test-Path -LiteralPath $depsDir)) {
    New-Item -ItemType Directory -Path $depsDir -Force | Out-Null
}

if (Test-Path -LiteralPath $vigemPath) {
    Write-Output "Using cached ViGEmBus installer: $vigemPath"
    $vigemHash = Assert-FileSha256 -Path $vigemPath -ExpectedSha256 $vigemExpectedSha256 -DeleteOnMismatch
    Write-Output "Verified ViGEmBus SHA-256: $vigemHash"
}
elseif ($SkipViGEmDownload) {
    if (-not $SkipCompile) {
        throw "ViGEmBus installer not cached at '$vigemPath' and -SkipViGEmDownload was specified."
    }
    Write-Output "Skipping ViGEmBus download (-SkipViGEmDownload and -SkipCompile)."
}
else {
    Write-Output "Downloading ViGEmBus 1.22.0 from $vigemUrl..."
    [Net.ServicePointManager]::SecurityProtocol = [Net.SecurityProtocolType]::Tls12
    Invoke-WebRequest -Uri $vigemUrl -OutFile $vigemPath -UseBasicParsing
    $vigemHash = Assert-FileSha256 -Path $vigemPath -ExpectedSha256 $vigemExpectedSha256 -DeleteOnMismatch
    Write-Output "Downloaded and verified ViGEmBus SHA-256: $vigemHash"
}

if ($SkipCompile) {
    Write-Output "Skipping Inno Setup compilation (-SkipCompile)."
    exit 0
}

# 6. Locate and invoke Inno Setup 6
$isccPath = Find-IsccPath
if (-not $isccPath) {
    throw "Inno Setup 6 compiler (ISCC.exe) not found in PATH, '$env:LOCALAPPDATA\Programs\Inno Setup 6\ISCC.exe', or '${env:ProgramFiles(x86)}\Inno Setup 6\ISCC.exe'."
}
Write-Output "Using ISCC: $isccPath"

$isccArgs = @(
    "/DAppVersion=$appVersion",
    "/DNumericVersion=$numericVersion",
    "/DViGEmSha256=$vigemExpectedSha256",
    $issPath
)

& $isccPath @isccArgs
if ($LASTEXITCODE -ne 0) {
    throw "Inno Setup compilation failed with exit code $LASTEXITCODE."
}

$setupPath = Join-Path $outDir "PhantomPad-Setup-$appVersion.exe"
if (-not (Test-Path -LiteralPath $setupPath)) {
    throw "Expected setup installer not found at '$setupPath'."
}

$setupInfo = Get-Item -LiteralPath $setupPath
$setupSha = (Get-FileHash -LiteralPath $setupPath -Algorithm SHA256).Hash.ToUpperInvariant()
Write-Output "Setup built successfully:"
Write-Output "  Path:   $setupPath"
Write-Output "  Size:   $($setupInfo.Length) bytes"
Write-Output "  SHA256: $setupSha"
