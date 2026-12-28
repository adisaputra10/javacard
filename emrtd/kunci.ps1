# Menyiapkan kunci induk penerbit. Dibuat acak di PC ini sekali, lalu dibungkus DPAPI Windows:
# hanya akun Windows ini, di PC ini, yang bisa membukanya. Kunci tidak pernah ditampilkan.
# Dipanggil dari skrip lain dengan titik (dot-source); mengisi $env:EMRTD_MASTER untuk proses anak.
$berkasInduk = "$PSScriptRoot\data\kunci\induk.dpapi"
Add-Type -AssemblyName System.Security
if (-not (Test-Path $berkasInduk)) {
  $null = New-Item -ItemType Directory -Force (Split-Path $berkasInduk)
  $acak = $($b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); ,$b)
  [IO.File]::WriteAllBytes($berkasInduk, [Security.Cryptography.ProtectedData]::Protect($acak, $null, 'CurrentUser'))
  [Array]::Clear($acak,0,$acak.Length)
  "Kunci induk baru dibuat: $berkasInduk"
}
$polosInduk = [Security.Cryptography.ProtectedData]::Unprotect([IO.File]::ReadAllBytes($berkasInduk), $null, 'CurrentUser')
$env:EMRTD_MASTER = (-join ($polosInduk | ForEach-Object { $_.ToString("X2") }))
[Array]::Clear($polosInduk,0,$polosInduk.Length)
