# Aplikasi kartu, versi JavaFX

Jendela untuk membaca dan mengisi applet Java Card. Bisa memuat lebih dari satu applet; yang pertama e-paspor.

```
Aplikasi -> reader PC/SC -> kartu fisik atau simulator Infineon -> applet
         -> soket        -> simulator Oracle                    -> applet
```

**Baru pertama kali memakai? Mulai dari [panduan untuk pemula](PANDUAN.md).** Halaman ini untuk yang mengubah atau membangun kodenya.

## Menjalankan
Perlu Java 21 (dicari di `JAVA_HOME`, lalu Java bawaan Java Card IDE). JavaFX 21 diunduh sekali oleh `build.ps1`.

```powershell
.\jalankan.ps1 -Oracle
```

| Perintah | Isi |
|---|---|
| `.\jalankan.ps1 -Oracle` | Menyalakan simulator Oracle (kartu kosong), membuka aplikasi, mematikan simulator saat ditutup |
| `.\jalankan.ps1` | Reader PC/SC: kartu fisik, atau simulator Infineon yang sudah dijalankan dari Java Card IDE |
| `.\jalankan.ps1 -Uji` | Uji otomatis lewat jendela asli di simulator Oracle; tangkapan layar di `hasil` |
| `.\jalankan.ps1 -UjiInfineon` | Uji sambung otomatis, perso, dan baca di simulator Infineon; simulatornya dinyalakan dan dimatikan sendiri |
| `.\jalankan.ps1 -UjiSimulator` | Uji menu Simulator dalam keadaan seperti aplikasi yang baru dipasang |
| `.\build.ps1` | Kompilasi ulang setelah kode diubah |

Reader dan simulator PC/SC dideteksi otomatis setiap 1,5 detik: aplikasi menyambung sendiri saat kartu muncul dan memberi tahu saat hilang.

Menu **Simulator** menyalakan dan mematikan simulator Infineon (dari Java Card IDE) dan Oracle (dari folder repo) tanpa membuka IDE. Simulator yang dinyalakan dari menu ikut mati saat aplikasi ditutup.

Kartu simulator selalu mulai kosong: buka tab **Perso** dan tekan **Tulis ke kartu** sebelum membaca.

Untuk `.exe` dan installer, lihat [installer](../installer/README.md).

## Struktur

| Folder | Isi |
|---|---|
| `src/.../inti` | Reader, SCP03, GlobalPlatform (muat dan hapus applet), kunci kartu, TLV |
| `src/.../aplikasi` | Jendela utama |
| `src/.../modul/emrtd` | E-paspor: PACE, EAC, dokumen, layar baca dan perso |
| `src/.../modul/dinamis` | Applet yang ditambahkan pengguna dari berkas CAP |
| `src/.../modul/konsol` | Kirim APDU mentah |
| `uji` | Uji lewat jendela |

Kelas protokol disalin dari `emrtd/alat/src` supaya folder ini berdiri sendiri. Perbaikan di satu tempat perlu disalin ke tempat lain.

## Menambah applet
Tanpa menulis kode dan tanpa menjalankan ulang aplikasi:

1. Tekan **Tambah applet...** dan pilih berkas `.cap`. AID dibaca dari CAP. Kalau di sebelahnya ada `.txt` bernama sama, itu dipakai sebagai layarnya.
2. Tekan **Pasang ke kartu**. Applet lain di kartu, termasuk e-paspor, tidak terganggu.
3. Buka **Atur nama dan tombol** untuk membuat tombol perintahnya.

```ini
nama=Kalkulator

[Tambah]
kepala=80100000
data={Bilangan 1:angka2}{Bilangan 2:angka2}
le=2
balasan=angka-bertanda
```

| Kunci | Isi |
|---|---|
| `kepala` | CLA INS P1 P2 |
| `data` | Byte tetap dalam hex, atau isian `{Nama:jenis}` dengan jenis `angka1` sampai `angka8`, `hex`, `teks` |
| `le` | Jumlah byte balasan, 1 sampai 256 |
| `balasan` | `hex`, `angka`, `angka-bertanda`, `teks` |
| `dahului` | Tombol lain yang dijalankan dulu di sambungan yang sama, misalnya verifikasi PIN |
| `instance` | (di atas, sebelum tombol pertama) AID instance kalau berbeda dari AID kelas applet |

Contoh siap pakai: jalankan `contoh\build.ps1`, lalu tambahkan `contoh\kalkulator.cap`. Applet disimpan di `%APPDATA%\KartuApplet` (Mac: `~/Library/Application Support/KartuApplet`).

Applet dengan protokol khusus (kanal aman, sertifikat) seperti e-paspor tetap memerlukan modul Java: implementasikan `inti.ModulApplet` di `modul/<nama>` dan daftarkan di `sumber/META-INF/services`. CAP format extended belum didukung.

## Yang perlu diketahui
- Perso THD89 (`modul/emrtd/PersoThd89.java`) memanggil `emrtd-perso.jar` dan CAP dari folder `emrtd_applet` di PC ini. Isi folder itu tidak boleh masuk ke repo. Kunci penerbit latihannya disimpan **tanpa enkripsi** di `%APPDATA%\KartuApplet\penerbit-thd89`, karena begitulah cara kerja pustakanya.
- Yang bisa dibaca: PACE ECDH-GM AES-128 dan Chip Authentication ECDH AES-128 atau AES-256, dengan kurva P-256 atau brainpoolP256r1; SOD bertanda tangan ECDSA atau RSA dengan SHA-256. DG3 dan DG4 dari penerbit lain dilewati. BAC tidak didukung.
- Perso butuh kunci induk (`emrtd/data/kunci`). Tanpa itu aplikasi hanya membaca, dan DG3 dilewati.
- Passive Authentication butuh `data/pki/csca.cer`; tanpa berkas itu paspor ditolak.
- Kartu fisik: pilih berkas kunci pabriknya sendiri. Perso menghapus paspor lama dan mengganti kunci kartu secara permanen. Belum pernah diuji dengan kartu fisik.
