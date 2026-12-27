# Perso, tap, dan uji paspor di simulator Oracle (jalan juga di dalam sesi RDP).
#   .\jalankan.ps1           perso + tap + uji
#   .\jalankan.ps1 -Buka     sama, lalu buka laporan hasil tap
param([int]$Port = 9125, [switch]$Buka)
$ErrorActionPreference = 'Stop'
$e = $PSScriptRoot; $r = Split-Path $e; $s = "$r\jcdk-simulator-26.0"; $simDir = "$r\cli-test\simulator"
$java = (Get-Item 'C:\Program Files\Infineon Technologies\Java Card IDE 6.0\eclipse\plugins\org.eclipse.justj.openjdk.hotspot.jre.full.stripped.win32.x86_64_*\jre\bin\java.exe')[0].FullName
$mp = "$s\client\AMService\amservice.jar;$s\client\COMService\socketprovider.jar"
$cap = "$e\build\cap\id\training\emrtd\javacard\emrtd.cap"
if (-not (Test-Path $cap)) { & "$e\build.ps1" }
$null = New-Item -ItemType Directory -Force "$e\hasil"
. "$e\kunci.ps1"

# Kartu simulator baru di port sendiri, supaya tidak mengganggu simulator lain yang sedang jalan.
$sim = Start-Process "$simDir\jcsw.exe" -ArgumentList "-p=$Port" -WorkingDirectory $simDir -PassThru -WindowStyle Hidden -RedirectStandardOutput "$e\hasil\simulator.log" -RedirectStandardError "$e\hasil\simulator.err.log"
$kode = 1
try {
  Start-Sleep 2
  foreach ($langkah in 'perso', 'tap', 'tap-can', 'uji') {
    "`n=== $($langkah.ToUpper()) ==="
    & $java -p $mp --add-modules ALL-MODULE-PATH,java.smartcardio,jdk.crypto.ec -cp "$e\build\alat" Emrtd $langkah "-dir=$e" "-host=socket:localhost:$Port" "-cap=$cap" "-props=$r\cli-test\client.config.properties"
    $kode = $LASTEXITCODE
    if ($kode) { break }
  }
} finally { if (-not $sim.HasExited) { $sim.Kill() }; Remove-Item Env:EMRTD_MASTER -ErrorAction SilentlyContinue }
"`nHASIL: exit $kode (0 = lulus)"
if ($Buka -and $kode -eq 0) { Start-Process "$e\hasil\hasil-tap.html" }
exit $kode
