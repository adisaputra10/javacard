# Membuat kalkulator.cap dari workspace\JCProject, contoh applet untuk tombol "Tambah applet".
$ErrorActionPreference = 'Stop'
$c = $PSScriptRoot; $r = Split-Path (Split-Path $c); $tl = "$r\jcdk-tools-26.0"
. "$(Split-Path $c)\java.ps1"
$p = Get-Item 'C:\Program Files\Infineon Technologies\Java Card IDE *\eclipse\plugins' | Select-Object -Last 1 -ExpandProperty FullName
$ecj = (Get-Item "$p\org.eclipse.jdt.core.compiler.batch_*.jar")[0].FullName
$exp = (Get-Item "$p\com.infineon.jcide.gp221v16_*\gp16")[0].FullName
& $java -jar $ecj -source 1.8 -target 1.8 -nowarn -cp "$tl\lib\api_classic-3.1.0.jar" -d "$c\build\kelas" "$r\workspace\JCProject\src"
if ($LASTEXITCODE) { throw 'Kompilasi gagal' }
$ErrorActionPreference = 'Continue'
& $java "-Djc.home=$tl" -cp "$tl\lib\*" com.sun.javacard.converter.Main -nobanner -target 3.1.0 -out CAP -exportpath $exp -classdir "$c\build\kelas" -d "$c\build\cap" -applet 0xF0:0x4B:0x41:0x4C:0x4B:0x01 MyApplet com.infineon.jcpackage 0xF0:0x4B:0x41:0x4C:0x4B 1.0
if ($LASTEXITCODE) { throw 'Pembuatan CAP gagal' }
Copy-Item "$c\build\cap\com\infineon\jcpackage\javacard\jcpackage.cap" "$c\kalkulator.cap"
"Selesai: $c\kalkulator.cap"
