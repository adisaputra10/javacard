package id.training.kartu.modul.dinamis;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;

import id.training.kartu.inti.GlobalPlatform;
import id.training.kartu.inti.Konteks;
import id.training.kartu.inti.Kripto;
import id.training.kartu.inti.Kunci;
import id.training.kartu.inti.ModulApplet;
import id.training.kartu.inti.Perintah;
import id.training.kartu.inti.Rak;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Alert;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/** Applet yang dimasukkan pengguna dari berkas CAP. Tombolnya dibuat dari layar.txt, tanpa menulis kode. */
public final class AppletDinamis implements ModulApplet {
    private static final String PETUNJUK = """
            # Satu tombol per bagian. Contoh:
            # [Tambah]
            # kepala=80100000
            # data={Bilangan 1:angka2}{Bilangan 2:angka2}
            # le=2
            # balasan=angka
            #
            # data: byte tetap dalam hex, atau isian {Nama:jenis}. Jenis: angka1 sampai angka8 (jumlah byte), hex, teks.
            # balasan: hex, angka, angka-bertanda, teks.
            # dahului=Nama tombol: jalankan tombol lain dulu di sambungan yang sama, misalnya verifikasi PIN.
            """;

    private final Rak.Isi isi;
    private String teks;
    private List<Perintah> perintah;
    private final Map<String, List<TextField>> isian = new LinkedHashMap<>();
    private final VBox tombol = new VBox(16);
    private final Label pesan = new Label();
    private Konteks k;

    public AppletDinamis(Rak.Isi isi) {
        this.isi = isi;
        teks = isi.layar();
        perintah = Perintah.urai(teks, new LinkedHashMap<>());
    }

    public Path folder() {
        return isi.folder();
    }

    @Override
    public String nama() {
        Map<String, String> u = new LinkedHashMap<>();
        Perintah.urai(teks, u);
        return u.getOrDefault("nama", Kripto.hex(isi.cap().paket()));
    }

    /** AID instance: dari baris instance= di layar.txt, atau sama dengan AID kelas applet pertama. */
    @Override
    public byte[] aid() {
        return instance(teks);
    }

    private byte[] instance(String t) {
        Map<String, String> u = new LinkedHashMap<>();
        Perintah.urai(t, u);
        String s = u.getOrDefault("instance", "").replaceAll("\\s", "");
        if (s.isEmpty()) {
            return isi.cap().kelas().get(0);
        }
        if (!s.matches("([0-9A-Fa-f]{2}){5,16}")) {
            throw new IllegalArgumentException("instance harus AID 5 sampai 16 byte heksadesimal");
        }
        return Kripto.hex(s);
    }

    @Override
    public Node layar(Konteks konteks) {
        k = konteks;
        Label info = new Label("Paket " + Kripto.hex(isi.cap().paket()) + " versi " + isi.cap().versi() + "\nKelas applet "
                + String.join(", ", isi.cap().kelas().stream().map(Kripto::hex).toList()));
        info.getStyleClass().add("mono");
        pesan.setId("pesanDinamis");
        pesan.setWrapText(true);

        Button pasang = aksi("Pasang ke kartu", "dinamisPasang", this::pasang);
        pasang.getStyleClass().add("utama");
        Button hapus = aksi("Hapus dari kartu", "dinamisHapus", this::hapusDariKartu);
        Button buang = aksi("Keluarkan dari daftar", "dinamisBuang", this::keluarkan);
        HBox kelola = new HBox(12, pasang, hapus, buang);

        TextArea t = new TextArea(teks + (perintah.isEmpty() ? "\n" + PETUNJUK : ""));
        t.setId("dinamisTeks");
        t.getStyleClass().add("mono");
        t.setPrefRowCount(16);
        Label galat = new Label();
        galat.setId("dinamisGalat");
        galat.getStyleClass().add("gagal");
        Button simpan = new Button("Simpan");
        simpan.setId("dinamisSimpan");
        simpan.setOnAction(e -> {
            try {
                List<Perintah> baru = Perintah.urai(t.getText(), new LinkedHashMap<>());
                instance(t.getText());
                isi.simpanLayar(t.getText());
                teks = t.getText();
                perintah = baru;
                galat.setText("");
                susun();
                k.kenali();
            } catch (IllegalArgumentException | IOException x) {
                galat.setText(x.getMessage());
            }
        });
        TitledPane ubah = new TitledPane("Atur nama dan tombol", new VBox(8, t, new HBox(12, simpan, galat)));
        String pemilik = k.pemilikPaket(isi.cap().paket());
        ubah.setExpanded(perintah.isEmpty() && pemilik == null);
        if (pemilik != null) {
            tampil("Applet ini sudah tersedia di menu " + pemilik + ". Pakai menu itu untuk mengisi dan membacanya.", false);
        }

        susun();
        VBox v = new VBox(18, info, k.barisKunci(), kelola, pesan, tombol, ubah);
        v.getStyleClass().add("isi");
        ScrollPane s = new ScrollPane(v);
        s.setFitToWidth(true);
        return s;
    }

    private Button aksi(String nama, String id, Runnable r) {
        Button b = new Button(nama);
        b.setId(id);
        b.disableProperty().bind(k.sibuk());
        b.setOnAction(e -> r.run());
        return b;
    }

    // ----------------------------------------------------------------- KELOLA

    private interface Kelola {
        void jalan(GlobalPlatform gp) throws Exception;
    }

    private void kelola(String nama, String selesai, Kelola kerja) {
        GlobalPlatform.KunciKartu berkas;
        try {
            berkas = k.kunciKartu();
        } catch (IOException | IllegalArgumentException e) {
            tampil(e.getMessage(), true);
            return;
        }
        Kunci induk = k.induk();
        tampil(nama + "...", false);
        k.jalankan(nama, ch -> {
            kerja.jalan(GlobalPlatform.buka(ch, induk, berkas));
            return true;
        }, x -> {
            tampil(selesai, false);
            k.kenali();
        }, x -> tampil(x.getMessage(), true));
    }

    private void pasang() {
        if (!k.setuju("Pasang ke kartu fisik?", "Kalau paket ini sudah ada di kartu, paket lama beserta datanya dihapus dulu.")) {
            return;
        }
        String pemilik = k.pemilikPaket(isi.cap().paket());
        if (pemilik != null && !setujuGanti(pemilik)) {
            return;
        }
        byte[] instance = aid();
        List<byte[]> kelas = isi.cap().kelas();
        String selesai = pemilik == null ? "Terpasang di kartu."
                : "Terpasang di kartu, tetapi masih kosong. Isi lewat menu " + pemilik + " > Perso.";
        kelola("Pasang " + nama(), selesai, gp -> {
            gp.hapus(isi.cap().paket());
            gp.muat(isi.cap());
            for (int i = 0; i < kelas.size(); i++) {
                gp.pasang(isi.cap().paket(), kelas.get(i), i == 0 ? instance : kelas.get(i), false);
            }
        });
    }

    private boolean setujuGanti(String pemilik) {
        Alert a = new Alert(Alert.AlertType.WARNING, "Paket CAP ini sama dengan " + pemilik + ". Data " + pemilik
                + " yang sudah ada di kartu akan terhapus, dan applet yang baru masih kosong. Untuk mengisinya, pakai menu "
                + pemilik + ".", ButtonType.CANCEL, ButtonType.OK);
        a.setHeaderText("Ganti " + pemilik + " di kartu?");
        a.initOwner(k.jendela());
        return a.showAndWait().filter(b -> b == ButtonType.OK).isPresent();
    }

    private void hapusDariKartu() {
        if (k.setuju("Hapus dari kartu fisik?", "Applet beserta semua data di dalamnya dihapus dan tidak bisa dikembalikan.")) {
            kelola("Hapus " + nama(), "Applet tidak ada lagi di kartu.", gp -> gp.hapus(isi.cap().paket()));
        }
    }

    private void keluarkan() {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION, "Berkas CAP dan pengaturan tombolnya dihapus dari aplikasi. "
                + "Applet di kartu tidak berubah.");
        a.setHeaderText("Keluarkan " + nama() + " dari daftar?");
        a.initOwner(k.jendela());
        if (a.showAndWait().filter(b -> b == ButtonType.OK).isPresent()) {
            try {
                isi.hapus();
                k.lepas(this);
            } catch (IOException e) {
                tampil(e.getMessage(), true);
            }
        }
    }

    // --------------------------------------------------------------- PERINTAH

    private void susun() {
        isian.clear();
        tombol.getChildren().clear();
        for (Perintah p : perintah) {
            FlowPane baris = new FlowPane(12, 8);
            baris.setAlignment(Pos.BOTTOM_LEFT);
            List<TextField> kolom = new ArrayList<>();
            for (Perintah.Bagian b : p.isian()) {
                TextField t = new TextField();
                t.setPrefColumnCount(12);
                Label l = new Label(b.nama());
                l.setLabelFor(t);
                l.getStyleClass().add("redup");
                kolom.add(t);
                baris.getChildren().add(new VBox(4, l, t));
            }
            isian.put(p.nama(), kolom);
            Label hasil = new Label();
            hasil.getStyleClass().add("hasil");
            hasil.setMinHeight(32);
            Button b = new Button(p.nama());
            b.getStyleClass().add("perintah");
            b.disableProperty().bind(k.sibuk());
            b.setOnAction(e -> kirim(p, hasil));
            baris.getChildren().addAll(b, hasil);
            tombol.getChildren().add(baris);
        }
    }

    private void kirim(Perintah p, Label hasil) {
        byte[] dulu;
        byte[] apdu;
        try {
            dulu = p.dahului() == null ? null : apdu(cari(p.dahului()));
            apdu = apdu(p);
        } catch (IllegalArgumentException e) {
            hasil(hasil, e.getMessage(), true);
            return;
        }
        byte[] aid = aid();
        hasil(hasil, "", false);
        k.jalankan(p.nama(), ch -> {
            harus("SELECT applet", ch, new CommandAPDU(0x00, 0xA4, 0x04, 0x0C, aid));
            if (dulu != null) {
                harus(p.dahului(), ch, new CommandAPDU(dulu));
            }
            return p.tafsir(harus(p.nama(), ch, new CommandAPDU(apdu)));
        }, s -> hasil(hasil, s.isEmpty() ? "Berhasil" : s, false), x -> hasil(hasil, x.getMessage(), true));
    }

    private Perintah cari(String nama) {
        return perintah.stream().filter(q -> q.nama().equals(nama)).findFirst().orElseThrow();
    }

    private byte[] apdu(Perintah p) {
        return p.apdu(isian.get(p.nama()).stream().map(TextField::getText).toList());
    }

    private static byte[] harus(String apa, CardChannel ch, CommandAPDU c) throws CardException {
        ResponseAPDU r = ch.transmit(c);
        if (r.getSW() != 0x9000) {
            throw new CardException(apa + " ditolak: " + Kripto.sw(r.getSW()));
        }
        return r.getData();
    }

    private void tampil(String s, boolean galat) {
        hasil(pesan, s, galat);
    }

    private static void hasil(Label l, String s, boolean galat) {
        l.setText(s);
        l.getStyleClass().remove("gagal");
        if (galat) {
            l.getStyleClass().add("gagal");
        }
    }
}
