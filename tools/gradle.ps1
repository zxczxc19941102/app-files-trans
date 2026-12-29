$ErrorActionPreference = 'Stop'
if (-not $env:JAVA_HOME -and (Test-Path 'E:\LanTransferToolchain\env.json')) {
    $toolchain = Get-Content 'E:\LanTransferToolchain\env.json' | ConvertFrom-Json
    $env:JAVA_HOME = $toolchain.java
    $env:ANDROID_HOME = $toolchain.sdk
}
if (Test-Path 'E:\LanTransferToolchain\gradle-8.11.1\bin\gradle.bat') {
    & 'E:\LanTransferToolchain\gradle-8.11.1\bin\gradle.bat' @args
} else {
    & "$PSScriptRoot\..\gradlew.bat" @args
}
exit $LASTEXITCODE
