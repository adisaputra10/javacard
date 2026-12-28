# Membuka aplikasi JavaFX.
#   .\jalankan.ps1            reader PC/SC: kartu fisik atau simulator Infineon (jalankan simulatornya dari Java Card IDE dulu)
#   .\jalankan.ps1 -Oracle    menyalakan juga simulator Oracle, dimatikan lagi saat aplikasi ditutup
#   .\jalankan.ps1 -Uji       uji otomatis di simulator Oracle; tangkapan layar di folder hasil
#   .\jalankan.ps1 -UjiInfineon  uji sambung otomatis: simulator Infineon dinyalakan dan dimatikan selagi aplikasi terbuka; -Cap memilih berkas CAP yang ditambahkan
#   .\jalankan.ps1 -UjiSimulator  uji menu Simulator dalam keadaan seperti aplikasi yang baru dipasang (Infineon dan Oracle)
param([switch]$UjiSimulator, [switch]$Oracle, [switch]$Uji, [switch]$UjiInfineon, [string]$Cap, [int]$Port = 9126)
$ErrorActionPreference = 'Stop'
$u = $PSScriptRoot; $r = Split-Path $u; $e = "$r\emrtd"
. "$u\java.ps1"
if (-not (Test-Path "$u\build\gaya.css")) { & "$u\build.ps1" }

$mp = "$u\lib"; $modul = 'javafx.controls,java.smartcardio,jdk.crypto.ec'
$opsi = @("-Demrtd.data=$e\data", "-Demrtd.cap=$e\build\cap\id\training\emrtd\javacard\emrtd.cap",
  "-Dkartu.repo=$r")
# Kunci induk hanya dipakai kalau sudah ada; aplikasi ini tidak pernah membuat yang baru.
if (Test-Path "$e\data\kunci\induk.dpapi") { . "$e\kunci.ps1" } else { 'Kunci induk tidak ada: hanya membaca paspor.' }

$sim = $null; $kode = 1
try {
  if ($Oracle -or $Uji) {
    $simDir = "$r\cli-test\simulator"
    $null = New-Item -ItemType Directory -Force "$u\hasil"
    $sim = Start-Process "$simDir\jcsw.exe" -ArgumentList "-p=$Port" -WorkingDirectory $simDir -PassThru -WindowStyle Hidden -RedirectStandardOutput "$u\hasil\simulator.log" -RedirectStandardError "$u\hasil\simulator.err.log"
    Start-Sleep 2
    $mp += ";$r\jcdk-simulator-26.0\client\COMService\socketprovider.jar"
    $modul += ',ALL-MODULE-PATH'
    $opsi += "-Doracle.port=$Port"
  }
  if ($Uji) {
    # Rak applet khusus uji, supaya applet milik pengguna tidak tersentuh.
    if (Test-Path "$u\hasil\rak") { Remove-Item -Recurse -Force "$u\hasil\rak" }
    if (-not (Test-Path "$u\contoh\kalkulator.cap")) { & "$u\contoh\build.ps1" }
    $opsi += "-Dkartu.rak=$u\hasil\rak", "-Dcontoh=$u\contoh"
  }
  if ($UjiSimulator) {
    Remove-Item Env:EMRTD_MASTER -ErrorAction SilentlyContinue
    if (Test-Path "$u\hasil\dasar") { Remove-Item -Recurse -Force "$u\hasil\dasar" }
    # Tanpa letak repo dan tanpa kunci; data seperti di dalam installer.
    $opsi = @("-Demrtd.data=$r\installer\data", "-Demrtd.cap=$r\installer\data\emrtd.cap", "-Dkartu.dasar=$u\hasil\dasar", "-Dterpasang=$r")
  }
  if ($UjiInfineon) {
    if (Get-Process WinSimulatorRelease -ErrorAction SilentlyContinue) { throw 'Matikan dulu simulator Infineon yang sedang jalan' }
    $ws = Get-Item 'C:\Program Files\Infineon Technologies\Java Card IDE *\eclipse\plugins\com.infineon.jcide.target.secora.*\JC_Platform\Simulator\*\WinSimulatorRelease.exe' | Select-Object -Last 1 -ExpandProperty FullName
    $null = New-Item -ItemType Directory -Force "$u\hasil\rak"
    $opsi += "-Dinfineon=$ws|-readerNumber=0|-isdScpConfig=0x03:0x10|-nvmSize=236544|-ramSize=7868|-stckPreScal=13", "-Dkartu.rak=$u\hasil\rak"
  }
  if ($Cap) { $opsi += "-Duji.cap=$((Get-Item $Cap).FullName)" }
  $kelas = if ($Uji -or $UjiInfineon -or $UjiSimulator) { 'id.training.kartu.uji.Uji' } else { 'id.training.kartu.aplikasi.Utama' }
  $ErrorActionPreference = 'Continue'
  & $java @opsi "-Dhasil=$u\hasil" -p $mp --add-modules $modul -cp "$u\build" $kelas
  $kode = $LASTEXITCODE
} finally {
  if ($sim -and -not $sim.HasExited) { $sim.Kill() }
  Remove-Item Env:EMRTD_MASTER -ErrorAction SilentlyContinue
}
exit $kode
