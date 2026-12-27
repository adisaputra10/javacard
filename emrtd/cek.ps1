# Status simulator dan pembaca kartu. Hanya membaca, tidak mengubah apa pun.
$java = (Get-Item 'C:\Program Files\Infineon Technologies\Java Card IDE 6.0\eclipse\plugins\org.eclipse.justj.openjdk.hotspot.jre.full.stripped.win32.x86_64_*\jre\bin\java.exe')[0].FullName
'Simulator yang jalan:'
$sim = Get-Process jcsw, WinSimulatorRelease -ErrorAction SilentlyContinue
if (-not $sim) { '  (tidak ada)' }
foreach ($x in $sim) {
  $nama = if ($x.Name -eq 'jcsw') { 'Oracle' } else { 'Infineon' }
  $port = (Get-NetTCPConnection -State Listen -OwningProcess $x.Id -ErrorAction SilentlyContinue).LocalPort -join ', '
  "  $nama (PID $($x.Id)), mulai $($x.StartTime.ToString('dd MMM HH:mm'))$(if ($port) { ", port $port" })"
}
"Sesi ini lewat RDP: $(if ((query session) -match '^>rdp-tcp#\d+') { 'ya (pembaca yang tercolok di PC ini tersembunyi)' } else { 'tidak' })"
'Pembaca terpasang di PC ini:'
Get-PnpDevice -PresentOnly -Class SmartCardReader -ErrorAction SilentlyContinue | ForEach-Object { "  $($_.FriendlyName) : $($_.Status)" }
'Pembaca yang bisa dipakai program saat ini:'
& $java -cp "$PSScriptRoot\build\alat;$(Split-Path $PSScriptRoot)\jcdk-simulator-26.0\client\AMService\amservice.jar" Emrtd cek
