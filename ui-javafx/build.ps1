# Mengompilasi aplikasi JavaFX. JavaFX (3 berkas, sekitar 9 MB) diunduh sekali dari Maven Central dan diperiksa SHA-1-nya.
$ErrorActionPreference = 'Stop'
$u = $PSScriptRoot
. "$u\java.ps1"
$versi = '21.0.8'
$jar = @{ base = 'c000208028c983b9ccf85b57c74e0e74f85849f0'; graphics = 'f3aba10d2c9f767e41831aeed6e1cd5418299c03'; controls = 'ed4a6cb56461d8536e339abf8d7f771e4acf9054' }
$null = New-Item -ItemType Directory -Force "$u\lib"
foreach ($m in $jar.Keys) {
  $f = "$u\lib\javafx-$m-$versi-win.jar"
  if (-not (Test-Path $f)) {
    "Unduh JavaFX $m"
    [Net.ServicePointManager]::SecurityProtocol = 'Tls12'
    (New-Object Net.WebClient).DownloadFile("https://repo1.maven.org/maven2/org/openjfx/javafx-$m/$versi/javafx-$m-$versi-win.jar", $f)
  }
  if ((Get-FileHash $f -Algorithm SHA1).Hash -ne $jar[$m]) { Remove-Item $f; throw "JavaFX $m rusak atau berubah; jalankan lagi" }
}
if (Test-Path "$u\build") { Remove-Item -Recurse -Force "$u\build" }
$null = New-Item -ItemType Directory "$u\build"
$src = (Get-ChildItem "$u\src", "$u\uji" -Recurse -Filter *.java).FullName
& $java -m jdk.compiler/com.sun.tools.javac.Main -encoding UTF-8 --release 21 -Xlint:all,-serial -p "$u\lib" --add-modules javafx.controls,java.smartcardio -d "$u\build" $src
if ($LASTEXITCODE) { throw 'Kompilasi gagal' }
Copy-Item -Recurse "$u\sumber\*" "$u\build"
"Selesai: $u\build"
