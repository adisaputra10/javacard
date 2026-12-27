# Cadangan kunci induk yang dilindungi kata sandi. Jalankan sendiri; kata sandi diketik di sini dan tidak disimpan.
#   .\cadangan-kunci.ps1 -Buat       membuat berkas cadangan, lalu memeriksa bahwa berkas itu bisa dibuka
#   .\cadangan-kunci.ps1 -Pulihkan   mengembalikan kunci induk dari berkas cadangan
param([switch]$Buat, [switch]$Pulihkan,
  [string]$Berkas = "$PSScriptRoot\data\kunci\cadangan-induk.json",
  [string]$Induk = "$PSScriptRoot\data\kunci\induk.dpapi",
  [securestring]$Sandi)
$ErrorActionPreference = 'Stop'
if ($Buat -eq $Pulihkan) { throw 'Pilih salah satu: -Buat atau -Pulihkan' }
Add-Type -AssemblyName System.Security
$dpapi = [Security.Cryptography.ProtectedData]
$putaran = 600000
$tanda = [Text.Encoding]::UTF8.GetBytes('emrtd-induk-v1')

function Get-KunciSandi([securestring]$s, [byte[]]$garam, [int]$n) {
  $teks = [Net.NetworkCredential]::new('', $s).Password
  , [Security.Cryptography.Rfc2898DeriveBytes]::Pbkdf2($teks, $garam, $n, [Security.Cryptography.HashAlgorithmName]::SHA256, 32)
}
function Open-Cadangan([string]$f, [securestring]$s) {
  $j = Get-Content $f -Raw | ConvertFrom-Json
  $k = Get-KunciSandi $s ([Convert]::FromBase64String($j.garam)) $j.putaran
  $isi = [Convert]::FromBase64String($j.isi); $polos = [byte[]]::new($isi.Length)
  $gcm = [Security.Cryptography.AesGcm]::new($k, 16)
  try { $gcm.Decrypt([Convert]::FromBase64String($j.iv), $isi, [Convert]::FromBase64String($j.tag), $polos, $tanda) }
  catch { throw 'Kata sandi salah atau berkas cadangan rusak.' }
  finally { $gcm.Dispose() }
  , $polos
}

if ($Buat) {
  if (-not (Test-Path $Induk)) { throw "Kunci induk belum ada: $Induk" }
  if (Test-Path $Berkas) { throw "Cadangan sudah ada: $Berkas. Pindahkan dulu, atau pilih nama lain dengan -Berkas." }
  if (-not $Sandi) {
    $Sandi = Read-Host 'Kata sandi cadangan (minimal 12 huruf)' -AsSecureString
    $ulang = Read-Host 'Ulangi kata sandi' -AsSecureString
    if ([Net.NetworkCredential]::new('', $Sandi).Password -cne [Net.NetworkCredential]::new('', $ulang).Password) { throw 'Kata sandi tidak sama.' }
  }
  if ($Sandi.Length -lt 12) { throw 'Kata sandi terlalu pendek (minimal 12).' }
  $polos = $dpapi::Unprotect([IO.File]::ReadAllBytes($Induk), $null, 'CurrentUser')
  $garam = [Security.Cryptography.RandomNumberGenerator]::GetBytes(16)
  $iv = [Security.Cryptography.RandomNumberGenerator]::GetBytes(12)
  $isi = [byte[]]::new($polos.Length); $tag = [byte[]]::new(16)
  $gcm = [Security.Cryptography.AesGcm]::new((Get-KunciSandi $Sandi $garam $putaran), 16)
  $gcm.Encrypt($iv, $polos, $isi, $tag, $tanda); $gcm.Dispose()
  [ordered]@{ versi = 1; putaran = $putaran; garam = [Convert]::ToBase64String($garam); iv = [Convert]::ToBase64String($iv)
    isi = [Convert]::ToBase64String($isi); tag = [Convert]::ToBase64String($tag) } | ConvertTo-Json | Set-Content $Berkas
  $cek = Open-Cadangan $Berkas $Sandi
  $sama = [Security.Cryptography.CryptographicOperations]::FixedTimeEquals($cek, $polos)
  [Array]::Clear($polos); [Array]::Clear($cek)
  if (-not $sama) { throw 'Cadangan tidak cocok dengan kunci induk.' }
  "Cadangan dibuat dan sudah dicoba dibuka: $Berkas"
  "Salin berkas ini bersama folder data\pki dan data\pki-eac ke tempat lain (misalnya USB). Simpan kata sandinya terpisah."
} else {
  if (-not $Sandi) { $Sandi = Read-Host 'Kata sandi cadangan' -AsSecureString }
  $polos = Open-Cadangan $Berkas $Sandi
  if (Test-Path $Induk) {
    $lama = "$Induk.lama-$(Get-Date -Format yyyyMMdd-HHmmss)"
    Move-Item $Induk $lama
    "Kunci induk yang ada disimpan sebagai: $lama"
  }
  $null = New-Item -ItemType Directory -Force (Split-Path $Induk)
  [IO.File]::WriteAllBytes($Induk, $dpapi::Protect($polos, $null, 'CurrentUser')); [Array]::Clear($polos)
  "Kunci induk dipulihkan: $Induk"
}
