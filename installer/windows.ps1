# Membuat installer Windows (.msi) dan versi portabel (.exe). JavaFX di hasil\javafx, Rust di hasil\rust.
# Tidak perlu hak Administrator, baik membuat maupun memasang.
#   .\windows.ps1             JavaFX
#   .\windows.ps1 -Rust       Rust saja
#   .\windows.ps1 -JavaFx     JavaFX saja
#   .\windows.ps1 -Data       hanya menyiapkan installer\data, untuk disalin ke Mac
param([switch]$JavaFx, [switch]$Rust, [switch]$Data, [string]$Versi = '1.0.0', [string]$Hasil = "$PSScriptRoot\hasil")
$ErrorActionPreference = 'Stop'
$i = $PSScriptRoot; $r = Split-Path $i; $alat = "$i\alat"; $kerja = "$i\kerja"
if (-not ($JavaFx -or $Rust -or $Data)) { $JavaFx = $true }
$null = New-Item -ItemType Directory -Force $alat, "$hasil\javafx", "$hasil\rust", $kerja
Add-Type -AssemblyName System.IO.Compression, System.IO.Compression.FileSystem

function Get-Alat($url, $sha, $ke) {
  if (Test-Path $ke) { return }
  "Unduh $url"
  [Net.ServicePointManager]::SecurityProtocol = 'Tls12'
  (New-Object Net.WebClient).DownloadFile($url, "$alat\unduhan.zip")
  if ((Get-FileHash "$alat\unduhan.zip").Hash -ne $sha) { Remove-Item "$alat\unduhan.zip"; throw "Unduhan rusak atau berubah: $url" }
  $tujuan = if ($ke -like '*wix') { $ke } else { $alat }
  [IO.Compression.ZipFile]::ExtractToDirectory("$alat\unduhan.zip", $tujuan)
  Remove-Item "$alat\unduhan.zip"
}

# --- Data yang ikut di dalam installer: hanya yang boleh diketahui umum. Kunci tidak pernah disalin.
$d = "$i\data"
if (Test-Path $d) { Remove-Item -Recurse -Force $d }
$null = New-Item -ItemType Directory -Force "$d\pki"
Copy-Item "$r\emrtd\data\paspor.properties" $d
Copy-Item "$r\emrtd\data\pki\csca.cer" "$d\pki"
Copy-Item "$r\emrtd\build\cap\id\training\emrtd\javacard\emrtd.cap" $d
# Buang .class dan info debug dari CAP: isinya mudah dijadikan kode sumber lagi dan tidak dipakai kartu.
$z = [IO.Compression.ZipFile]::Open("$d\emrtd.cap", 'Update')
try { @($z.Entries | Where-Object { $_.Name -notlike '*.cap' -or $_.Name -eq 'Debug.cap' }) | ForEach-Object { $_.Delete() } } finally { $z.Dispose() }
$asing = Get-ChildItem $d -Recurse -File | Where-Object { $_.Name -notin 'paspor.properties', 'csca.cer', 'emrtd.cap' }
if ($asing) { throw "Berkas tak terduga di data installer: $asing" }
if ($Data) { "Siap: $d"; if (-not ($JavaFx -or $Rust)) { exit 0 } }

$wix = "$alat\wix"
Get-Alat 'https://github.com/wixtoolset/wix3/releases/download/wix3141rtm/wix314-binaries.zip' '6ac824e1642d6f7277d0ed7ea09411a508f6116ba6fae0aa5f2c7daa2ff43d31' $wix

if ($JavaFx) {
  $jdk = "$alat\jdk-21.0.13.1+2"
  Get-Alat 'https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13.1%2B2/OpenJDK21U-jdk_x64_windows_hotspot_21.0.13.1_2.zip' 'bbebea1469996b276683c9299c227b294f85c847039c82633218186a4ad4fbf2' $jdk
  & "$r\ui-javafx\build.ps1"
  $masuk = "$kerja\javafx"
  if (Test-Path $masuk) { Remove-Item -Recurse -Force $masuk }
  $null = New-Item -ItemType Directory "$masuk\kelas"
  Copy-Item -Recurse "$r\ui-javafx\build\*" "$masuk\kelas"
  Remove-Item -Recurse -Force "$masuk\kelas\id\training\kartu\uji"
  $null = New-Item -ItemType Directory "$masuk\isi"
  & "$jdk\bin\jar.exe" --create --file "$masuk\isi\kartu.jar" -C "$masuk\kelas" .
  if ($LASTEXITCODE) { throw 'jar gagal' }
  Copy-Item -Recurse $d "$masuk\isi\data"
  $env:PATH = "$wix;$env:PATH"
  $nama = 'Kartu Applet JavaFX'
  $portabel = "$hasil\javafx\$nama"
  # Folder yang sedang dipakai tidak boleh terhapus sebagian.
  if (Get-Process | Where-Object { $_.Path -like "$portabel\*" }) { throw "Tutup dulu aplikasi yang jalan dari $portabel" }
  if (Test-Path $portabel) { Remove-Item -Recurse -Force $portabel }
  # Portabel dulu: satu folder berisi .exe yang langsung bisa dijalankan. Installer dibuat dari folder yang sama.
  & "$jdk\bin\jpackage.exe" --type app-image --name $nama --app-version $Versi --vendor 'Latihan Java Card' `
    --input "$masuk\isi" --main-jar kartu.jar --main-class id.training.kartu.aplikasi.Utama `
    --module-path "$r\ui-javafx\lib" --add-modules javafx.controls,java.smartcardio,jdk.crypto.ec `
    --java-options '-Demrtd.data=$APPDIR/data' --java-options '-Demrtd.cap=$APPDIR/data/emrtd.cap' --dest "$hasil\javafx"
  if ($LASTEXITCODE) { throw 'jpackage (portabel) gagal' }
  & "$jdk\bin\jpackage.exe" --type msi --name $nama --app-version $Versi --vendor 'Latihan Java Card' --app-image $portabel `
    --win-per-user-install --win-menu --win-menu-group 'Kartu Applet' --win-shortcut --win-dir-chooser --win-upgrade-uuid 6d0f5c0e-3f0b-4c55-9d43-0b2c7a1e4f11 --dest "$hasil\javafx"
  if ($LASTEXITCODE) { throw 'jpackage (msi) gagal' }
}

if ($Rust) {
  . "$r\ui-rust\rust.ps1"
  $ErrorActionPreference = 'Continue'
  $env:KARTU_VERSI = $Versi
  cargo build --release --manifest-path "$r\ui-rust\Cargo.toml"
  if ($LASTEXITCODE) { throw 'Kompilasi Rust gagal' }
  $ErrorActionPreference = 'Stop'
  $msi = "$hasil\rust\Kartu Applet Rust-$Versi.msi"
  & "$wix\candle.exe" -nologo -arch x64 "-dVersi=$Versi" "-dProgram=$r\ui-rust\target\release\kartu.exe" "-dData=$d" -out "$kerja\rust.wixobj" "$i\rust.wxs"
  if ($LASTEXITCODE) { throw 'candle gagal' }
  & "$wix\light.exe" -nologo -sice:ICE91 -ext WixUIExtension -spdb -out $msi "$kerja\rust.wixobj"
  if ($LASTEXITCODE) { throw 'light gagal' }
  $portabel = "$hasil\rust\Kartu Applet Rust"
  if (Get-Process | Where-Object { $_.Path -like "$portabel\*" }) { throw "Tutup dulu aplikasi yang jalan dari $portabel" }
  if (Test-Path $portabel) { Remove-Item -Recurse -Force $portabel }
  $null = New-Item -ItemType Directory $portabel
  Copy-Item "$r\ui-rust\target\release\kartu.exe" "$portabel\Kartu Applet Rust.exe"
  Copy-Item -Recurse $d "$portabel\data"
}
Get-ChildItem $hasil -Recurse -File -Include *.msi, "Kartu Applet*.exe" | ForEach-Object { '{0}  {1:N1} MB' -f $_.FullName, ($_.Length / 1MB) }
