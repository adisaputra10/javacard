# Applet e-paspor (eMRTD) dengan PACE, untuk latihan

Untuk memakai aplikasinya tanpa baris perintah, baca [panduan untuk pemula](../ui-javafx/PANDUAN.md).

Alur: **ambil alih kunci kartu**, **perso** (pasang applet, isi data, kunci), lalu **tap**.

| Perintah | Fungsi |
|---|---|
| `.\jalankan.ps1 -Buka` | Perso, tap (MRZ), tap (CAN), dan uji di simulator Oracle, lalu buka laporan |
| `.\uji-infineon.ps1` | Sama, di simulator Infineon. Jalan setelah RDP terputus |
| `.\cek.ps1` | Status simulator dan pembaca kartu (hanya membaca) |
| `.\cadangan-kunci.ps1 -Buat` | Cadangan kunci induk berkata sandi (`-Pulihkan` untuk mengembalikan) |
| `.\pasang-simulator-oracle.ps1` | Menyiapkan simulator Oracle dari kit yang diunduh |
| `.\build.ps1` | Bangun ulang setelah kode diubah |

Arsitektur lengkap (high level, low level, flow, sequence diagram, test case): [ARSITEKTUR.md](ARSITEKTUR.md).

## Memasang simulator
Simulator dipakai kalau tidak ada card reader fisik. Pilih salah satu; tidak perlu keduanya. Keduanya berlisensi, jadi tidak ikut di repo ini dan harus diunduh sendiri.

| | Oracle | Infineon |
|---|---|---|
| Sumber | [Unduhan Java Card di oracle.com](https://www.oracle.com/java/technologies/javacard-downloads.html) | Infineon Java Card IDE 6.0, dari Infineon |
| Hak Administrator | Tidak perlu | Sekali, untuk driver |
| Letak | `cli-test\simulator` | `C:\Program Files\Infineon Technologies` |

### Simulator Oracle
1. Unduh dua kit versi 26: **Java Card Development Kit Simulator** (Windows) dan **Java Card Development Kit Tools**. Ekstrak keduanya.
2. Dari folder `emrtd`, jalankan skrip ini dengan letak hasil ekstraknya:

   ```powershell
   .\pasang-simulator-oracle.ps1 -Simulator 'C:\Unduhan\java_card_devkit_simulator-win-bin-...' -Tools 'C:\Unduhan\java_card_devkit_tools-bin-...'
   ```

   Skrip menyalin kit ke `jcdk-simulator-26.0` dan `jcdk-tools-26.0`, menyiapkan `cli-test\simulator`, lalu memasukkan kunci kartu acak ke `jcsw.exe` dan mencatatnya di `cli-test\client.config.properties`. Perlu Java 21, dari `JAVA_HOME` atau Java Card IDE.
3. Coba: menu **Simulator > Nyalakan simulator Oracle** di [aplikasi](../ui-javafx/README.md), atau `.\jalankan.ps1`.

### Simulator Infineon
1. Pasang **Infineon Java Card IDE 6.0** di lokasi bawaannya.
2. Pasang driver reader virtualnya: di folder pemasangan, buka `eclipse\plugins\com.infineon.jcide.target.secora...\JC_Platform\Drivers\InfineonVirtualJCCAD`, klik kanan `install.bat`, lalu **Run as administrator**. Jalankan sekali saja: setiap pengulangan menambah satu reader lagi.
3. Periksa bahwa **Device Manager > Smart card readers** menampilkan "Infineon Virtual JC CAD Reader". Kalau belum, mulai ulang Windows.
4. Simpan kunci kartu simulator dari dokumentasi Infineon di `cli-test\infineon.properties` (tidak ikut Git):

   ```properties
   A000000151000000_scp03enc_01=KUNCI_ENC
   A000000151000000_scp03mac_01=KUNCI_MAC
   A000000151000000_scp03dek_01=KUNCI_DEK
   ```
5. Coba: menu **Simulator > Nyalakan simulator Infineon**. Java Card IDE tidak perlu dibuka.

### Kalau tidak berhasil
| Gejala | Sebab dan cara mengatasi |
|---|---|
| "Menunggu kartu" | Reader ada, tetapi simulatornya belum menyala. Nyalakan lewat menu **Simulator** |
| Reader Infineon tidak ada di daftar | Driver belum terpasang (langkah 2) |
| "Kriptogram kartu salah" | Kunci di `cli-test` tidak cocok dengan simulatornya |
| Simulator dari Java Card IDE berhenti menjawab | Jendela hitamnya terklik. Tekan Esc di jendela itu |

Kartu simulator selalu kosong setiap kali dinyalakan, jadi lakukan perso dulu sebelum membaca. Panduan ini juga ada di aplikasi, di menu **Simulator > Cara memasang simulator**.

## Keamanan akses
- PACE ECDH Generic Mapping, kurva P-256, AES-128 (OID 0.4.0.127.0.7.2.2.4.2.2). BAC dan 3DES tidak ada.
- Password PACE: MRZ, atau CAN 6 angka. Setelah 10 kali CAN salah berturut-turut, CAN ditangguhkan sampai PACE dengan MRZ berhasil.
- Active Authentication ECDSA P-256; kunci privatnya dibuat di chip dan tidak pernah keluar.

## EAC untuk sidik jari (BSI TR-03110 versi 1)
- Chip Authentication: ECDH P-256, AES-128. Kunci privatnya dibuat di chip; kunci publiknya di DG14.
- Terminal Authentication: rantai sertifikat CVCA > DV > alat pembaca (IS), ECDSA P-256 SHA-256. Kuncinya di `data\pki-eac`, terenkripsi.
- DG3 hanya terbuka untuk alat pembaca bersertifikat yang punya hak DG3. Isinya pola buatan, bukan sidik jari orang.
- Pergantian CVCA lewat sertifikat link: hanya CVCA yang sedang berlaku yang boleh menunjuk penggantinya. CVCA sebelumnya masih bisa mengesahkan DV sampai kedaluwarsa. EF.CVCA memuat nama yang baru lalu yang lama.
- Tanggal kartu maju mengikuti sertifikat CVCA, DV, dan alat pembaca dari DV domestik. Hak akses hilang kalau aplikasi dipilih ulang.
- Belum ada: sertifikat link yang memuat parameter kurva (terlalu panjang untuk APDU pendek) atau mengganti algoritma, DG4 (iris), dan pencabutan alat pembaca (sesuai standar, dibatasi lewat masa berlaku singkat).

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
| `80 DA 00 03` + nama, kunci, tanggal, tanggal akhir (opsional) | Titik kepercayaan CVCA |
| `80 DA 00 FF` | Kunci permanen ke tahap operasi |

## Batasan
Belum diuji dengan alat uji kesesuaian ICAO/BSI resmi atau alat pembaca pihak lain, dan belum bersertifikat Common Criteria.
Di simulator Infineon, balasan galat (misalnya 6A82) tiba tanpa MAC karena platform membuang data pada SW galat.
Versi lama yang memakai BAC ada di `arsip-bac`.
