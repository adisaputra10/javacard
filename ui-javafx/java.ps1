# Mencari Java 21: JAVA_HOME kalau versinya 21 ke atas, kalau tidak Java bawaan Java Card IDE.
$java = $null
if ($env:JAVA_HOME -and (Test-Path "$env:JAVA_HOME\release") -and (Get-Content "$env:JAVA_HOME\release" -Raw) -match 'JAVA_VERSION="(\d+)' -and [int]$Matches[1] -ge 21) {
  $java = "$env:JAVA_HOME\bin\java.exe"
} else {
  $java = Get-Item 'C:\Program Files\Infineon Technologies\Java Card IDE *\eclipse\plugins\org.eclipse.justj.openjdk.hotspot.jre.full.stripped.win32.x86_64_*\jre\bin\java.exe' -ErrorAction SilentlyContinue | Select-Object -Last 1 -ExpandProperty FullName
}
if (-not $java) { throw 'Java 21 tidak ditemukan. Pasang JDK 21 lalu isi JAVA_HOME.' }
