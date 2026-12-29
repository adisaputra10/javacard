package id.training.kartu.uji;

import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;

import javax.imageio.ImageIO;

import id.training.kartu.aplikasi.Utama;
import id.training.kartu.inti.Rak;
import id.training.kartu.inti.Simulator;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.image.WritableImage;
import javafx.scene.layout.Pane;
import javafx.stage.Stage;
import javafx.stage.Window;

/** Uji lewat jendela asli: mengisi kolom, menekan tombol, lalu memeriksa yang tampil. Pembaca pertama = simulator Oracle. */
public final class Uji {
    private static int gagal;
    private static Scene sc;

    public static void main(String[] a) throws Exception {
        Thread ui = new Thread(() -> Application.launch(Utama.class), "ui");
        ui.setDaemon(true);
        ui.start();
        int kode = 1;
        try {
            for (int i = 0; sc == null && i < 100; i++) {
                Thread.sleep(200);
                try {
                    sc = fx(() -> Window.getWindows().isEmpty() ? null : Window.getWindows().get(0).getScene());
                } catch (IllegalStateException e) {
                    // JavaFX belum siap
                }
            }
            selesai();
            if (System.getProperty("terpasang") != null) {
                terpasang(Path.of(System.getProperty("terpasang")));
                kode = gagal == 0 ? 0 : 1;
                System.out.println(kode == 0 ? "SEMUA UJI SIMULATOR LULUS" : "ADA UJI YANG GAGAL");
                System.exit(kode);
            }
            if (System.getProperty("infineon") != null) {
                sambung();
                kode = gagal == 0 ? 0 : 1;
                System.out.println(kode == 0 ? "SEMUA UJI SAMBUNG LULUS" : "ADA UJI YANG GAGAL");
                System.exit(kode);
            }
            // Hanya simulator Oracle yang boleh ditulisi uji ini.
            String p = fx(() -> String.valueOf(((ComboBox<?>) cari("#pembaca")).getValue()));
            if (!p.startsWith("Simulator Oracle")) {
                throw new IllegalStateException("Pembaca bukan simulator Oracle: " + p);
            }
            jalan();
            kode = gagal == 0 ? 0 : 1;
        } catch (Throwable e) {
            e.printStackTrace(System.out);
        }
        System.out.println(kode == 0 ? "SEMUA UJI UI LULUS" : "ADA UJI UI YANG GAGAL");
        System.exit(kode);
    }

    /** Keadaan aplikasi yang baru dipasang: tanpa kunci dan tanpa letak repo, simulator dinyalakan dari menu. */
    private static void terpasang(Path repo) throws Exception {
        Utama u = fx(() -> (Utama) ((Stage) sc.getWindow()).getUserData());
        System.out.println("       status awal: " + teks("#status"));
        fx(() -> {
            u.panduan("Cara memasang simulator", "/pasang-simulator.txt");
            return 0;
        });
        cek("Panduan memasang simulator terbuka", fx(() -> {
            for (Window w : List.copyOf(Window.getWindows())) {
                if (w.getScene().getRoot().lookup("#panduan") instanceof TextArea t && t.getText().contains("SIMULATOR INFINEON")) {
                    w.hide();
                    return true;
                }
            }
            return false;
        }));
        tab(1);
        cek("Tanpa repo: Perso belum tersedia", cari("#tombolPerso") == null && cari("#pilihRepo") != null);
        // Pengguna baru: kunci latihan sendiri, simulator dari folder repo, tanpa kunci penerbit yang ada di sana.
        Path dasar = Path.of(System.getProperty("kartu.dasar"));
        fx(() -> {
            ((Button) cari("#buatKunci")).fire();
            return 0;
        });
        Thread.sleep(500); // tab digambar pada pulsa berikutnya
        cek("Kunci latihan dibuat, Perso langsung tersedia", cari("#tombolPerso") != null
                && java.nio.file.Files.exists(dasar.resolve("data/kunci/induk.dpapi")));
        cek("Data contoh tetap terisi", "L898902C3".equals(fx(() -> ((TextField) cari("#perso_nomor")).getText())));
        cek("Folder emrtd masih bisa dipilih setelah membuat kunci", cari(".pilih-emrtd").isVisible());
        java.nio.file.Files.writeString(dasar.resolve("repo.txt"), repo.toString());
        fx(() -> {
            u.nyalakan(Simulator.ORACLE);
            return 0;
        });
        tunggu("Siap");
        selesai();
        tab(1);
        tekan("#tombolPerso");
        System.out.println("       " + teks("#pesanPerso"));
        tab(0);
        tekan("#tombolTap");
        cek("Perso dan baca dengan kunci latihan", "Paspor diterima".equals(teks("#putusan")) && sc.getRoot().lookupAll(".dilewati").isEmpty());
        fx(() -> {
            u.matikan(Simulator.ORACLE);
            return 0;
        });
        selesai();
        cek("Folder repo dipilih", fx(() -> u.pakaiRepo(repo.resolve("emrtd"))));
        tab(1);
        cek("Perso langsung tersedia tanpa buka ulang", cari("#tombolPerso") != null && !cari(".pilih-emrtd").isVisible());
        // Simulator Infineon yang sedang dipakai pengguna tidak boleh ditulisi uji ini.
        boolean dipakai = ProcessHandle.allProcesses().anyMatch(p -> p.info().command().orElse("").endsWith("WinSimulatorRelease.exe"));
        List<Simulator> diuji = dipakai ? List.of(Simulator.ORACLE) : List.of(Simulator.values());
        System.out.println("       diuji: " + diuji);
        for (int putaran = 1; putaran <= (dipakai ? 1 : 2); putaran++) {
            for (Simulator s : diuji) {
                fx(() -> {
                    u.nyalakan(s);
                    return 0;
                });
                long ms = tunggu("Siap");
                selesai();
                String p = fx(() -> String.valueOf(((ComboBox<?>) cari("#pembaca")).getValue()));
                cek(s.nama() + " #" + putaran + ": tersambung setelah " + ms + " ms ke " + p, p.contains(s.nama()) && teks("#status").equals("Siap"));
                tab(1);
                tekan("#tombolPerso");
                System.out.println("       " + teks("#pesanPerso"));
                tab(0);
                tekan("#tombolTap");
                cek(s.nama() + " #" + putaran + ": perso dan baca paspor", "Paspor diterima".equals(teks("#putusan")));
                // emrtd_applet tidak ada di repo publik, jadi bagian ini hanya jalan di PC yang punya foldernya.
                if (putaran == 1 && java.nio.file.Files.isDirectory(repo.resolve("emrtd_applet"))) {
                    thd89(s.nama());
                }
            }
            for (Simulator s : diuji) {
                fx(() -> {
                    u.matikan(s);
                    return 0;
                });
                selesai();
            }
            Thread.sleep(2500);
            selesai();
            cek("#" + putaran + " dimatikan: " + teks("#status"), (dipakai || !teks("#status").equals("Siap")) && !Simulator.ORACLE.nyala());
        }
    }

    /** Kedua applet memakai AID yang sama: perso yang satu harus menggantikan yang lain, dan sebaliknya. */
    private static void thd89(String nama) throws Exception {
        for (int jenis : new int[] {1, 1, 0}) {
            tab(1);
            fx(() -> {
                ((ComboBox<?>) cari("#jenisApplet")).getSelectionModel().select(jenis);
                return 0;
            });
            Thread.sleep(400);
            if (jenis == 1) {
                cek(nama + " THD89: isian CAN tidak ditampilkan", cari("#perso_can") == null);
                isi("#perso_lahir", "741399");
                tekan("#tombolPerso");
                cek(nama + " THD89: tanggal salah ditolak", teks("#pesanPerso").contains("YYMMDD"));
                isi("#perso_lahir", "740812");
            }
            tekan("#tombolPerso");
            System.out.println("       " + teks("#pesanPerso"));
            cek(nama + (jenis == 1 ? " THD89" : " kembali ke emrtd") + ": perso", teks("#pesanPerso").startsWith("Perso selesai"));
            if (jenis == 1) {
                gambar("perso-thd89");
            }
            tab(0);
            tekan("#tombolTap");
            System.out.println("       " + teks("#pesanTap"));
            cek(nama + (jenis == 1 ? " THD89" : " kembali ke emrtd") + ": baca", "Paspor diterima".equals(teks("#putusan"))
                    && sc.getRoot().lookupAll(".dilewati").size() == jenis);
            if (jenis == 1) {
                gambar("tap-thd89");
            }
        }
    }

    /** Simulator Infineon dinyalakan dan dimatikan selagi aplikasi terbuka; tombol Segarkan tidak pernah ditekan. */
    private static void sambung() throws Exception {
        String[] perintah = System.getProperty("infineon").split("\\|");
        ProcessBuilder b = new ProcessBuilder(perintah).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD);
        cek("Simulator mati: aplikasi menunggu (" + teks("#status") + ")", teks("#status").startsWith("Menunggu"));
        Process sim = b.start();
        try {
            System.out.println("       tersambung setelah " + tunggu("Siap") + " ms");
            cek("Simulator dinyalakan: tersambung sendiri", teks("#status").equals("Siap"));
            tab(1);
            tekan("#tombolPerso");
            System.out.println("       " + teks("#pesanPerso"));
            cek("Perso di simulator Infineon", teks("#pesanPerso").startsWith("Perso selesai"));
            tab(0);
            tekan("#tombolTap");
            System.out.println("       " + teks("#pesanTap"));
            cek("Baca paspor di simulator Infineon", "Paspor diterima".equals(teks("#putusan")));
            gambar("infineon");
            tambahEmrtd();
            sim.destroy();
            sim.waitFor();
            System.out.println("       terputus setelah " + tunggu("Menunggu") + " ms");
            cek("Simulator dimatikan: aplikasi tahu", teks("#status").startsWith("Menunggu"));
            sim = b.start();
            System.out.println("       tersambung lagi setelah " + tunggu("Siap") + " ms");
            cek("Simulator dinyalakan lagi: tersambung lagi", teks("#status").equals("Siap"));
        } finally {
            sim.destroy();
        }
    }

    /** emrtd.cap dimasukkan seperti applet biasa, lalu dipasang di kartu yang sudah berisi paspor. */
    private static void tambahEmrtd() throws Exception {
        Path cap = Path.of(System.getProperty("uji.cap", System.getProperty("emrtd.cap")));
        System.out.println("       berkas: " + cap);
        tambah(cap);
        System.out.println("       menu: " + menu() + " | " + teks("#pesanDinamis"));
        tekanLaluJawab("#dinamisPasang", ButtonType.CANCEL);
        cek("emrtd.cap: Batal tidak mengubah kartu", teks("#pesanDinamis").contains("sudah tersedia di menu E-paspor"));
        tekanLaluJawab("#dinamisPasang", ButtonType.OK);
        System.out.println("       " + teks("#pesanDinamis"));
        cek("emrtd.cap: terpasang, diberi tahu masih kosong", teks("#pesanDinamis").contains("masih kosong"));
        aturTeks("nama=E-paspor (CAP)\n[Mulai perso]\nkepala=80500000\ndata={Tantangan:hex}\nle=256\n[Pilih DG1]\nkepala=00A4020C\ndata=0101\n");
        tekanPerintah("Mulai perso", "0102030405060708");
        System.out.println("       INITIALIZE UPDATE: " + hasil("Mulai perso"));
        cek("emrtd.cap: applet menjawab lewat tombol buatan", hasil("Mulai perso").length() >= 58);
        tekanPerintah("Pilih DG1");
        System.out.println("       DG1: " + hasil("Pilih DG1"));
        cek("emrtd.cap: data belum ada dan ditolak", hasil("Pilih DG1").contains("ditolak"));
        gambar("emrtd-cap");
        fx(() -> {
            ((ToggleButton) cari("#menu-ModulEmrtd")).fire();
            return 0;
        });
        tekan("#tombolTap");
        System.out.println("       tap setelah dipasang ulang: " + teks("#pesanTap"));
        cek("emrtd.cap: paspor lama sudah tidak ada", cari("#putusan") == null && teks("#pesanTap").contains("Isi dulu"));
        tab(1);
        tekan("#tombolPerso");
        System.out.println("       " + teks("#pesanPerso"));
        tab(0);
        tekan("#tombolTap");
        cek("Perso ulang lewat menu E-paspor lalu diterima", "Paspor diterima".equals(teks("#putusan")));
    }

    /** Menekan tombol yang memunculkan pertanyaan, lalu menjawabnya. */
    private static void tekanLaluJawab(String id, ButtonType jawab) throws Exception {
        selesai();
        Platform.runLater(() -> ((Button) cari(id)).fire());
        Thread.sleep(700);
        fx(() -> {
            DialogPane d = (DialogPane) Window.getWindows().stream().map(w -> w.getScene().getRoot())
                    .filter(DialogPane.class::isInstance).findFirst().orElseThrow();
            ((Button) d.lookupButton(jawab)).fire();
            return 0;
        });
        selesai();
    }

    private static long tunggu(String awal) throws Exception {
        long t = System.nanoTime();
        while (!teks("#status").startsWith(awal) && System.nanoTime() - t < 15_000_000_000L) {
            Thread.sleep(50);
        }
        return (System.nanoTime() - t) / 1_000_000;
    }

    private static void jalan() throws Exception {
        tekan("#tombolTap");
        cek("Kartu kosong ditolak dengan pesan", !teks("#pesanTap").isEmpty() && cari("#putusan") == null);

        tab(1);
        isi("#perso_can", "12");
        tekan("#tombolPerso");
        cek("CAN 2 angka ditolak sebelum kartu disentuh", teks("#pesanPerso").contains("6 angka"));
        isi("#perso_can", "482913");
        for (int i = 1; i <= 2; i++) {
            tekan("#tombolPerso");
            System.out.println("      " + teks("#pesanPerso"));
            cek("Perso ke-" + i + " selesai", teks("#pesanPerso").startsWith("Perso selesai"));
        }
        gambar("perso");

        tab(0);
        tekan("#tombolTap");
        cek("Tap MRZ: paspor diterima", "Paspor diterima".equals(teks("#putusan")));
        System.out.println("      " + teks("#pesanTap"));
        cek("Tidak ada pemeriksaan dilewati", sc.getRoot().lookupAll(".dilewati").isEmpty());
        gambar("tap");

        isi("#tapNomor", "X898902C3");
        tekan("#tombolTap");
        cek("Nomor paspor salah ditolak", teks("#pesanTap").contains("salah") && cari("#putusan") == null);
        isi("#tapNomor", "L898902C3");
        isi("#tapLahir", "741312");
        tekan("#tombolTap");
        cek("Tanggal tidak sah ditolak", teks("#pesanTap").contains("YYMMDD"));

        fx(() -> {
            ((RadioButton) cari("#pilihCan")).fire();
            return 0;
        });
        tekan("#tombolTap");
        cek("Tap CAN: paspor diterima", "Paspor diterima".equals(teks("#putusan")));

        fx(() -> {
            ((ToggleButton) cari("#menu-ModulKonsol")).fire();
            return 0;
        });
        tekan("#tombolKirim");
        String k = fx(() -> ((TextArea) cari("#konsolKeluar")).getText());
        cek("Konsol: DG1 tanpa PACE ditolak 6982", k.contains("SW 9000") && k.contains("SW 6982"));
        gambar("konsol");
        dinamis();
        tambahEmrtd();
    }

    /** Applet kedua dimasukkan saat aplikasi berjalan, dipasang di samping e-paspor, lalu dipakai lewat tombolnya. */
    private static void dinamis() throws Exception {
        Path cap = Path.of(System.getProperty("contoh"), "kalkulator.cap");
        tambah(cap);
        cek("Applet baru muncul di menu", "Kalkulator".equals(menu()));
        tekanPerintah("Tambah", "2", "3");
        cek("Belum terpasang: perintah ditolak dengan pesan", hasil("Tambah").contains("ditolak"));
        tekan("#dinamisPasang");
        cek("Pasang ke kartu", teks("#pesanDinamis").equals("Terpasang di kartu."));
        tekanPerintah("Tambah", "1200", "34");
        cek("1200 + 34 = 1234", hasil("Tambah").equals("1234"));
        tekanPerintah("Kurang", "5", "8");
        cek("5 - 8 = -3", hasil("Kurang").equals("-3"));
        tekanPerintah("Tambah", "70000", "1");
        cek("Angka terlalu besar ditolak", hasil("Tambah").contains("tidak muat"));
        gambar("dinamis");

        String teks = fx(() -> ((TextArea) cari("#dinamisTeks")).getText());
        aturTeks(teks.replace("le=2", "le=abc"));
        cek("Pengaturan salah ditolak", teks("#dinamisGalat").contains("le harus"));
        aturTeks(teks + "\n[Tambah lalu kurang]\nkepala=80200000\ndata=0009{B:angka2}\nle=2\nbalasan=hex\ndahului=Tambah\n");
        tekanPerintah("Tambah", "1", "1");
        tekanPerintah("Tambah lalu kurang", "1");
        cek("Tombol baru langsung bisa dipakai", hasil("Tambah lalu kurang").equals("0008"));

        fx(() -> {
            ((ToggleButton) cari("#menu-ModulEmrtd")).fire();
            return 0;
        });
        tekan("#tombolTap");
        cek("E-paspor tetap terbaca di kartu yang sama", "Paspor diterima".equals(teks("#putusan")));

        tambah(cap);
        cek("CAP yang sama tidak menjadi dua", fx(() -> sc.getRoot().lookupAll("#menu-AppletDinamis").size()) == 1);
        tekan("#dinamisHapus");
        cek("Hapus dari kartu", teks("#pesanDinamis").startsWith("Applet tidak ada lagi"));
        tekanPerintah("Tambah", "2", "3");
        cek("Setelah dihapus, applet tidak menjawab", hasil("Tambah").contains("ditolak"));
        try {
            Rak.tambah(Path.of(System.getProperty("contoh"), "kalkulator.txt"));
            cek("Berkas bukan CAP ditolak", false);
        } catch (IOException e) {
            cek("Berkas bukan CAP ditolak", true);
        }
    }

    private static void tambah(Path cap) throws Exception {
        selesai();
        fx(() -> {
            ((Utama) ((Stage) sc.getWindow()).getUserData()).tambah(cap);
            return 0;
        });
        selesai();
    }

    private static String menu() throws Exception {
        return fx(() -> ((ToggleButton) sc.getRoot().lookupAll("#menu-AppletDinamis").stream().reduce((a, b) -> b).orElseThrow()).getText());
    }

    private static void aturTeks(String s) throws Exception {
        fx(() -> {
            ((TextArea) cari("#dinamisTeks")).setText(s);
            return 0;
        });
        tekan("#dinamisSimpan");
    }

    private static Pane baris(String nama) {
        return sc.getRoot().lookupAll(".perintah").stream().filter(n -> ((Button) n).getText().equals(nama))
                .map(n -> (Pane) n.getParent()).findFirst().orElseThrow();
    }

    private static void tekanPerintah(String nama, String... nilai) throws Exception {
        selesai();
        fx(() -> {
            int i = 0;
            for (Node n : baris(nama).lookupAll(".text-field")) {
                ((TextField) n).setText(nilai[i++]);
            }
            ((Button) baris(nama).lookup(".perintah")).fire();
            return 0;
        });
        selesai();
    }

    private static String hasil(String nama) throws Exception {
        return fx(() -> ((Label) baris(nama).lookup(".hasil")).getText());
    }

    private static <T> T fx(Callable<T> c) throws Exception {
        FutureTask<T> t = new FutureTask<>(c);
        Platform.runLater(t);
        return t.get(30, TimeUnit.SECONDS);
    }

    private static Node cari(String id) {
        return sc.getRoot().lookup(id);
    }

    private static String teks(String id) throws Exception {
        return fx(() -> cari(id) instanceof Label l ? l.getText() : null);
    }

    private static void isi(String id, String s) throws Exception {
        fx(() -> {
            ((TextField) cari(id)).setText(s);
            return 0;
        });
    }

    private static void tab(int i) throws Exception {
        fx(() -> {
            ((TabPane) cari("#tabEmrtd")).getSelectionModel().select(i);
            return 0;
        });
        Thread.sleep(300);
    }

    private static void tekan(String id) throws Exception {
        selesai();
        fx(() -> {
            ((Button) cari(id)).fire();
            return 0;
        });
        selesai();
    }

    /** Menunggu sampai tidak ada pekerjaan kartu (pilihan pembaca aktif lagi). */
    private static void selesai() throws Exception {
        for (int i = 0, tenang = 0; i < 1200 && tenang < 3; i++) {
            Thread.sleep(100);
            tenang = fx(() -> cari("#pembaca").isDisabled()) ? 0 : tenang + 1;
        }
    }

    private static void gambar(String nama) throws Exception {
        WritableImage w = fx(() -> sc.snapshot(null));
        int l = (int) w.getWidth();
        int t = (int) w.getHeight();
        BufferedImage b = new BufferedImage(l, t, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < t; y++) {
            for (int x = 0; x < l; x++) {
                b.setRGB(x, y, w.getPixelReader().getArgb(x, y));
            }
        }
        ImageIO.write(b, "png", new File(System.getProperty("hasil"), "ui-" + nama + ".png"));
    }

    private static void cek(String nama, boolean ok) {
        System.out.println((ok ? "LULUS  " : "GAGAL  ") + nama);
        gagal += ok ? 0 : 1;
    }
}
