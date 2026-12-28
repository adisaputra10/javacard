#!/bin/bash
# Merakit situs ke folder tujuan: ./rakit.sh <berkas.msi> <versi> <tujuan>
set -euo pipefail
sini="$(cd "$(dirname "$0")" && pwd)"
msi="$1"; versi="$2"; tujuan="$3"
berkas="Kartu-Applet-JavaFX-$versi.msi"
mkdir -p "$tujuan/unduh"
rm -f "$tujuan/unduh/"*.msi
cp "$msi" "$tujuan/unduh/$berkas"
cp -R "$sini/gambar" "$tujuan/"
touch "$tujuan/.nojekyll"
sha="$(sha256sum "$msi" | cut -c1-64 | tr a-f A-F)"
ukuran="$(( ($(wc -c < "$msi") + 524288) / 1048576 ))"
sed -e "s/@@BERKAS@@/$berkas/g" -e "s/@@VERSI@@/$versi/g" -e "s/@@UKURAN@@/$ukuran/g" -e "s/@@SHA@@/$sha/g" "$sini/index.html" > "$tujuan/index.html"
