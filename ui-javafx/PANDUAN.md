# Panduan pemakaian untuk pemula

Aplikasi ini mengisi dan membaca paspor elektronik contoh di sebuah kartu. Kartunya bisa **kartu fisik** di card reader, atau **simulator**, yaitu kartu tiruan di dalam komputer. Di aplikasi, ringkasannya ada di tombol **Cara pakai**.

## Memasang dan membuka aplikasi
Unduh berkas `.msi` dari [halaman aplikasi](https://adisaputra10.github.io/javacard/), klik dua kali, dan ikuti langkahnya. Setelah itu buka **Kartu Applet JavaFX** dari Start Menu atau desktop.

## Mencoba pertama kali, dengan simulator
Simulatornya harus sudah ada di komputer. Kalau belum, lihat [cara memasang simulator](../emrtd/README.md#memasang-simulator).

1. Buka tab **Perso**. Kalau ada tombol **Buat kunci latihan**, tekan tombol itu. Cukup sekali. Kalau sudah punya folder `emrtd` beserta kuncinya, tekan **Pilih folder emrtd...** saja.
2. Tekan menu **Simulator** di atas, lalu pilih **Nyalakan simulator Infineon** atau **Oracle**. Kalau diminta memilih folder, pilih folder `emrtd`. Tunggu sampai tulisannya menjadi **Siap**.
3. Di tab **Perso**, tekan **Tulis ke kartu**. Tunggu sampai muncul "Perso selesai".

   ![Tab Perso berisi data paspor dan tombol Tulis ke kartu](gambar/ui-perso.png)
4. Buka tab **Baca paspor**, lalu tekan **Baca paspor**. Hasilnya **Paspor diterima**.

   ![Hasil baca: Paspor diterima, dengan foto, data diri, dan daftar pemeriksaan](gambar/ui-tap.png)

Kartu simulator kosong lagi setiap kali dinyalakan, jadi ulangi langkah 3.

## Memakai kartu fisik
1. Pasang card reader, lalu tempelkan atau masukkan kartu. Tunggu sampai **Siap**.
2. **Membaca saja:** isi nomor paspor, tanggal lahir, dan tanggal berlaku, lalu tekan **Baca paspor**. Kunci kartu tidak diperlukan.
3. **Menulis:** tekan **Pilih kunci kartu...**, pilih berkas kuncinya, lalu lanjutkan dengan **Tulis ke kartu**.

Yang bisa ditulisi hanya kartu Java Card kosong milik sendiri. Kartu bank, kartu SIM, dan paspor asli tidak bisa. Aplikasi ini belum pernah diuji dengan kartu fisik.

## Pilih kunci kartu: apa itu?
Kunci kartu seperti kata sandi untuk mengubah isi kartu.

| Yang dipakai | Yang dilakukan |
|---|---|
| Simulator | Tidak perlu memilih apa pun |
| Kartu fisik | Pilih berkas kunci. Kuncinya didapat dari penjual kartu |

Cara membuat berkasnya:
1. Buka Notepad, lalu tulis tiga baris ini dengan kunci dari penjual. Kalau hanya diberi satu kunci, isikan kunci yang sama di ketiganya.

   ```properties
   A000000151000000_scp03enc_01=KUNCI_ENC
   A000000151000000_scp03mac_01=KUNCI_MAC
   A000000151000000_scp03dek_01=KUNCI_DEK
   ```
2. **File > Save As**, pilih **All files**, dan beri nama `kartu-saya.properties`.
3. Di aplikasi, tekan **Pilih kunci kartu...** dan pilih berkas itu.

> **Jangan mencoba-coba kunci pada kartu fisik.** Salah berulang kali bisa membuat kartu terkunci selamanya. Simpan berkasnya di tempat aman dan jangan dibagikan.

## Mengisi applet e-paspor THD89
Bagian ini hanya untuk yang sudah punya folder `emrtd_applet`. Applet itu tidak ikut di aplikasi ini.

1. Nyalakan simulator atau pasang kartu, lalu tunggu **Siap**.
2. Di tab **Perso**, pada **Applet yang ditulis**, pilih **E-paspor THD89**.
3. Kalau diminta, tekan **Pilih folder emrtd_applet...** dan pilih foldernya. Cukup sekali.
4. Isi datanya, lalu tekan **Tulis ke kartu**. Tunggu sampai muncul "Perso selesai".
5. Buka tab **Baca paspor**, lalu tekan **Baca paspor**. Sertifikat penerbitnya sudah dipercaya otomatis.

Applet ini dan e-paspor latihan memakai AID yang sama, jadi yang satu menggantikan yang lain di kartu. Paspor THD89 tidak bisa diubah setelah ditulis; tulis ulang untuk menggantinya. Pilih hanya folder yang asalnya Anda percaya, karena aplikasi menjalankan program di dalamnya.

## Membaca paspor dari penerbit lain
Paspor contoh yang diisi oleh program lain juga bisa dibaca, asalkan memakai PACE dengan kurva P-256 atau brainpoolP256r1. Isi nomor paspor, tanggal lahir, dan tanggal berlakunya, lalu tekan **Baca paspor**.

Kalau hasilnya **Paspor ditolak** dengan keterangan "penerbitnya belum dipercaya":
1. Minta berkas sertifikat CSCA ke penerbitnya (`.cer` atau `.crt`). Ini sertifikat publik, bukan kunci.
2. Di tab **Baca paspor**, tekan **Tambah sertifikat CSCA...** dan pilih berkas itu.
3. Baca lagi paspornya.

Tambahkan hanya sertifikat yang asalnya Anda yakini, karena semua paspor dari penerbit itu akan dianggap asli. **Hapus tambahan** membatalkannya.

## Menambah applet lain
Applet adalah program kecil di dalam kartu. Berkasnya berakhiran `.cap`.

1. Tekan **Tambah applet...** dan pilih berkas `.cap`.
2. Tekan **Pasang ke kartu**.
3. Pakai tombol-tombolnya. Contoh di bawah adalah applet kalkulator.

![Applet kalkulator dengan tombol Tambah dan Kurang](gambar/ui-dinamis.png)

**Atur nama dan tombol** adalah untuk yang paham perintah kartu, dan boleh diabaikan. Penjelasannya ada di [README](README.md#menambah-applet).

`emrtd.cap` tidak perlu ditambahkan, karena sudah ada di menu **E-paspor**. Kalau ditambahkan juga, yang terpasang hanya applet kosong; isilah lewat **E-paspor > Perso**.

## Arti tulisan di layar

| Tulisan | Artinya |
|---|---|
| Siap | Kartu terbaca, silakan bekerja |
| Menunggu kartu | Simulator belum dinyalakan, atau kartu belum ditempelkan |
| Belum terpasang | Applet itu belum ada di kartu. Untuk E-paspor: **Perso > Tulis ke kartu** |
| Paspor diterima | Semua pemeriksaan keaslian lulus |
| Penerbitnya belum dipercaya | Paspornya dari penerbit lain. Tambahkan sertifikat CSCA-nya |
| Kartu memutus sambungan | Lepas lalu pasang lagi kartunya, kemudian ulangi |
| Dilewati | Sidik jari tidak diperiksa karena komputer ini tidak punya kuncinya. Wajar di komputer lain |
| Pilih berkas kunci kartu dulu | Simulator: pilih folder `emrtd` di tab Perso. Kartu fisik: pilih berkas kunci dari penjual |
