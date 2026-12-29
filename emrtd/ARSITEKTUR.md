# Arsitektur e-paspor (eMRTD): dari applet sampai test case

Dokumen ini melengkapi [README.md](README.md). Isinya: gambaran tingkat tinggi (high level), rincian
tingkat rendah (low level), alur (flow), diagram urutan (sequence), dan peta test case.
Diagram memakai Mermaid (tampil di GitHub, VS Code, dan IDE yang mendukung Mermaid).

Hanya untuk latihan, memakai data spesimen. Belum diuji dengan alat uji kesesuaian ICAO/BSI resmi
dan belum bersertifikat Common Criteria.

## Daftar isi
1. [High level](#1-high-level)
2. [Low level](#2-low-level)
3. [Flow](#3-flow)
4. [Sequence diagram](#4-sequence-diagram)
5. [Test case](#5-test-case)
6. [Cara menjalankan](#6-cara-menjalankan)
7. [Gambar PNG](#7-gambar-png)

---

## 1. High level

### 1.1 Konteks sistem

Tiga pihak: **penerbit** (perso), **kartu** (applet), dan **alat pembaca** (tap).
Di repo ini penerbit dan alat pembaca sama-sama program `Emrtd` di PC; kartunya simulator.

```mermaid
flowchart LR
    subgraph PC["PC (Windows)"]
        direction TB
        EMRTD["Program Emrtd<br/>perso | tap | tap-can | uji"]
        KUNCI["Kunci induk (DPAPI)<br/>PKI CSCA, DS, CVCA, DV, IS"]
        EMRTD --- KUNCI
    end
    subgraph SIM["Simulator kartu"]
        direction TB
        ISD["ISD GlobalPlatform<br/>A000000151000000"]
        APP["Applet eMRTD<br/>A0000002471001"]
        ISD --> APP
    end
    EMRTD -- "socket :9125 (Oracle jcsw)" --> SIM
    EMRTD -- "PC/SC (Infineon Virtual JC CAD Reader 0)" --> SIM
```

### 1.2 Lapisan

```mermaid
flowchart TB
    A["1. Kode sumber<br/>EmrtdApplet.java | alat/src/*.java"]
    B["2. Build (build.ps1)<br/>ecj + converter Java Card 3.1 + ecj Java 17"]
    C["3. Artefak<br/>emrtd.cap (36,5 KB) | build/alat"]
    D["4. Program PC (Emrtd)<br/>SCP03, PACE, EAC, dokumen, kunci"]
    E["5. Kartu simulator<br/>ISD + applet eMRTD"]
    F["6. Test case<br/>perso, tap MRZ, tap CAN, uji (82 baris LULUS)"]
    A --> B --> C
    C --> D
    D <--> E
    D --> F
```

### 1.3 Peran dan tahap hidup kartu

| Tahap | Pelaku | Kanal | Yang boleh |
|---|---|---|---|
| Pabrik | Pabrikan simulator | SCP03 dengan kunci pabrik | Ganti kunci (PUT KEY) |
| Perso | Penerbit | SCP03 (C-MAC + C-DECRYPTION), kunci milik sendiri | Load CAP, INSTALL, buat file, tulis data, buat kunci AA dan CA, pasang password dan CVCA |
| Operasi | Alat pembaca | PACE lalu secure messaging AES | Baca file, AA, EAC (membuka DG3) |

Pindah dari Perso ke Operasi hanya sekali lewat `PUT DATA P2=FF` (LOCK) dan tidak bisa dibatalkan.

### 1.4 Mekanisme keamanan

| Mekanisme | Fungsi | Parameter |
|---|---|---|
| SCP03 | Melindungi perso dan penggantian kunci | AES, C-MAC + C-DECRYPTION; kunci per kartu diturunkan dari kunci induk |
| PACE ECDH-GM | Akses ke chip dengan MRZ atau CAN | P-256, AES-128, OID `0.4.0.127.0.7.2.2.4.2.2` |
| Secure messaging | Melindungi semua perintah setelah PACE | AES-128, CMAC |
| Chip Authentication (CA) | Membuktikan chip asli, kunci sesi baru | ECDH P-256, AES-128, kunci publik di DG14 |
| Terminal Authentication (TA) | Membuktikan alat pembaca berizin | Rantai CVCA > DV > IS, ECDSA P-256 SHA-256; CVCA bisa diganti lewat sertifikat link |
| Active Authentication (AA) | Membuktikan chip bukan salinan | ECDSA P-256, kunci privat dibuat di chip |
| Passive Authentication (PA) | Membuktikan data tidak diubah | EF.SOD ditandatangani Document Signer, rantai ke CSCA |

BAC dan 3DES sengaja tidak ada. Versi lama ada di `arsip-bac`.

---

## 2. Low level

### 2.1 Struktur kode

```mermaid
flowchart LR
    subgraph Applet["applet/src/id/training/emrtd"]
        EA["EmrtdApplet<br/>(extends Applet)"]
    end
    subgraph Alat["alat/src (Java 17, PC)"]
        EM["Emrtd<br/>main, perso, tap, uji, cek"]
        SC["Scp03<br/>kanal aman GP, PUT KEY"]
        PA["Pace<br/>PACE sisi pembaca, SM AES"]
        EC["Eac<br/>sertifikat CV, CA, TA, DG3"]
        DK["Dokumen<br/>MRZ, DG1, DG2, DG14, DG15, SOD, PKI"]
        KU["Kunci<br/>turunan kunci dari kunci induk"]
        DE["Der<br/>TLV/DER"]
    end
    EM --> SC
    EM --> PA
    EM --> EC
    EM --> DK
    EM --> KU
    DK --> DE
    EC --> DE
    PA --> DE
    EM -. "APDU" .-> EA
```

| Berkas | Baris | Tugas |
|---|---|---|
| `applet/.../EmrtdApplet.java` | 1.174 | Mesin status kartu: perso, PACE, SM, EAC, AA, file |
| `alat/src/Emrtd.java` | 716 | Titik masuk dan skenario `perso`, `tap`, `tap-can`, `uji`, `cek` |
| `alat/src/Scp03.java` | 151 | SCP03 mode S8, KDF NIST SP 800-108 (AES-CMAC), PUT KEY |
| `alat/src/Pace.java` | 282 | Aritmetika kurva P-256, PACE, secure messaging AES |
| `alat/src/Eac.java` | 233 | Hierarki sertifikat CV, Chip Authentication, Terminal Authentication |
| `alat/src/Dokumen.java` | 376 | MRZ, DG1, DG2, DG14, DG15, EF.CardAccess, EF.COM, EF.SOD, PKI CSCA dan DS |
| `alat/src/Kunci.java` | 70 | Kunci induk, diversifikasi kunci kartu dengan identitas kartu |
| `alat/src/Der.java` | 130 | Penulis dan pembaca TLV/DER |

### 2.2 Build

```mermaid
flowchart LR
    S1["EmrtdApplet.java"] -->|"ecj -source 1.8<br/>cp api_classic-3.1.0 + gpapi"| C1["build/applet/*.class"]
    C1 -->|"converter -target 3.1.0<br/>-exportpath gp16"| CAP["build/cap/.../emrtd.cap"]
    S2["alat/src/*.java"] -->|"ecj -source 17<br/>cp amservice + smartcardio"| C2["build/alat/*.class"]
```

Paket `F0454D525444` (versi 1.0), applet `F0454D52544401`.
AID instance ICAO `A0000002471001` diberikan saat INSTALL.

### 2.3 Isi chip

| File | FID | Isi | Akses setelah operasi |
|---|---|---|---|
| EF.CardAccess | `011C` | PACEInfo, terbaca sebelum PACE | Bebas |
| EF.COM | `011E` | Daftar DG | Setelah PACE |
| DG1 | `0101` | MRZ | Setelah PACE |
| DG2 | `0102` | Foto wajah (CBEFF) | Setelah PACE |
| DG3 | `0103` | Sidik jari (pola buatan) | Perlu PACE, CA, dan TA dengan hak DG3 |
| DG14 | `010E` | Info keamanan, kunci publik CA | Setelah PACE |
| DG15 | `010F` | Kunci publik AA | Setelah PACE |
| EF.SOD | `011D` | Hash DG, tanda tangan DS | Setelah PACE |
| EF.CVCA | `1C01` (internal) | Nama CVCA yang dipercaya: yang berlaku, lalu yang sebelumnya | Setelah PACE |

Maksimum 10 file. Satu READ BINARY maksimum 223 byte supaya balasan SM muat dalam 256 byte.

### 2.4 Perintah APDU

**Tahap perso** (hanya lewat SCP03):

| INS | P1 P2 | Fungsi |
|---|---|---|
| `46` | `00 00` / `01 00` | Buat kunci Active Authentication / Chip Authentication, balas kunci publik |
| `E0` | | Buat file (FID, ukuran) |
| `D6` | offset | Tulis file yang baru dibuat |
| `DA` | `00 01` | Password PACE dari MRZ (24 byte) |
| `DA` | `00 02` | Password PACE dari CAN (6 angka) |
| `DA` | `00 03` | Titik kepercayaan CVCA (nama, kunci publik, tanggal, tanggal akhir opsional) |
| `DA` | `00 FF` | LOCK: pindah ke tahap operasi |

**Tahap operasi** (SELECT, MSE, dan GENERAL AUTHENTICATE sebelum SM; sisanya dalam SM):

| INS | Nama | Dipakai untuk |
|---|---|---|
| `A4` | SELECT | Pilih aplikasi (AID `A0000002471001`) atau file |
| `22` | MSE: SET AT | Pilih PACE, Chip Authentication, atau kunci TA |
| `86` | GENERAL AUTHENTICATE | Empat langkah PACE; Chip Authentication |
| `2A` | PSO: VERIFY CERTIFICATE | Verifikasi sertifikat DV lalu IS |
| `84` | GET CHALLENGE | Tantangan Terminal Authentication |
| `82` | EXTERNAL AUTHENTICATE | Bukti tanda tangan alat pembaca |
| `88` | INTERNAL AUTHENTICATE | Active Authentication |
| `B0` | READ BINARY | Baca file |

Kode galat yang dipakai: `6982` (keamanan belum terpenuhi), `6985` (kondisi tidak terpenuhi),
`6983` (CAN ditangguhkan), `6987`/`6988` (objek SM hilang atau salah), `6300` (autentikasi gagal),
`6A82` (file tidak ada), `6B00` (offset salah).

### 2.5 Mesin status applet

```mermaid
stateDiagram-v2
    [*] --> Perso: INSTALL
    Perso --> Perso: buat file, tulis, buat kunci, password, CVCA (SCP03)
    Perso --> Operasi: PUT DATA P2=FF (hanya jika data lengkap)
    Operasi --> Operasi: PACE, SM, READ BINARY, AA, EAC
    note right of Perso
        LOCK ditolak (6985) jika data belum lengkap
        atau ada sidik jari tanpa CVCA
    end note
    note right of Operasi
        Tidak bisa kembali ke Perso
    end note
```

Status per sesi disimpan di array transient `cursor` (12 sel, hilang saat reset atau deselect):

| Sel | Arti |
|---|---|
| `C_FILE` | File terpilih |
| `C_PACE` | Langkah PACE yang ditunggu (0 = belum mulai) |
| `C_PWD` | Password yang dipakai (1 = MRZ, 2 = CAN) |
| `C_APP` | 1 = aplikasi eMRTD terpilih di dalam kanal |
| `C_CA` | 1 = CA dipilih, 2 = CA selesai |
| `C_DST` | Pemverifikasi sertifikat: 1 dan 3 = CVCA slot 0 dan 1, 2 = sertifikat terakhir |
| `C_DOMESTIC` | 1 = DV terakhir domestik, jadi tanggal sertifikat IS-nya memajukan tanggal kartu |
| `C_CHAIN` | Sertifikat terakhir: 1 = DV, 2 = alat pembaca (IS) |
| `C_RIGHTS` | Hak hasil irisan rantai sertifikat |
| `C_TA` | 1 = kunci IS dipilih, 2 = tantangan terkirim |
| `C_GRANT` | Hak yang sudah dibuktikan (bit DG3) |
| `C_SWAP` | 1 = ganti kunci sesi setelah balasan ini |
| `C_NAME` | Panjang nama pemegang sertifikat terakhir |

### 2.6 Manajemen kunci

```mermaid
flowchart TB
    M["Kunci induk 32 byte<br/>data/kunci/induk.dpapi (DPAPI)"]
    M -->|"diversifikasi dengan identitas kartu"| K["Kunci kartu ENC, MAC, DEK<br/>berbeda per kartu, versi 30"]
    M -->|"membuka"| P1["data/pki: CSCA dan Document Signer"]
    M -->|"membuka"| P2["data/pki-eac: CVCA, DV, IS"]
    K --> SC["SCP03 ke ISD"]
    P1 --> SOD["Tanda tangan EF.SOD"]
    P2 --> TA["Sertifikat Terminal Authentication"]
```

Kunci pabrik diganti dulu (PUT KEY, versi FF menjadi 30). Setelah itu kunci pabrik tidak bisa membuka
kartu lagi. Kunci privat AA dan CA dibuat di chip dan tidak pernah keluar.

### 2.7 Platform simulator

| Hal | Oracle `jcsw` | Infineon (Java Card IDE) |
|---|---|---|
| Koneksi | `-host=socket:localhost:9125` | `-host=pcsc:Infineon` |
| Kunci pabrik | Disuntik dengan `Configurator.jar` (SCP03 KVN 10, 16 byte) | AES-256 (32 byte), lewat `cli-test/infineon.properties` |
| Catatan | Hidup dan mati bersama skrip | Perlu driver Virtual JC CAD dan simulator dijalankan dari IDE |
| Galat SW | Dengan MAC | Tanpa MAC (platform membuang data pada SW galat) |

---

## 3. Flow

### 3.1 Alur keseluruhan

```mermaid
flowchart TD
    A["Mulai"] --> B["build.ps1<br/>emrtd.cap dan build/alat"]
    B --> C["Nyalakan simulator<br/>jcsw atau Infineon via IDE"]
    C --> D["PERSO"]
    D --> E["TAP dengan MRZ"]
    E --> F["TAP dengan CAN"]
    F --> G["UJI"]
    G --> H{"Semua LULUS?"}
    H -- ya --> I["exit 0"]
    H -- tidak --> J["exit 1, baca log di hasil/"]
```

### 3.2 Alur perso

```mermaid
flowchart TD
    P1["SELECT ISD, baca versi kunci dan identitas kartu"] --> P2{"Versi kunci = 30?"}
    P2 -- ya --> P4
    P2 -- tidak --> P3["SCP03 kunci pabrik, PUT KEY:<br/>kunci per kartu versi 30"]
    P3 --> P4{"SELECT applet berhasil?"}
    P4 -- ya --> P5["Uninstall instance dan unload paket"]
    P4 -- tidak --> P6["Coba unload sisa paket<br/>(abaikan galat)"]
    P5 --> P7
    P6 --> P7["LOAD emrtd.cap lewat AMService"]
    P7 --> P8["INSTALL dan make selectable<br/>AID A0000002471001, hak Default Selected"]
    P8 --> P9["SELECT applet, buka SCP03 C-MAC + enkripsi"]
    P9 --> P10["Buat kunci AA dan CA di chip"]
    P10 --> P11["Susun MRZ, DG1, DG2, DG3, DG14, DG15, SOD, EF.CVCA"]
    P11 --> P12["Buat dan tulis file"]
    P12 --> P13["Pasang CVCA, password MRZ, password CAN"]
    P13 --> P14["LOCK (PUT DATA P2=FF)"]
    P14 --> P15["Perso selesai"]
```

### 3.3 Alur tap

```mermaid
flowchart TD
    T1["MRZ dari halaman data"] --> T2["SELECT MF, baca EF.CardAccess<br/>(tanpa PACE)"]
    T2 --> T3["PACE dengan MRZ atau CAN<br/>kunci sesi AES"]
    T3 --> T4["SELECT aplikasi eMRTD (dalam SM)"]
    T4 --> T5["Baca EF.COM, SOD, DG1, DG2, DG14, DG15"]
    T5 --> T6["Chip Authentication<br/>(kunci publik dari DG14)"]
    T6 --> T7["Terminal Authentication<br/>CVCA > DV > IS, tantangan, tanda tangan"]
    T7 --> T8["Baca DG3 (sidik jari)"]
    T8 --> T9["Active Authentication"]
    T9 --> T10["Passive Authentication<br/>cocokkan hash DG dengan SOD, rantai ke CSCA"]
    T10 --> T11{"Semua pemeriksaan lulus?"}
    T11 -- ya --> T12["PASPOR DITERIMA"]
    T11 -- tidak --> T13["PASPOR DITOLAK"]
```

---

## 4. Sequence diagram

### 4.1 Build sampai load

```mermaid
sequenceDiagram
    actor Dev as Pengembang
    participant B as build.ps1
    participant ECJ as ecj
    participant CV as Converter JC 3.1
    participant EM as Emrtd perso
    participant AMS as AMService
    participant K as Kartu (ISD)

    Dev->>B: jalankan
    B->>ECJ: kompilasi EmrtdApplet (Java 8, API 3.1.0 + GP)
    ECJ-->>B: .class
    B->>CV: convert (paket F0454D525444, applet ...01)
    CV-->>B: emrtd.cap
    B->>ECJ: kompilasi alat/src (Java 17)
    Dev->>EM: perso -cap=emrtd.cap
    EM->>K: SELECT ISD
    EM->>K: INITIALIZE UPDATE, EXTERNAL AUTHENTICATE (SCP03)
    EM->>AMS: load(PKG, cap)
    AMS->>K: INSTALL [for load], LOAD blok, ...
    K-->>AMS: 9000
    EM->>K: INSTALL [for install and make selectable]
    K-->>EM: 9000
```

### 4.2 Perso

```mermaid
sequenceDiagram
    participant EM as Emrtd (penerbit)
    participant ISD as ISD
    participant AP as Applet eMRTD

    EM->>ISD: SELECT ISD A000000151000000
    EM->>ISD: INITIALIZE UPDATE (identitas kartu, versi kunci)
    ISD-->>EM: versi kunci, 10 byte identitas
    alt kunci masih pabrik (FF)
        EM->>ISD: SCP03 dengan kunci pabrik
        EM->>ISD: PUT KEY ENC, MAC, DEK turunan (versi 30)
    end
    EM->>AP: SELECT A0000002471001
    EM->>AP: perintah perso tanpa SCP03
    AP-->>EM: 6982 (ditolak, kanal belum aman)
    EM->>AP: SCP03 (kunci versi 30, C-MAC + C-DEC)
    EM->>AP: LOCK sebelum data lengkap
    AP-->>EM: 6985 (ditolak)
    EM->>AP: 46 00 00 (buat kunci AA)
    AP-->>EM: kunci publik AA
    EM->>AP: 46 01 00 (buat kunci CA)
    AP-->>EM: kunci publik CA
    loop EF.CardAccess, COM, DG1, DG2, DG3, DG14, DG15, CVCA, SOD
        EM->>AP: E0 buat file (FID, ukuran)
        EM->>AP: D6 tulis (blok per blok)
        AP-->>EM: 9000
    end
    EM->>AP: DA 00 03 titik kepercayaan CVCA
    EM->>AP: DA 00 01 password MRZ
    EM->>AP: DA 00 02 password CAN
    EM->>AP: DA 00 FF LOCK
    AP-->>EM: 9000 (tahap operasi)
    EM->>AP: perintah perso setelah LOCK
    AP-->>EM: 6D00 (kanal perso tertutup)
```

### 4.3 PACE (akses ke chip)

```mermaid
sequenceDiagram
    participant R as Pembaca (Pace.java)
    participant C as Applet

    R->>C: SELECT MF, SELECT EF.CardAccess, READ BINARY
    C-->>R: PACEInfo (ECDH-GM, AES-128, P-256)
    R->>C: MSE: SET AT (PACE, password MRZ atau CAN)
    C-->>R: 9000
    R->>C: GENERAL AUTH langkah 1 (minta nonce)
    C-->>R: nonce terenkripsi (kunci dari password)
    R->>R: dekripsi nonce
    R->>C: GENERAL AUTH langkah 2 (kunci publik sementara pembaca)
    C-->>R: kunci publik sementara chip
    R->>C: GENERAL AUTH langkah 3 (titik hasil pemetaan)
    C-->>R: kunci publik chip kedua
    Note over R,C: kedua pihak menurunkan K_enc dan K_mac
    R->>C: GENERAL AUTH langkah 4 (token pembaca)
    C-->>R: token chip
    Note over R,C: PACE selesai, semua APDU berikutnya dalam SM AES
    R->>C: SELECT aplikasi eMRTD (SM)
    C-->>R: 9000 (SM)
```

Langkah yang dilompati atau tanpa MSE ditolak. Titik di luar kurva ditolak.
Setelah 10 kali CAN salah berturut-turut, CAN ditangguhkan (`6983`) sampai PACE dengan MRZ berhasil.

### 4.4 Chip Authentication dan Terminal Authentication

```mermaid
sequenceDiagram
    participant R as Pembaca (Eac.java)
    participant C as Applet

    Note over R,C: sudah dalam SM hasil PACE
    R->>C: READ BINARY DG14 (kunci publik CA)
    R->>C: MSE: SET AT (Chip Authentication)
    R->>C: GENERAL AUTH (kunci publik sementara pembaca)
    C-->>R: balasan lalu kunci sesi diganti (C_SWAP)
    Note over R,C: kunci sesi baru dari ECDH dengan kunci CA chip
    R->>C: MSE: SET DST (CVCA)
    R->>C: PSO: VERIFY CERTIFICATE (sertifikat DV)
    R->>C: MSE: SET DST (DV)
    R->>C: PSO: VERIFY CERTIFICATE (sertifikat IS)
    R->>C: MSE: SET AT (kunci IS)
    R->>C: GET CHALLENGE
    C-->>R: tantangan acak
    R->>R: tanda tangan ECDSA atas ID chip + tantangan
    R->>C: EXTERNAL AUTHENTICATE (tanda tangan)
    C-->>R: 9000 (hak DG3 diberikan)
    R->>C: SELECT dan READ BINARY DG3
    C-->>R: sidik jari (SM)
```

Urutan wajib: Chip Authentication dulu, baru Terminal Authentication. Sertifikat sebelum CA ditolak.
Hak DG3 hilang di sesi baru.

### 4.5 Active Authentication dan Passive Authentication

```mermaid
sequenceDiagram
    participant R as Pembaca
    participant C as Applet

    R->>C: INTERNAL AUTHENTICATE (8 byte acak)
    C-->>R: tanda tangan ECDSA oleh kunci privat AA chip
    R->>R: verifikasi dengan kunci publik DG15
    R->>R: hash DG1, DG2, DG3, DG14, DG15
    R->>R: cocokkan dengan EF.SOD
    R->>R: verifikasi tanda tangan SOD oleh Document Signer
    R->>R: verifikasi sertifikat DS oleh CSCA
    R->>R: periksa masa berlaku dan MRZ chip sama dengan halaman data
```

---

## 5. Test case

### 5.1 Pemetaan skenario

| Skenario | Perintah | Hasil yang diperiksa |
|---|---|---|
| Perso | `Emrtd perso` | Perso tanpa SCP03 ditolak, LOCK dini ditolak, LOCK tanpa CVCA ditolak, semua file tertulis |
| Tap MRZ | `Emrtd tap` | PACE MRZ, MRZ chip sama, CA, TA, PA, AA, masa berlaku, protokol tidak diturunkan |
| Tap CAN | `Emrtd tap-can` | Sama dengan tap MRZ, password CAN |
| Uji | `Emrtd uji` | Tes serangan dan pemalsuan di bawah |

### 5.2 Kelompok uji

| Kelompok | Contoh test case | Hasil yang diharapkan |
|---|---|---|
| Vektor PACE ICAO | Contoh hitung Doc 9303-11 Lampiran G.1 (kunci password, nonce, titik basis, kunci sesi, token) | Cocok dengan vektor resmi |
| Akses | SELECT atau READ BINARY DG1 tanpa PACE | `6982` |
| Akses | SM tanpa sesi | `6982` |
| Akses | EF.CardAccess tanpa SELECT aplikasi | Terbaca |
| BAC dihapus | GET CHALLENGE, EXTERNAL AUTHENTICATE lama | `6D00` |
| Setelah LOCK | Perintah perso, buat file | `6D00` |
| PACE | Langkah tanpa MSE, langkah dilompati, titik di luar kurva | Ditolak |
| PACE | Nonce tiap sesi | Berbeda |
| PACE | MRZ salah | Ditolak |
| PACE | 10 kali CAN salah, lalu CAN benar | `6983`, MRZ tetap bisa, CAN pulih setelah PACE MRZ |
| Berkas | File tidak ada, baca di luar ukuran | `6A82` (tanpa MAC di Infineon), `6B00` |
| SM | Perintah diubah di jalan | `6988`, sesi ditutup (`6982`) |
| AA | Tanda tangan sah, tanda tangan untuk tantangan lain | Diterima, ditolak |
| EAC | DG3 tanpa EAC, lewat SFI, hanya CA | Ditolak |
| EAC | Sertifikat sebelum CA, tanpa sertifikat, CVCA palsu, CVCA langsung ke IS, kedaluwarsa, diubah, terpotong | Ditolak |
| EAC | DV mengesahkan DV lain | Ditolak |
| EAC | Sertifikat DV dan IS sah, bukti tanda tangan sah | Diterima, DG3 terbaca |
| EAC | Bukti dengan kunci alat lain | Ditolak, DG3 tetap tertutup |
| EAC | Hak DG3 di sesi baru, alat sah tanpa hak sidik jari | Hilang, ditolak |
| EAC | Kunci CA chip berbeda dari DG14 | Terdeteksi |
| Kunci | Versi kunci kartu milik sendiri | Versi 30 |
| Kunci | Kunci pabrik dipakai lagi | Tidak bisa membuka kartu |
| Kunci | Kunci CSCA di disk tanpa kunci induk | Tidak terbuka |
| Kunci | Kunci antar kartu | Berbeda |
| Pemalsuan | Data asli | Diterima |
| Pemalsuan | Ubah 1 bit DG1, DG2, DG3, DG14, DG15 | Terdeteksi |
| Pemalsuan | Paspor ditandatangani CSCA lain | Ditolak |

### 5.3 Hasil terakhir

| Lingkungan | Hasil | Rincian |
|---|---|---|
| Oracle `jcsw` | `jalankan.ps1` exit 0 | Perso, tap MRZ, tap CAN, dan semua uji lulus |
| Infineon (Java Card IDE) | `uji-infineon.ps1` exit 0 | 82 baris LULUS, 0 GAGAL, penutup "SEMUA TES LULUS" |

Keluaran Infineon tersimpan di `hasil/infineon-semua.txt` (dan per tahap `infineon-perso.txt`,
`infineon-tap.txt`, `infineon-tap-can.txt`, `infineon-uji.txt`).

---

## 6. Cara menjalankan

Simulator Oracle (hidup dan mati sendiri):

```powershell
cd C:\repo\applet\emrtd
.\jalankan.ps1 -Buka
```

Simulator Infineon di Java Card IDE:
1. Pasang driver Infineon Virtual JC CAD sekali (perlu Administrator).
2. Di Java Card IDE: **Run > Run Configurations > New_configuration (1) > Run**, pilih "Infineon Virtual JC CAD Reader 0", OK.
3. Jalankan:

```powershell
cd C:\repo\applet\emrtd
.\uji-infineon.ps1
```

Catatan:
- Run dari IDE hanya menyalakan simulator. Load CAP dan perso dikerjakan oleh `Emrtd` (langkah 3).
- Kunci simulator Infineon ada di `cli-test\infineon.properties` (tidak ikut git).
- `uji-infineon.ps1` dan folder `data\kunci`, `data\pki`, `data\pki-eac` tidak ikut git.
- Setelah kode diubah: `.\build.ps1`.

---

## 7. Gambar PNG

Semua diagram Mermaid di atas ditampilkan juga sebagai PNG (file di folder `diagram/`), supaya tetap terlihat di aplikasi yang tidak mendukung Mermaid.

### 1.1 Konteks sistem

![1.1 Konteks sistem](diagram/01-konteks-sistem.png)

### 1.2 Lapisan

![1.2 Lapisan](diagram/02-lapisan.png)

### 2.1 Struktur kode

![2.1 Struktur kode](diagram/03-struktur-kode.png)

### 2.2 Build

![2.2 Build](diagram/04-build.png)

### 2.5 Mesin status applet

![2.5 Mesin status applet](diagram/05-mesin-status.png)

### 2.6 Manajemen kunci

![2.6 Manajemen kunci](diagram/06-manajemen-kunci.png)

### 3.1 Flow keseluruhan

![3.1 Flow keseluruhan](diagram/07-flow-keseluruhan.png)

### 3.2 Flow perso

![3.2 Flow perso](diagram/08-flow-perso.png)

### 3.3 Flow tap

![3.3 Flow tap](diagram/09-flow-tap.png)

### 4.1 Sequence: build sampai load

![4.1 Sequence: build sampai load](diagram/10-seq-build-load.png)

### 4.2 Sequence: perso

![4.2 Sequence: perso](diagram/11-seq-perso.png)

### 4.3 Sequence: PACE

![4.3 Sequence: PACE](diagram/12-seq-pace.png)

### 4.4 Sequence: Chip dan Terminal Authentication

![4.4 Sequence: Chip dan Terminal Authentication](diagram/13-seq-ca-ta.png)

### 4.5 Sequence: Active dan Passive Authentication

![4.5 Sequence: Active dan Passive Authentication](diagram/14-seq-aa-pa.png)

Membuat ulang setelah diagram diubah: `npm i @mermaid-js/mermaid-cli`, ambil tiap blok `mermaid`, lalu `mmdc -i blok.mmd -o gambar.png -s 2 -b white`.
