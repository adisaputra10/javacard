package id.training.kartu.modul.emrtd;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;

import id.training.kartu.inti.GlobalPlatform;
import id.training.kartu.inti.Konteks;
import id.training.kartu.inti.Kunci;
import id.training.kartu.inti.ModulApplet;
import id.training.kartu.inti.Penerbit;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/** Layar e-paspor: tap dan perso. */
public final class ModulEmrtd implements ModulApplet {
    /** Lokasi berkas diisi skrip jalankan.ps1; nilai bawaan dipakai kalau aplikasi dibagikan. */
    private Path data = Path.of(System.getProperty("emrtd.data", "data"));
    private final Path cap = Path.of(System.getProperty("emrtd.cap", "data/emrtd.cap"));
    private Kunci induk;

    private Konteks k;
    private int tabTerakhir;
    private final Label pesanTap = pesan("pesanTap");
    private final Label pesanPerso = pesan("pesanPerso");
    private final VBox hasil = new VBox(16);
    private final Map<String, TextField> isian = new LinkedHashMap<>();
    private byte[] foto;

    @Override
    public String nama() {
        return "E-paspor";
    }

    @Override
    public byte[] aid() {
        return Paspor.AID;
    }

    @Override
    public byte[] paket() {
        return Paspor.PAKET;
    }

    @Override
    public Node layar(Konteks konteks) {
        k = konteks;
        induk = k.induk();
        if (induk != null && System.getenv("EMRTD_MASTER") == null) {
            data = Penerbit.folder();
        }
        Properties contoh = contoh();
        Tab tap = new Tab("Baca paspor", gulung(layarTap(contoh)));
        Tab perso = new Tab("Perso", gulung(layarPerso(contoh)));
        tap.setId("tabTap");
        perso.setId("tabPerso");
        TabPane t = new TabPane(tap, perso);
        t.setId("tabEmrtd");
        // Layar disusun ulang setelah kunci dipilih; pengguna tetap di tab yang sama.
        t.getSelectionModel().select(tabTerakhir);
        t.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> tabTerakhir = b.intValue());
        t.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        return t;
    }

    private Properties contoh() {
        Properties p = new Properties();
        Path f = data.resolve("paspor.properties");
        if (!Files.exists(f)) { // kunci latihan baru: data contohnya tetap yang ikut di aplikasi
            f = Path.of(System.getProperty("emrtd.data", "data"), "paspor.properties");
        }
        if (Files.exists(f)) {
            try (var in = Files.newInputStream(f)) {
                p.load(in);
            } catch (IOException e) {
                pesanPerso.setText("Data contoh tidak terbaca: " + e.getMessage());
            }
        }
        return p;
    }

    // -------------------------------------------------------------------- TAP

    private Node layarTap(Properties contoh) {
        RadioButton mrz = new RadioButton("Data MRZ");
        RadioButton can = new RadioButton("CAN (6 angka di halaman data)");
        ToggleGroup g = new ToggleGroup();
        mrz.setToggleGroup(g);
        can.setToggleGroup(g);
        mrz.setSelected(true);
        can.setId("pilihCan");
        TextField nomor = teks("tapNomor", contoh.getProperty("nomor", ""), 9);
        TextField lahir = teks("tapLahir", contoh.getProperty("lahir", ""), 6);
        TextField berlaku = teks("tapBerlaku", contoh.getProperty("berlaku_sampai", ""), 6);
        TextField angka = teks("tapCan", contoh.getProperty("can", ""), 6);
        HBox baris1 = new HBox(16, kolom("Nomor paspor", nomor), kolom("Lahir (YYMMDD)", lahir), kolom("Berlaku (YYMMDD)", berlaku));
        HBox baris2 = new HBox(16, kolom("CAN", angka));
        baris1.visibleProperty().bind(mrz.selectedProperty());
        baris1.managedProperty().bind(baris1.visibleProperty());
        baris2.visibleProperty().bind(can.selectedProperty());
        baris2.managedProperty().bind(baris2.visibleProperty());

        Button baca = new Button("Baca paspor");
        baca.setId("tombolTap");
        baca.getStyleClass().add("utama");
        baca.disableProperty().bind(k.sibuk());
        baca.setOnAction(e -> {
            hasil.getChildren().clear();
            String sandi;
            try {
                sandi = can.isSelected() ? Paspor.sandiCan(angka.getText().trim())
                        : Paspor.sandiMrz(nomor.getText(), lahir.getText().trim(), berlaku.getText().trim());
            } catch (IllegalArgumentException x) {
                tampil(pesanTap, x.getMessage(), true);
                return;
            }
            boolean pakaiCan = can.isSelected();
            k.jalankan("Baca paspor", ch -> Paspor.tap(ch, pakaiCan, sandi, data, induk, s -> kabar(pesanTap, s)),
                    h -> {
                        tampil(pesanTap, "", false);
                        hasil.getChildren().setAll(tampilan(h));
                    }, x -> tampil(pesanTap, x.getMessage(), true));
        });
        VBox v = new VBox(16, new HBox(20, mrz, can), baris1, baris2, new HBox(16, baca, pesanTap), hasil);
        ((HBox) v.getChildren().get(3)).setAlignment(Pos.CENTER_LEFT);
        v.getStyleClass().add("isi");
        return v;
    }

    private static Node tampilan(Paspor.Hasil h) {
        long lewat = h.periksa().values().stream().filter(s -> s == Paspor.Status.DILEWATI).count();
        Label judul = new Label(h.diterima() ? "Paspor diterima" : "Paspor ditolak");
        judul.setId("putusan");
        judul.getStyleClass().addAll("putusan", h.diterima() ? "lulus" : "gagal");
        Label sub = new Label(h.ms() + " ms" + (lewat > 0 ? ", " + lewat + " pemeriksaan dilewati" : ""));
        sub.getStyleClass().add("redup");

        String m = h.mrz();
        String[] nama = m.substring(5, 44).split("<<", 2);
        String l = m.substring(44);
        GridPane d = new GridPane();
        d.setHgap(20);
        d.setVgap(6);
        String[][] f = {{"Nama keluarga", bersih(nama[0])}, {"Nama depan", nama.length > 1 ? bersih(nama[1]) : ""},
            {"Nomor paspor", bersih(l.substring(0, 9))}, {"Kewarganegaraan", bersih(l.substring(10, 13))},
            {"Lahir", l.substring(13, 19)}, {"Jenis kelamin", l.substring(20, 21)}, {"Berlaku sampai", l.substring(21, 27)},
            {"Ditandatangani oleh", h.penandaTangan()}};
        for (int i = 0; i < f.length; i++) {
            Label a = new Label(f[i][0]);
            a.getStyleClass().add("redup");
            Label b = new Label(f[i][1]);
            b.setWrapText(true);
            d.addRow(i, a, b);
        }
        HBox atas = new HBox(20, gambar(h.foto(), 150, 200));
        if (h.jari() != null) {
            VBox jari = new VBox(4, gambar(h.jari(), 80, 100), new Label("DG3"));
            atas.getChildren().add(jari);
        }
        atas.getChildren().add(d);

        VBox cek = new VBox(4);
        h.periksa().forEach((n, s) -> {
            Label a = new Label(switch (s) {
                case LULUS -> "Lulus";
                case GAGAL -> "Gagal";
                case DILEWATI -> "Dilewati";
            });
            a.setMinWidth(70);
            a.getStyleClass().add(s.name().toLowerCase());
            cek.getChildren().add(new HBox(8, a, new Label(n)));
        });
        Label mrz = new Label(m.substring(0, 44) + "\n" + l);
        mrz.getStyleClass().add("mrz");
        return new VBox(16, new VBox(judul, sub), atas, cek, mrz);
    }

    private static String bersih(String s) {
        return s.replace('<', ' ').trim();
    }

    private static ImageView gambar(byte[] jpeg, int w, int h) {
        ImageView v = new ImageView(new Image(new ByteArrayInputStream(jpeg)));
        v.setFitWidth(w);
        v.setFitHeight(h);
        v.setPreserveRatio(true);
        return v;
    }

    // ------------------------------------------------------------------ PERSO

    private Node layarPerso(Properties contoh) {
        if (induk == null || !Files.exists(cap)) {
            Label l = new Label(induk == null
                    ? "Untuk menulis paspor ke kartu, aplikasi memerlukan kunci penerbit. Pilih salah satu cara di bawah. "
                            + "Membaca paspor tidak memerlukan kunci ini."
                    : "Berkas applet tidak ditemukan: " + cap + ". Jalankan build.ps1 di folder emrtd dulu.");
            l.setWrapText(true);
            VBox v = new VBox(16, l);
            if (induk == null && System.getProperty("os.name").startsWith("Windows")) {
                v.getChildren().add(pilihPenerbit());
            }
            v.getStyleClass().add("isi");
            return v;
        }
        String[][] f = {{"nama_keluarga", "Nama keluarga"}, {"nama_depan", "Nama depan"}, {"nomor", "Nomor paspor"},
            {"negara", "Negara penerbit"}, {"kewarganegaraan", "Kewarganegaraan"}, {"lahir", "Lahir (YYMMDD)"},
            {"berlaku_sampai", "Berlaku sampai (YYMMDD)"}, {"nomor_pribadi", "Nomor pribadi"}, {"can", "CAN (6 angka)"}};
        GridPane g = new GridPane();
        g.setHgap(16);
        g.setVgap(10);
        for (int i = 0; i < f.length; i++) {
            TextField t = teks("perso_" + f[i][0], contoh.getProperty(f[i][0], ""), 16);
            isian.put(f[i][0], t);
            g.add(kolom(f[i][1], t), i % 3, i / 3);
        }
        ComboBox<String> kelamin = new ComboBox<>();
        kelamin.getItems().addAll("F", "M");
        kelamin.setValue(contoh.getProperty("kelamin", "F").trim());
        g.add(kolom("Jenis kelamin", kelamin), 0, 3);

        ImageView lihat = new ImageView();
        lihat.setFitWidth(90);
        lihat.setFitHeight(120);
        Label namaFoto = new Label("Siluet spesimen");
        try {
            lihat.setImage(new Image(new ByteArrayInputStream(Dokumen.silhouette())));
        } catch (Exception e) {
            namaFoto.setText("Siluet spesimen (pratinjau gagal: " + e.getMessage() + ")");
        }
        Button pilihFoto = new Button("Pilih foto...");
        pilihFoto.setOnAction(e -> {
            File b = pilih("Foto", "*.jpg", "*.jpeg", "*.png", "*.bmp");
            if (b != null) {
                try {
                    foto = Paspor.siapkanFoto(b.toPath());
                    lihat.setImage(new Image(new ByteArrayInputStream(foto)));
                    namaFoto.setText(b.getName() + " (" + foto.length + " byte)");
                } catch (IOException x) {
                    tampil(pesanPerso, x.getMessage(), true);
                }
            }
        });
        HBox barisFoto = new HBox(12, pilihFoto, namaFoto, lihat);
        barisFoto.setAlignment(Pos.CENTER_LEFT);

        Button tulis = new Button("Tulis ke kartu");
        tulis.setId("tombolPerso");
        tulis.getStyleClass().add("utama");
        tulis.disableProperty().bind(k.sibuk());
        tulis.setOnAction(e -> {
            Properties p = new Properties();
            isian.forEach((n, t) -> p.setProperty(n, t.getText().trim()));
            p.setProperty("kelamin", kelamin.getValue());
            GlobalPlatform.KunciKartu pabrik;
            try {
                Paspor.susunMrz(p);
                pabrik = k.kunciKartu();
            } catch (IllegalArgumentException | IOException x) {
                tampil(pesanPerso, x.getMessage(), true);
                return;
            }
            if (!k.setuju("Tulis ke kartu fisik?", "Paspor yang ada di kartu ini akan dihapus. Kalau kartu masih memakai kunci "
                    + "pabrik, kuncinya diganti permanen dengan kunci dari kunci induk PC ini. Kalau kunci induk hilang, "
                    + "kartu tidak bisa dikelola lagi.")) {
                return;
            }
            byte[] f1 = foto;
            k.jalankan("Perso", ch -> {
                Paspor.perso(ch, p, f1, cap, data, induk, pabrik, s -> kabar(pesanPerso, s));
                return true;
            }, x -> {
                tampil(pesanPerso, "Perso selesai. Paspor siap dibaca.", false);
                k.kenali();
            },
                    x -> tampil(pesanPerso, x.getMessage(), true));
        });
        HBox aksi = new HBox(16, tulis, pesanPerso);
        aksi.setAlignment(Pos.CENTER_LEFT);
        VBox v = new VBox(18, g, barisFoto, k.barisKunci(), aksi);
        v.getStyleClass().add("isi");
        return v;
    }

    private Node pilihPenerbit() {
        Label l1 = new Label("Baru pertama kali memakai aplikasi ini? Tekan ini. Kuncinya hanya berlaku di komputer dan akun Windows ini.");
        Label l2 = new Label("Sudah punya folder emrtd? Pilih foldernya, misalnya C:\\repo\\applet\\emrtd. Kuncinya tidak disalin.");
        l1.setWrapText(true);
        l2.setWrapText(true);
        Button buat = new Button("Buat kunci latihan");
        buat.setId("buatKunci");
        buat.getStyleClass().add("utama");
        buat.setOnAction(e -> k.buatKunci());
        Button b = new Button("Pilih folder emrtd...");
        b.setId("pilihRepo");
        b.setOnAction(e -> k.pilihRepo());
        return new VBox(24, new VBox(8, buat, l1), new VBox(8, b, l2));
    }

    // ------------------------------------------------------------------- UMUM

    private File pilih(String nama, String... pola) {
        FileChooser c = new FileChooser();
        c.getExtensionFilters().add(new FileChooser.ExtensionFilter(nama, pola));
        return c.showOpenDialog(k.jendela());
    }

    private static TextField teks(String id, String isi, int kolom) {
        TextField t = new TextField(isi.trim());
        t.setId(id);
        t.setPrefColumnCount(kolom + 2);
        return t;
    }

    private static VBox kolom(String nama, Node isi) {
        Label l = new Label(nama);
        l.setLabelFor(isi);
        l.getStyleClass().add("redup");
        return new VBox(4, l, isi);
    }

    private static ScrollPane gulung(Node n) {
        ScrollPane s = new ScrollPane(n);
        s.setFitToWidth(true);
        return s;
    }

    private static Label pesan(String id) {
        Label l = new Label();
        l.setId(id);
        l.setWrapText(true);
        HBox.setHgrow(l, Priority.ALWAYS);
        return l;
    }

    private static void kabar(Label l, String s) {
        Platform.runLater(() -> tampil(l, s + "...", false));
    }

    private static void tampil(Label l, String s, boolean galat) {
        l.setText(s);
        l.getStyleClass().remove("gagal");
        if (galat) {
            l.getStyleClass().add("gagal");
        }
    }
}
