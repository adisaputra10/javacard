# Installer

Pembuat berkas pemasang untuk [aplikasi JavaFX](../ui-javafx/README.md).

## Windows

```powershell
.\windows.ps1
```

| Perintah | Hasil |
|---|---|
| `.\windows.ps1` | `hasil\javafx`: installer `.msi` dan folder portabel berisi `.exe` |
| `.\windows.ps1 -Data` | Hanya `data`, untuk disalin ke Mac |

- `.msi` dipasang per pengguna, tanpa hak Administrator. Untuk versi baru, naikkan nomornya: `-Versi 1.0.1`.
- Portabel: klik `.exe` langsung. Kalau dipindah, pindahkan seluruh foldernya.
- Alat yang diperlukan diunduh sekali ke `alat` dan diperiksa checksum-nya: WiX 3.14 dan JDK Temurin 21 (sekitar 250 MB).
- Installer belum ditandatangani secara digital, jadi Windows SmartScreen bisa menampilkan peringatan di PC lain.

## Mac
Harus dibuat di Mac. **Skrip ini belum pernah dijalankan di Mac.**

1. Di Windows: `.\windows.ps1 -Data`, lalu salin repo beserta folder `installer/data` (tidak ikut Git) ke Mac.
2. Di Mac, pasang Xcode Command Line Tools (`xcode-select --install`) dan JDK 21.
3. Jalankan `./mac.sh javafx`. Hasilnya `.dmg` di `hasil/javafx`.

Hasilnya hanya untuk jenis prosesor Mac yang membuatnya (Apple silicon atau Intel). Tanpa Apple Developer ID, Mac lain menolak membukanya pada percobaan pertama; izinkan lewat System Settings > Privacy & Security.

## Isi installer
Hanya yang boleh diketahui umum: aplikasi, `emrtd.cap` tanpa berkas `.class`, sertifikat `csca.cer`, dan data paspor spesimen. Kunci induk, kunci PKI, dan kunci kartu tidak pernah ikut, jadi laptop lain memakai kunci latihannya sendiri (JavaFX: tab Perso > **Buat kunci latihan**).

Di PC yang punya folder `emrtd`:

Buka tab Perso, tekan **Pilih folder emrtd...**, dan pilih folder `emrtd` (misalnya `C:\repo\applet\emrtd`). Kunci penerbit langsung ditemukan, begitu juga simulator Oracle dan kunci simulator di sebelah folder itu. Cukup sekali.

Yang disimpan hanya letak foldernya. Simulator tidak ikut di dalam installer karena berlisensi.
