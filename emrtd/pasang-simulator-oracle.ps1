# Menyiapkan simulator Oracle dari dua kit yang sudah diunduh dan diekstrak. Cukup sekali.
#   .\pasang-simulator-oracle.ps1 -Simulator 'C:\Unduhan\java_card_devkit_simulator-win-bin-...' -Tools 'C:\Unduhan\java_card_devkit_tools-bin-...'
# Kunci kartu simulator dibuat acak dan disimpan di cli-test\client.config.properties (tidak ikut Git).
param([Parameter(Mandatory)][string]$Simulator, [Parameter(Mandatory)][string]$Tools, [string]$Tujuan)
$ErrorActionPreference = 'Stop'
# Tidak dijadikan nilai bawaan parameter: di sana $PSScriptRoot masih kosong kalau skrip dijalankan dengan -File.
if (-not $Tujuan) { $Tujuan = Split-Path $PSScriptRoot }
. "$(Split-Path $PSScriptRoot)\ui-javafx\java.ps1"
foreach ($f in "$Simulator\runtime\bin\jcsw.exe", "$Simulator\tools\Configurator.jar", "$Simulator\client\COMService\socketprovider.jar", "$Tools\lib\tools.jar") {
  if (-not (Test-Path $f)) { throw "Tidak ditemukan: $f. Pilih folder hasil ekstrak yang langsung berisi folder runtime (Simulator) atau lib (Tools)." }
}
$sim = "$Tujuan\cli-test\simulator"; $kunci = "$Tujuan\cli-test\client.config.properties"
# Kunci tertanam di jcsw.exe dan tercatat di berkas ini, jadi keduanya harus selalu dibuat bersamaan.
foreach ($f in "$sim\jcsw.exe", $kunci) { if (Test-Path $f) { throw "Sudah ada: $f. Hapus jcsw.exe dan client.config.properties dulu kalau ingin memasang ulang." } }

foreach ($p in @($Simulator, "$Tujuan\jcdk-simulator-26.0"), @($Tools, "$Tujuan\jcdk-tools-26.0")) {
  if (Test-Path $p[1]) { "Sudah ada, dilewati: $($p[1])" } else { Copy-Item -Recurse $p[0] $p[1]; "Disalin: $($p[1])" }
}
$null = New-Item -ItemType Directory -Force $sim
Copy-Item "$Simulator\runtime\bin\*" $sim
Unblock-File "$sim\*"

$acak = [Security.Cryptography.RandomNumberGenerator]::Create()
$k = 1..3 | ForEach-Object { $b = New-Object byte[] 16; $acak.GetBytes($b); -join ($b | ForEach-Object { $_.ToString('X2') }) }
$b = New-Object byte[] 4; $acak.GetBytes($b); $pin = -join ($b | ForEach-Object { '3' + ($_ % 10) })
$ErrorActionPreference = 'Continue'
& $java -jar "$Simulator\tools\Configurator.jar" -binary "$sim\jcsw.exe" -SCP-keyset 10 $k[0] $k[1] $k[2] -global-pin $pin 03
if ($LASTEXITCODE) { Remove-Item "$sim\jcsw.exe"; throw 'Kunci gagal dimasukkan ke jcsw.exe' }
$isi = "A000000151000000_scp03enc_10=$($k[0])", "A000000151000000_scp03mac_10=$($k[1])", "A000000151000000_scp03dek_10=$($k[2])"
[IO.File]::WriteAllLines($kunci, $isi)
"Selesai. Coba dari aplikasi: menu Simulator > Nyalakan simulator Oracle."
