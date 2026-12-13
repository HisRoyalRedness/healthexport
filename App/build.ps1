# Builds the HealthExport APK in Docker. Nothing is installed on the PC.
#   .\build.ps1            unit tests + signed release APK in dist\
#   .\build.ps1 -TestOnly  unit tests only
# Gradle caches and build output live in Docker volumes, not in this Google Drive-synced folder.
param([switch]$TestOnly)
$ErrorActionPreference = 'Stop'

$image = 'healthexport-build:1'
$src = $PSScriptRoot

docker build -t $image "$src\docker"
if ($LASTEXITCODE) { throw 'docker build failed' }

$run = @('run', '--rm',
    '-v', "${src}:/src",
    '-v', 'healthexport-gradle:/gradle',
    '-v', 'healthexport-out:/out',
    '-e', 'GRADLE_USER_HOME=/gradle',
    '-e', 'HE_BUILD_ROOT=/out/build',
    $image)

# One fixed signing key, created once: its SHA-1 is registered with the Google OAuth client.
$props = Join-Path $src 'signing\keystore.properties'
if (-not (Test-Path $props)) {
    New-Item -ItemType Directory -Force (Join-Path $src 'signing') | Out-Null
    $pw = -join ((48..57) + (65..90) + (97..122) | Get-Random -Count 24 | ForEach-Object { [char]$_ })
    & docker @run keytool -genkeypair -keystore /src/signing/release.jks -alias healthexport `
        -keyalg RSA -keysize 2048 -validity 10000 -storepass $pw -keypass $pw -dname 'CN=HealthExport'
    if ($LASTEXITCODE) { throw 'keytool failed' }
    @("storeFile=release.jks", "storePassword=$pw", "keyAlias=healthexport", "keyPassword=$pw") |
        Set-Content -Encoding ascii $props
}

$tasks = if ($TestOnly) { @('testReleaseUnitTest') } else { @('testReleaseUnitTest', 'assembleRelease') }
& docker @run gradle -p /src --no-daemon --console=plain `
    --project-cache-dir /out/project-cache '-Pkotlin.project.persistent.dir=/out/kotlin' @tasks
if ($LASTEXITCODE) { throw 'gradle build failed' }

if (-not $TestOnly) {
    & docker @run sh -c 'cp /out/build/app/outputs/apk/release/app-release.apk /src/dist/HealthExport.apk'
    if ($LASTEXITCODE) { throw 'copying the APK failed' }
    Write-Host "APK: $src\dist\HealthExport.apk"
}

$pwLine = (Get-Content $props | Where-Object { $_ -like 'storePassword=*' }) -replace '^storePassword=', ''
Write-Host 'Signing certificate SHA-1 (for the Google OAuth client):'
& docker @run sh -c "keytool -list -v -keystore /src/signing/release.jks -storepass $pwLine | grep 'SHA1:'"
