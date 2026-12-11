param(
    [switch]$CleanCache = $true
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$distDir = Join-Path $scriptDir "target\felix-dist"
$mainJar = Get-ChildItem -Path (Join-Path $distDir "lib") -Filter "org.apache.felix.main-*.jar" | Select-Object -First 1
$bundleDir = Join-Path $distDir "bundle"
$cacheDir = Join-Path $scriptDir "felix-cache"

if (-not $mainJar) {
    Write-Error "Felix distribution not built yet. Run '.\mvnw.cmd package -DskipTests' inside osgi/ first."
    exit 1
}

if ($CleanCache -and (Test-Path $cacheDir)) {
    Remove-Item -Recurse -Force $cacheDir
}

Write-Host "Starting Apache Felix OSGi R8 Container..." -ForegroundColor Cyan
Write-Host "  Launcher : $($mainJar.FullName)"
Write-Host "  Bundles  : $bundleDir"
Write-Host "  Commands : lb | bms:status | bms:shows | bms:demo | bms:reconfig 45 90 60 | stop <id> | start <id> | stop 0"
Write-Host ""

& java `
    "-Dfelix.auto.deploy.dir=$bundleDir" `
    "-Dfelix.auto.deploy.action=install,start" `
    "-Dorg.osgi.framework.storage=$cacheDir" `
    "-Dorg.osgi.framework.storage.clean=onFirstInit" `
    -jar $mainJar.FullName
