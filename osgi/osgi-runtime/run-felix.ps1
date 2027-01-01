param(
    [switch]$CleanCache = $true
)

$ErrorActionPreference = "Stop"
$scriptDir = Split-Path -Parent $MyInvocation.MyCommand.Path
$distDir = Join-Path $scriptDir "target\felix-dist"
$libDir = Join-Path $distDir "lib"
$mainJar = if (Test-Path $libDir) {
    Get-ChildItem -Path $libDir -Filter "org.apache.felix.main-*.jar" | Select-Object -First 1
} else {
    $null
}
$bundleDir = Join-Path $distDir "bundle"
$cacheDir = Join-Path $scriptDir "felix-cache"
# Module 5 accounts and points are kept here between runs (not part of the cache that is cleaned below)
$dataDir = if ($env:BMS_MODULE5_DATA_DIR) { $env:BMS_MODULE5_DATA_DIR } else { Join-Path $scriptDir "bms-data" }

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
Write-Host "  Commands : lb | bms:status | bms:shows | bms:demo | bms:reconfig 45 90 60 | m1:help | m2:help | m2:status | m2:seatmap 1 | m3:help | m3:status | m5:help | m5:status | stop <id> | start <id> | stop 0"
Write-Host ""

& java `
    "-Dfile.encoding=UTF-8" `
    "-Dfelix.auto.deploy.dir=$bundleDir" `
    "-Dfelix.auto.deploy.action=install,start" `
    "-Dorg.osgi.framework.storage=$cacheDir" `
    "-Dbms.module5.data.dir=$dataDir" `
    "-Dorg.osgi.framework.storage.clean=onFirstInit" `
    -jar $mainJar.FullName
