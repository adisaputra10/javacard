# Latihan Java Card

- [emrtd](emrtd/README.md): applet e-paspor (eMRTD) dengan PACE, EAC, dan Active Authentication, lengkap dengan program perso dan tap.
- [ui-javafx](ui-javafx/README.md): aplikasi jendela untuk membaca, perso, dan menambahkan applet lain dari berkas CAP.
- [installer](installer/README.md): pembuat `.msi` (Windows) dan `.dmg` (Mac) untuk aplikasi itu.
- [workspace/JCProject](workspace/JCProject/src/com/infineon/jcpackage/MyApplet.java): applet contoh tambah dan kurang.

**Ingin langsung mencoba aplikasinya? Unduh dan ikuti petunjuknya di [halaman aplikasi](https://adisaputra10.github.io/javacard/), atau baca [panduan untuk pemula](ui-javafx/PANDUAN.md).**

Hanya untuk latihan, memakai data spesimen. Bukan produk bersertifikat.

## Yang harus disiapkan sendiri
Berkas ini tidak disertakan karena berlisensi atau rahasia. Cara memasang kedua simulator: [emrtd/README.md](emrtd/README.md#memasang-simulator).

| Letak | Isi |
|---|---|
| `jcdk-tools-26.0` | Oracle Java Card Development Kit Tools |
| `jcdk-simulator-26.0` | Oracle Java Card Development Kit Simulator |
| `cli-test\simulator` | `jcsw.exe` beserta DLL-nya, dari simulator Oracle |
| `cli-test\helper\smartcardio` | Kelas `javax.smartcardio` untuk kompilasi |
| `cli-test\client.config.properties` | Kunci simulator, lihat berkas `.contoh` |
| Infineon Java Card IDE 6.0 | Java, kompiler, dan API GlobalPlatform yang dipakai `emrtd\build.ps1` |

Skrip uji simulator Infineon (`emrtd\uji-infineon.ps1`) juga tidak disertakan. Kunci induk dan sertifikat latihan dibuat otomatis saat `emrtd\jalankan.ps1` pertama kali dijalankan.
