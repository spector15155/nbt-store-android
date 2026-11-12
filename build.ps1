[CmdletBinding()]
param(
    [string]$Sdk = "$env:LOCALAPPDATA/Android/Sdk",
    [string]$Jdk = $env:JAVA_HOME
)
$ErrorActionPreference = 'Stop'
$saved = @{}
foreach ($key in 'JAVA_HOME','ANDROID_HOME','ANDROID_USER_HOME','GRADLE_USER_HOME') {
    $saved[$key] = [Environment]::GetEnvironmentVariable($key, 'Process')
}
Push-Location $PSScriptRoot
try {
    if (-not $Jdk) {
        $localJdk = Get-ChildItem build/toolchain -Directory -Filter 'jdk-17*' -ErrorAction SilentlyContinue | Select-Object -First 1
        if ($localJdk) { $Jdk = $localJdk.FullName }
    }
    if (-not $Jdk -or -not (Test-Path "$Jdk/bin/java.exe")) { throw 'Set JAVA_HOME or pass -Jdk pointing to JDK 17.' }
    if (-not (Test-Path $Sdk)) { throw 'Pass -Sdk pointing to an installed Android SDK.' }
    $env:JAVA_HOME = (Resolve-Path $Jdk).Path
    $env:ANDROID_HOME = (Resolve-Path $Sdk).Path
    $env:GRADLE_USER_HOME = Join-Path $PSScriptRoot '.gradle-user'
    $env:ANDROID_USER_HOME = Join-Path $PSScriptRoot '.android-user'
    New-Item -ItemType Directory -Force $env:ANDROID_USER_HOME | Out-Null
    $profileDirectory = $env:USERPROFILE
    if (-not $profileDirectory) { $profileDirectory = Join-Path $env:LOCALAPPDATA '../..' }
    $existingDebugKey = Join-Path $profileDirectory '.android/debug.keystore'
    $localDebugKey = Join-Path $env:ANDROID_USER_HOME 'debug.keystore'
    if (-not (Test-Path $localDebugKey) -and (Test-Path $existingDebugKey)) { Copy-Item -LiteralPath $existingDebugKey -Destination $localDebugKey }
    $proxyArgs = @()
    if ($env:https_proxy) {
        $proxy = [uri]$env:https_proxy
        if ($proxy.UserInfo) { throw 'Authenticated proxy: configure Gradle credentials separately.' }
        if ($proxy.Scheme -ne 'http') { throw 'Only an HTTP CONNECT proxy is supported by this helper.' }
        $proxyArgs = @("-Dhttps.proxyHost=$($proxy.Host)", "-Dhttps.proxyPort=$($proxy.Port)",
                       "-Dhttp.proxyHost=$($proxy.Host)", "-Dhttp.proxyPort=$($proxy.Port)")
    }
    & ./gradlew.bat @proxyArgs :app:assembleDebug :app:lintDebug --no-daemon
    if ($LASTEXITCODE -ne 0) { throw 'Android build or lint failed.' }
    Write-Output (Join-Path $PSScriptRoot 'app/build/outputs/apk/debug/app-debug.apk')
} finally {
    Pop-Location
    foreach ($key in $saved.Keys) { [Environment]::SetEnvironmentVariable($key, $saved[$key], 'Process') }
}
