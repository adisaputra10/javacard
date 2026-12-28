# Applet e-paspor (eMRTD) dengan PACE, untuk latihan

Alur: **ambil alih kunci kartu**, **perso** (pasang applet, isi data, kunci), lalu **tap**.

| Perintah | Fungsi |
|---|---|
| `.\jalankan.ps1 -Buka` | Perso, tap (MRZ), tap (CAN), dan uji di simulator Oracle, lalu buka laporan |
| `.\uji-infineon.ps1` | Sama, di simulator Infineon. Jalan setelah RDP terputus |
| `.\cek.ps1` | Status simulator dan pembaca kartu (hanya membaca) |
| `.\cadangan-kunci.ps1 -Buat` | Cadangan kunci induk berkata sandi (`-Pulihkan` untuk mengembalikan) |
| `.\build.ps1` | Bangun ulang setelah kode diubah |

Arsitektur lengkap (high level, low level, flow, sequence diagram, test case): [ARSITEKTUR.md](ARSITEKTUR.md).

## Keamanan akses
- PACE ECDH Generic Mapping, kurva P-256, AES-128 (OID 0.4.0.127.0.7.2.2.4.2.2). BAC dan 3DES tidak ada.
- Password PACE: MRZ, atau CAN 6 angka. Setelah 10 kali CAN salah berturut-turut, CAN ditangguhkan sampai PACE dengan MRZ berhasil.
- Active Authentication ECDSA P-256; kunci privatnya dibuat di chip dan tidak pernah keluar.

## EAC untuk sidik jari (BSI TR-03110 versi 1)
- Chip Authentication: ECDH P-256, AES-128. Kunci privatnya dibuat di chip; kunci publiknya di DG14.
- Terminal Authentication: rantai sertifikat CVCA > DV > alat pembaca (IS), ECDSA P-256 SHA-256. Kuncinya di `data\pki-eac`, terenkripsi.
- DG3 hanya terbuka untuk alat pembaca bersertifikat yang punya hak DG3. Isinya pola buatan, bukan sidik jari orang.
- Belum ada: pergantian CVCA (link certificate), DG4 (iris), dan pencabutan alat pembaca (sesuai standar, dibatasi lewat masa berlaku singkat).

## Kunci dipegang sendiri
- Kunci induk 32 byte dibuat acak di PC ini: `data\kunci\induk.dpapi`, dibungkus DPAPI Windows (hanya akun Windows ini di PC ini).
- Kunci pabrik kartu diganti (PUT KEY) sebelum perso. Setiap kartu mendapat kunci berbeda, diturunkan dari kunci induk dan identitas kartu.
- Kunci CSCA dan Document Signer dibuat sendiri dan disimpan terenkripsi di `data\pki`.
- Buat cadangan dengan `cadangan-kunci.ps1 -Buat` sebelum memakai kartu fisik. Simpan juga folder `data\pki` dan `data\pki-eac`. Tanpa cadangan, hilangnya berkas induk atau akun Windows berarti kartu tidak bisa dikelola lagi.
- Untuk produksi, kunci induk dan CSCA harus berada di HSM, bukan di berkas.

## Mengubah data
- Data diri dan CAN: `data\paspor.properties`. Foto: `data\foto.jpg` (JPEG, sebaiknya di bawah 20 KB).

## Isi chip (AID A0000002471001)
EF.CardAccess (011C, dibaca sebelum PACE), EF.COM (011E), DG1 (0101), DG2 (0102), DG3 (0103, perlu EAC), DG14 (010E), DG15 (010F), EF.SOD (011D), EF.CVCA (011C di dalam aplikasi).

## Perintah perso (kanal aman SCP03, C-MAC + enkripsi)
| APDU | Fungsi |
|---|---|
| `80 46 00 00` / `80 46 01 00` | Buat kunci Active / Chip Authentication di chip, balasan kunci publik |
| `80 E0 00 00` + FID, ukuran | Buat file |
| `80 D6 offset` + data | Tulis file yang baru dibuat |
| `80 DA 00 01` + 24 byte | Password PACE dari MRZ |
| `80 DA 00 02` + 6 angka | Password PACE dari CAN |
| `80 DA 00 03` + nama, kunci, tanggal | Titik kepercayaan CVCA |
| `80 DA 00 FF` | Kunci permanen ke tahap operasi |

## Batasan
Belum diuji dengan alat uji kesesuaian ICAO/BSI resmi atau alat pembaca pihak lain, dan belum bersertifikat Common Criteria.
Di simulator Infineon, balasan galat (misalnya 6A82) tiba tanpa MAC karena platform membuang data pada SW galat.
Versi lama yang memakai BAC ada di `arsip-bac`.
