#!/bin/bash
# Membuat installer Mac (.dmg). Jalankan di Mac; tidak bisa dibuat dari Windows.
#   ./mac.sh          JavaFX dan Rust
#   ./mac.sh javafx   JavaFX saja
#   ./mac.sh rust     Rust saja
# Perlu: Xcode Command Line Tools; JDK 21 lengkap untuk JavaFX; Rust untuk versi Rust.
# Perlu juga folder installer/data, dibuat di Windows dengan: .\windows.ps1 -Data
set -euo pipefail
i="$(cd "$(dirname "$0")" && pwd)"
r="$(dirname "$i")"
versi="${VERSI:-1.0.0}"
apa="${1:-semua}"
hasil="$i/hasil"
kerja="$i/kerja"
arsitektur="$(uname -m)"
[ "$(uname -s)" = Darwin ] || { echo "Skrip ini hanya untuk Mac" >&2; exit 1; }
case "$apa" in semua|javafx|rust) ;; *) echo "Pilihan: semua, javafx, atau rust" >&2; exit 1 ;; esac
for f in emrtd.cap paspor.properties pki/csca.cer; do
  [ -f "$i/data/$f" ] || { echo "installer/data/$f tidak ada. Buat di Windows (.\\windows.ps1 -Data), lalu salin folder installer/data ke sini." >&2; exit 1; }
done
mkdir -p "$hasil/javafx" "$hasil/rust" "$kerja"

javafx() {
  local jdk="${JAVA_HOME:-$(/usr/libexec/java_home -v 21)}"
  [ -x "$jdk/bin/jpackage" ] || { echo "JDK 21 lengkap tidak ditemukan; isi JAVA_HOME" >&2; exit 1; }
  local v=21.0.8 jenis sha lib="$kerja/lib-mac"
  if [ "$arsitektur" = arm64 ]; then
    jenis=mac-aarch64
    sha="base:dd76c9028469d84f4475634b428da56fac99cad7 graphics:055ae5d08c5cf0a71da00f80d31a4bdfb3068aeb controls:8a2622c5e6df1334cb3a62d6829c60326261e47d"
  else
    jenis=mac
    sha="base:ce5cc0a19e2351281e1bf8d1cf798a9743739cfe graphics:dd15793df474565ec39def7c645ea88a06073848 controls:8dd8254e99be91c75c36756bba5c157275e44fa8"
  fi
  mkdir -p "$lib"
  for p in $sha; do
    local m="${p%%:*}" f="$lib/javafx-${p%%:*}-$v-$jenis.jar"
    [ -f "$f" ] || curl -sSfL -o "$f" "https://repo1.maven.org/maven2/org/openjfx/javafx-$m/$v/javafx-$m-$v-$jenis.jar"
    echo "${p#*:}  $f" | shasum -a 1 -c - >/dev/null || { rm -f "$f"; echo "JavaFX $m rusak atau berubah; jalankan lagi" >&2; exit 1; }
  done
  local masuk="$kerja/javafx"
  rm -rf "$masuk"
  mkdir -p "$masuk/kelas" "$masuk/isi"
  find "$r/ui-javafx/src" -name '*.java' -print0 | xargs -0 "$jdk/bin/javac" -encoding UTF-8 --release 21 \
    -p "$lib" --add-modules javafx.controls,java.smartcardio -d "$masuk/kelas"
  cp -R "$r/ui-javafx/sumber/." "$masuk/kelas/"
  "$jdk/bin/jar" --create --file "$masuk/isi/kartu.jar" -C "$masuk/kelas" .
  cp -R "$i/data" "$masuk/isi/data"
  "$jdk/bin/jpackage" --type dmg --name "Kartu Applet JavaFX" --app-version "$versi" --vendor "Latihan Java Card" \
    --input "$masuk/isi" --main-jar kartu.jar --main-class id.training.kartu.aplikasi.Utama \
    --module-path "$lib" --add-modules javafx.controls,java.smartcardio,jdk.crypto.ec \
    --java-options '-Demrtd.data=$APPDIR/data' --java-options '-Demrtd.cap=$APPDIR/data/emrtd.cap' \
    --mac-package-identifier id.training.kartu.javafx --dest "$hasil/javafx"
}

rust() {
  command -v cargo >/dev/null || { echo "Rust belum terpasang: https://rustup.rs" >&2; exit 1; }
  KARTU_VERSI="$versi" cargo build --release --manifest-path "$r/ui-rust/Cargo.toml"
  local isi="$kerja/rust" app="$kerja/rust/Kartu Applet Rust.app"
  rm -rf "$isi"
  mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources"
  cp "$r/ui-rust/target/release/kartu" "$app/Contents/MacOS/kartu"
  cp -R "$i/data" "$app/Contents/Resources/data"
  cat > "$app/Contents/Info.plist" <<PLIST
<?xml version="1.0" encoding="UTF-8"?>
<!DOCTYPE plist PUBLIC "-//Apple//DTD PLIST 1.0//EN" "http://www.apple.com/DTDs/PropertyList-1.0.dtd">
<plist version="1.0"><dict>
  <key>CFBundleName</key><string>Kartu Applet Rust</string>
  <key>CFBundleIdentifier</key><string>id.training.kartu.rust</string>
  <key>CFBundleExecutable</key><string>kartu</string>
  <key>CFBundlePackageType</key><string>APPL</string>
  <key>CFBundleShortVersionString</key><string>$versi</string>
  <key>CFBundleVersion</key><string>$versi</string>
  <key>LSMinimumSystemVersion</key><string>11.0</string>
  <key>NSHighResolutionCapable</key><true/>
</dict></plist>
PLIST
  # Tanda tangan ad hoc: wajib supaya bisa jalan di Apple silicon, tetapi bukan pengganti Developer ID.
  codesign --force --sign - "$app"
  ln -s /Applications "$isi/Applications"
  hdiutil create -volname "Kartu Applet Rust" -srcfolder "$isi" -ov -format UDZO "$hasil/rust/Kartu Applet Rust-$versi-$arsitektur.dmg"
}

if [ "$apa" != rust ]; then javafx; fi
if [ "$apa" != javafx ]; then rust; fi
ls -lhR "$hasil"
