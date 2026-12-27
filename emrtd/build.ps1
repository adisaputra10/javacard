# Membuat CAP applet eMRTD (Java Card 3.1) dan mengompilasi program perso/tap.
$ErrorActionPreference = 'Stop'
$e = $PSScriptRoot; $r = Split-Path $e; $tl = "$r\jcdk-tools-26.0"; $s = "$r\jcdk-simulator-26.0"
$p = 'C:\Program Files\Infineon Technologies\Java Card IDE 6.0\eclipse\plugins'
$java = (Get-Item "$p\org.eclipse.justj.openjdk.hotspot.jre.full.stripped.win32.x86_64_*\jre\bin\java.exe")[0].FullName
$ecj = (Get-Item "$p\org.eclipse.jdt.core.compiler.batch_*.jar")[0].FullName
$gp = "$p\com.infineon.jcide.gp221v16_4.4.2\gp16"

& $java -jar $ecj -source 1.8 -target 1.8 -g -nowarn -cp "$tl\lib\api_classic-3.1.0.jar;$gp\gpapi-globalplatform.jar" -d "$e\build\applet" "$e\applet\src"
if ($LASTEXITCODE) { throw 'Kompilasi applet gagal' }
# Paket F0454D525444, applet F0454D52544401. AID instance ICAO (A0000002471001) diberikan saat install.
& $java "-Djc.home=$tl" -cp "$tl\lib\*" com.sun.javacard.converter.Main -nobanner -target 3.1.0 -out CAP EXP -exportpath $gp -classdir "$e\build\applet" -d "$e\build\cap" -applet 0xF0:0x45:0x4D:0x52:0x54:0x44:0x01 EmrtdApplet id.training.emrtd 0xF0:0x45:0x4D:0x52:0x54:0x44 1.0
if ($LASTEXITCODE) { throw 'Pembuatan CAP gagal' }

if (Test-Path "$e\alat\src") {
  & $java -jar $ecj -encoding UTF-8 -source 17 -target 17 -nowarn -cp "$s\client\AMService\amservice.jar;$s\client\COMService\socketprovider.jar;$r\cli-test\helper\smartcardio" -d "$e\build\alat" "$e\alat\src"
  if ($LASTEXITCODE) { throw 'Kompilasi alat gagal' }
}
Get-ChildItem "$e\build\cap" -Recurse -Filter *.cap | ForEach-Object { "CAP: $($_.FullName) ($($_.Length) byte)" }
