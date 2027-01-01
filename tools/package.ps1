param([string]$TestHost = $(if ($env:LAN_TEST_HOST) { $env:LAN_TEST_HOST } else { '127.0.0.1' }))
$ErrorActionPreference = 'Stop'
$root = [IO.Path]::GetFullPath((Join-Path $PSScriptRoot '..'))
Set-Location -LiteralPath $root
$toolchainPath = 'E:\LanTransferToolchain\env.json'
if (-not (Test-Path -LiteralPath $toolchainPath)) { throw 'Configure the local Java/Android toolchain before packaging.' }
$toolchain = Get-Content -Encoding UTF8 -LiteralPath $toolchainPath -Raw | ConvertFrom-Json
$env:JAVA_HOME = $toolchain.java
$env:ANDROID_HOME = $toolchain.sdk
# The authoritative record can describe later device checks using a different result label.
$releaseState = Join-Path $root 'artifacts/release_version.json'
if (Test-Path -LiteralPath $releaseState) {
    $prior = Get-Content -Encoding UTF8 -LiteralPath $releaseState -Raw | ConvertFrom-Json
    $priorCode = 0
    if (-not ([int]::TryParse([string]$prior.versionCode, [ref]$priorCode)) -or $priorCode -lt 10) { throw 'Invalid release version state' }
    $code = $priorCode + 1
} else {
    if (Get-ChildItem -LiteralPath (Join-Path $root 'artifacts') -Filter 'release-V*.json') { throw 'Release history exists but the authoritative version state is missing' }
    $code = 10
}
$version = '{0}.{1}' -f [math]::Floor($code / 10), ($code % 10)
if ((Test-Path -LiteralPath (Join-Path $root "artifacts/app-debug-V$version.apk")) -or
    (Test-Path -LiteralPath (Join-Path $root "artifacts/release-V$version.json"))) { throw "Version V$version already exists" }
$statePath = Join-Path $root 'candidate-version.properties'
$original = [IO.File]::ReadAllText($statePath)
$encoding = [Text.UTF8Encoding]::new($false)
function Invoke-Gate([string]$Program,[string[]]$Arguments,[string]$Log) {
    Get-Command $Program -ErrorAction Stop | Out-Null
    $oldPreference=$ErrorActionPreference
    try { $ErrorActionPreference='Continue'; & $Program @Arguments *> $Log; $gateExit=$LASTEXITCODE } finally { $ErrorActionPreference=$oldPreference }
    if ($gateExit -ne 0) { Get-Content -Encoding UTF8 -LiteralPath $Log -Tail 35; throw "Gate failed: $Program (see $Log)" }
}
try {
    Invoke-Gate 'node' @('--check','app/src/main/assets/app.js') 'artifacts/js-syntax.log'
    [IO.File]::WriteAllText($statePath,"# Candidate build; authoritative success state: artifacts/release_version.json`nversionName=$version`nversionCode=$code`n",$encoding)
    Invoke-Gate $toolchain.gradle @('core:test','assembleDebug','lintDebug',"-PtestHost=$TestHost",'--rerun-tasks','--console=plain','--max-workers=2') "artifacts/package-V$version.log"
    $oldHost = $env:LAN_TEST_HOST
    try { $env:LAN_TEST_HOST=$TestHost; Invoke-Gate 'python' @('tools/test_browser_reliability.py') "artifacts/browser-V$version.log" } finally { $env:LAN_TEST_HOST=$oldHost }
    $apk = Join-Path $root 'app/build/outputs/apk/debug/app-debug.apk'
    $inspect = Join-Path (Split-Path -Parent $toolchain.sdk) 'release-check'
    [IO.Directory]::CreateDirectory($inspect) | Out-Null
    $inspectionApk = Join-Path $inspect "app-V$version.apk"
    Copy-Item -LiteralPath $apk -Destination $inspectionApk
    $buildTools = Join-Path $toolchain.sdk 'build-tools/35.0.0'
    Invoke-Gate (Join-Path $buildTools 'apksigner.bat') @('verify','--verbose',$inspectionApk) "artifacts/signature-V$version.log"
    Invoke-Gate (Join-Path $buildTools 'aapt.exe') @('dump','badging',$inspectionApk) "artifacts/apk-badging-V$version.log"
    $badging=Get-Content -Encoding UTF8 -LiteralPath "artifacts/apk-badging-V$version.log" -Raw
    if (-not ($badging.Contains("name='com.lan.filetransfer'") -and $badging.Contains("versionName='$version'") -and $badging.Contains("versionCode='$code'"))) { throw 'APK identity mismatch' }
    $artifact=Join-Path $root "artifacts/app-debug-V$version.apk"
    Copy-Item -LiteralPath $apk -Destination $artifact
    $total=0;$failed=0;$skipped=0
    foreach($file in Get-ChildItem 'core/build/test-results/test/TEST-*.xml') { [xml]$test=Get-Content -Encoding UTF8 -LiteralPath $file.FullName -Raw; $total += [int]$test.testsuite.tests;$failed += [int]$test.testsuite.failures+[int]$test.testsuite.errors;$skipped += [int]$test.testsuite.skipped }
    [xml]$lint=Get-Content -Encoding UTF8 -LiteralPath 'app/build/reports/lint-results-debug.xml' -Raw
    $warnings=@($lint.issues.issue | Where-Object {$_.severity -eq 'Warning'}).Count
    $meta=[ordered]@{version="V$version";versionName=$version;versionCode=$code;artifact="artifacts/app-debug-V$version.apk";sizeBytes=(Get-Item -LiteralPath $artifact).Length;sha256=(Get-FileHash -LiteralPath $artifact -Algorithm SHA256).Hash.ToLowerInvariant();builtAt=(Get-Date).ToString('o');result='package_successful_device_acceptance_pending';published=$false;checks=[ordered]@{coreTests=@{total=$total;passed=$total-$skipped-$failed;skipped=$skipped;failed=$failed};build='passed';lint="0 errors, $warnings warnings";javascript='passed';headlessBrowser='passed; actual Java core, not Android runtime';signature='APK signature verified';deviceInstall='not tested; no connected Android device'};commands=@("gradle core:test assembleDebug lintDebug -PtestHost=$TestHost --rerun-tasks --console=plain --max-workers=2",'node --check app/src/main/assets/app.js','python tools/test_browser_reliability.py','apksigner verify --verbose','aapt dump badging')}
    $json=$meta | ConvertTo-Json -Depth 8
    [IO.File]::WriteAllText((Join-Path $root "artifacts/release-V$version.json"),$json,$encoding)
    [IO.File]::WriteAllText((Join-Path $root 'artifacts/release_version.json'),$json,$encoding)
    Write-Output $json
} catch {
    [IO.File]::WriteAllText($statePath,$original,$encoding)
    throw
}
