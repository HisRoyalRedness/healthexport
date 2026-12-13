# Installs dist\HealthExport.apk on the phone over Android wireless debugging, using adb in the build container.
# On the phone: Settings > Developer options > Wireless debugging (phone and PC on the same Wi-Fi).
#   First time:  .\install.ps1 -Pair 192.168.1.50:37123 -Code 123456   ("Pair device with pairing code" screen)
#   Then:        .\install.ps1 -Connect 192.168.1.50:41234              (IP address & port on the Wireless debugging screen)
# The adb key is kept in a Docker volume, so pairing is needed only once.
param([string]$Pair, [string]$Code, [Parameter(Mandatory)][string]$Connect)
$ErrorActionPreference = 'Stop'

$run = @('run', '--rm', '-v', "${PSScriptRoot}:/src", '-v', 'healthexport-adb:/root/.android', 'healthexport-build:1')
$script = ''
if ($Pair) { $script += "adb pair $Pair $Code && " }
$script += "adb connect $Connect && sleep 2 && adb -s $Connect install -r /src/dist/HealthExport.apk"
& docker @run sh -c $script
if ($LASTEXITCODE) { throw 'install failed' }
