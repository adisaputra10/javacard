package id.training.kartu.aplikasi;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import javax.smartcardio.CommandAPDU;

import id.training.kartu.inti.GlobalPlatform;
import id.training.kartu.inti.Konteks;
import id.training.kartu.inti.Kunci;
import id.training.kartu.inti.ModulApplet;
import id.training.kartu.inti.Pembaca;
import id.training.kartu.inti.Penerbit;
import id.training.kartu.inti.Rak;
import id.training.kartu.inti.Repo;
import id.training.kartu.inti.Simulator;
import id.training.kartu.modul.dinamis.AppletDinamis;
import javafx.animation.Animation;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.value.ObservableBooleanValue;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SeparatorMenuItem;
import javafx.scene.control.TextArea;
import javafx.scene.control.TitledPane;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/** Jendela utama: pilih pembaca, pilih applet, dan log APDU. Isi layar berasal dari modul. */
public final class Utama extends Application implements Konteks {
    /** Pembeda dari versi Rust yang tampilannya serupa. Nomornya hanya ada di aplikasi yang dibuat jpackage. */
    private static final String VERSI = "Versi JavaFX " + System.getProperty("jpackage.app-version", "(pengembangan)");
    private static final int LOG_MAKS = 200_000;

    private final ExecutorService pekerja = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "kartu");
        t.setDaemon(true);
        return t;
    });
    private final SimpleBooleanProperty sibuk = new SimpleBooleanProperty();
    private final ComboBox<Pembaca> pembaca = new ComboBox<>();
    private final TextArea log = new TextArea();
    private final Label status = new Label();
    private final BorderPane tengah = new BorderPane();
    private final VBox menu = new VBox(6);
    private final ToggleGroup grup = new ToggleGroup();
    private final Map<ModulApplet, Entri> entri = new LinkedHashMap<>();
    private final ObjectProperty<Path> berkasKunci = new SimpleObjectProperty<>();
    private final SimpleBooleanProperty adaRepo = new SimpleBooleanProperty();
    private Kunci induk;
    private Stage jendela;
    private List<String> terakhir = List.of();
    private Simulator diinginkan;
    private boolean memantau;
    private boolean mengatur;

    private record Entri(ToggleButton tombol, Label tanda, ObjectProperty<Node> layar) {
    }

    @Override
    public void start(Stage s) {
        jendela = s;
        s.setUserData(this);
        List<String> galat = new ArrayList<>();
        try {
            bukaInduk();
        } catch (IOException e) {
            galat.add(e.getMessage());
        }
        menu.getStyleClass().add("menu");
        Label versi = new Label(VERSI);
        versi.setId("versi");
        versi.getStyleClass().add("versi");
        menu.getChildren().add(versi);
        Button tambah = new Button("Tambah applet...");
        tambah.setId("tambah");
        tambah.setMaxWidth(Double.MAX_VALUE);
        tambah.disableProperty().bind(sibuk);
        tambah.setOnAction(e -> {
            FileChooser c = new FileChooser();
            c.getExtensionFilters().add(new FileChooser.ExtensionFilter("Applet Java Card", "*.cap"));
            File f = c.showOpenDialog(jendela);
            if (f != null) {
                tambah(f.toPath());
            }
        });
        menu.getChildren().add(tambah);
        ServiceLoader.load(ModulApplet.class).forEach(m -> pasang(m).fire());
        for (Rak.Isi i : Rak.semua(galat)) {
            pasang(new AppletDinamis(i));
        }
        galat.forEach(g -> catat("PERINGATAN " + g));
        entri.values().iterator().next().tombol.fire();

        pembaca.setId("pembaca");
        pembaca.setPromptText("Tidak ada pembaca kartu");
        pembaca.setPrefWidth(340);
        pembaca.disableProperty().bind(sibuk);
        pembaca.setOnAction(e -> {
            if (!mengatur) {
                kenali();
            }
        });
        Button segar = new Button("Segarkan");
        segar.disableProperty().bind(sibuk);
        segar.setOnAction(e -> segarkan());
        status.setId("status");
        Button cara = new Button("Cara pakai");
        cara.setId("caraPakai");
        cara.setOnAction(e -> panduan("Cara pakai", "/cara-pakai.txt"));
        HBox atas = new HBox(12, new Label("Pembaca"), pembaca, segar, menuSimulator(), cara, status);
        // Pesan status yang panjang tidak boleh memotong tulisan tombol; daftar pembaca yang mengalah.
        for (Node n : atas.getChildren()) {
            if (n != pembaca && n != status) {
                ((Region) n).setMinWidth(Region.USE_PREF_SIZE);
            }
        }
        pembaca.setMinWidth(180);
        status.setMinWidth(Region.USE_PREF_SIZE);
        atas.getStyleClass().add("atas");

        log.setId("log");
        log.setEditable(false);
        log.getStyleClass().add("mono");
        log.setPrefRowCount(9);
        Button hapus = new Button("Bersihkan log");
        hapus.setOnAction(e -> log.clear());
        TitledPane bawah = new TitledPane("Log APDU", new VBox(6, log, hapus));
        bawah.setExpanded(false);
        VBox.setVgrow(tengah, Priority.ALWAYS);

        BorderPane akar = new BorderPane(tengah, atas, null, bawah, menu);
        Scene sc = new Scene(akar, 980, 760);
        sc.getStylesheets().add(Utama.class.getResource("/gaya.css").toExternalForm());
        s.setTitle("Kartu dan applet - " + VERSI);
        s.setScene(sc);
        s.setMinWidth(820);
        s.setMinHeight(560);
        s.show();

        String oracle = System.getProperty("oracle.port");
        if (oracle != null) {
            try {
                Pembaca.pakaiOracle("localhost", Integer.parseInt(oracle), null);
            } catch (Exception e) {
                catat("Simulator Oracle tidak bisa dipakai: " + e);
            }
        }
        segarkan();
        Timeline t = new Timeline(new KeyFrame(Duration.seconds(1.5), e -> pantau()));
        t.setCycleCount(Animation.INDEFINITE);
        t.play();
    }

    private void bukaInduk() throws IOException {
        adaRepo.set(Repo.folder() != null);
        Path f = Penerbit.folder();
        induk = System.getenv("EMRTD_MASTER") != null ? Kunci.fromEnv() : f != null ? Penerbit.buka(f) : null;
    }

    private MenuButton menuSimulator() {
        MenuButton m = new MenuButton("Simulator");
        m.setId("simulator");
        m.disableProperty().bind(sibuk);
        // Isi disusun saat dibuka supaya selalu sesuai dengan yang sedang jalan.
        m.setOnShowing(e -> {
            m.getItems().clear();
            for (Simulator s : Simulator.values()) {
                MenuItem i = new MenuItem((s.nyala() ? "Matikan" : "Nyalakan") + " simulator " + s.nama());
                i.setOnAction(x -> {
                    if (s.nyala()) {
                        matikan(s);
                    } else {
                        nyalakan(s);
                    }
                });
                m.getItems().add(i);
            }
            MenuItem cara = new MenuItem("Cara memasang simulator...");
            cara.setOnAction(x -> panduan("Cara memasang simulator", "/pasang-simulator.txt"));
            m.getItems().addAll(new SeparatorMenuItem(), cara);
        });
        m.getItems().add(new MenuItem("...")); // tanpa isi awal, menu tidak mau terbuka
        return m;
    }

    /** Panduan di jendela sendiri supaya bisa dibaca sambil bekerja. */
    public void panduan(String judul, String berkas) {
        String teks;
        try (InputStream in = Utama.class.getResourceAsStream(berkas)) {
            teks = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            teks = "Panduan tidak terbaca: " + e.getMessage();
        }
        TextArea t = new TextArea(teks);
        t.setId("panduan");
        t.setEditable(false);
        t.setWrapText(true);
        Stage s = new Stage();
        s.initOwner(jendela);
        s.setTitle(judul);
        Scene sc = new Scene(new BorderPane(t), 760, 640);
        sc.getStylesheets().addAll(jendela.getScene().getStylesheets());
        s.setScene(sc);
        s.show();
        t.positionCaret(0);
    }

    /** Menyalakan simulator lalu berpindah ke pembacanya begitu kartunya muncul. */
    public void nyalakan(Simulator s) {
        if (s.perluRepo() && !pilihRepo()) {
            return;
        }
        status.setText("Menyalakan simulator " + s.nama() + "...");
        latar(() -> {
            s.nyalakan();
            return true;
        }, x -> {
            diinginkan = s;
            status.setText("Menunggu simulator " + s.nama() + "...");
            segarkan();
        }, e -> {
            s.matikan();
            status.setText("Simulator gagal dinyalakan");
            galat("Simulator " + s.nama() + " tidak bisa dinyalakan", e.getMessage() + "\n\nLihat menu Simulator > Cara memasang simulator.");
        });
    }

    public void matikan(Simulator s) {
        latar(() -> {
            s.matikan();
            Thread.sleep(500);
            return true;
        }, x -> segarkan(), e -> status.setText(e.getMessage()));
    }

    @Override
    public boolean pilihRepo() {
        DirectoryChooser c = new DirectoryChooser();
        c.setTitle("Pilih folder emrtd, misalnya C:\\repo\\applet\\emrtd");
        File f = c.showDialog(jendela);
        return f != null && pakaiRepo(f.toPath());
    }

    public boolean pakaiRepo(Path f) {
        return pakaiPenerbit(() -> Repo.pilih(f), "Folder itu tidak bisa dipakai");
    }

    @Override
    public boolean buatKunci() {
        return pakaiPenerbit(Penerbit::buat, "Kunci latihan tidak bisa dibuat");
    }

    private interface Siapkan {
        void jalan() throws IOException;
    }

    /** Langsung berlaku tanpa membuka ulang aplikasi. */
    private boolean pakaiPenerbit(Siapkan s, String judulGalat) {
        try {
            s.jalan();
            bukaInduk();
        } catch (IOException e) {
            galat(judulGalat, e.getMessage());
            return false;
        }
        entri.forEach((m, e) -> {
            if (!(m instanceof AppletDinamis)) {
                e.layar.set(m.layar(this));
                if (e.tombol.isSelected()) {
                    tengah.setCenter(e.layar.get());
                }
            }
        });
        return true;
    }

    private void galat(String judul, String pesan) {
        Alert a = new Alert(Alert.AlertType.ERROR, pesan);
        a.setHeaderText(judul);
        a.initOwner(jendela);
        a.show();
    }

    private ToggleButton pasang(ModulApplet m) {
        ObjectProperty<Node> layar = new SimpleObjectProperty<>(m.layar(this));
        Label t = new Label();
        t.getStyleClass().add("redup");
        ToggleButton b = new ToggleButton(m.nama());
        b.setId("menu-" + m.getClass().getSimpleName());
        b.setToggleGroup(grup);
        b.setMaxWidth(Double.MAX_VALUE);
        b.setOnAction(e -> {
            b.setSelected(true);
            b.setText(m.nama());
            tengah.setCenter(layar.get());
        });
        entri.put(m, new Entri(b, t, layar));
        // Tombol tambah selalu paling bawah.
        menu.getChildren().addAll(menu.getChildren().size() - 1, List.of(b, t));
        return b;
    }

    /** Memasukkan CAP ke rak lalu langsung menampilkannya, tanpa menjalankan ulang aplikasi. */
    public void tambah(Path cap) {
        try {
            Rak.Isi i = Rak.tambah(cap);
            entri.keySet().stream().filter(m -> m instanceof AppletDinamis d && d.folder().equals(i.folder())).toList()
                    .forEach(this::lepas);
            pasang(new AppletDinamis(i)).fire();
            status.setText(i.nama() + " ditambahkan");
            kenali();
        } catch (IOException | IllegalArgumentException e) {
            galat("Applet tidak bisa ditambahkan", e.getMessage());
        }
    }

    @Override
    public void lepas(ModulApplet m) {
        Entri e = entri.remove(m);
        menu.getChildren().removeAll(e.tombol, e.tanda);
        entri.values().iterator().next().tombol.fire();
    }

    /** Keadaan satu pembaca saat diperiksa. */
    private record Keadaan(Pembaca pembaca, boolean kartu) {
        String kunci() {
            return pembaca.nama() + kartu;
        }
    }

    private static List<Keadaan> periksa() {
        return Pembaca.semua().stream().map(p -> new Keadaan(p, p.adaKartu())).toList();
    }

    private void segarkan() {
        latar(Utama::periksa, this::terapkan, e -> status.setText(e.getMessage()));
    }

    /** Dipanggil berkala: reader atau simulator yang baru muncul langsung dipakai tanpa menekan Segarkan. */
    private void pantau() {
        if (sibuk.get() || memantau) {
            return;
        }
        memantau = true;
        pekerja.execute(() -> {
            List<Keadaan> k = periksa();
            Platform.runLater(() -> {
                memantau = false;
                if (!sibuk.get() && !k.stream().map(Keadaan::kunci).toList().equals(terakhir)) {
                    terapkan(k);
                }
            });
        });
    }

    private void terapkan(List<Keadaan> k) {
        terakhir = k.stream().map(Keadaan::kunci).toList();
        Pembaca lama = pembaca.getValue();
        Keadaan pilih = k.stream().filter(x -> lama != null && x.pembaca.nama().equals(lama.nama())).findFirst().orElse(null);
        // Pilihan lama dipertahankan, kecuali kartunya tidak ada sedangkan pembaca lain berisi kartu.
        if (pilih == null || !pilih.kartu) {
            Keadaan p = pilih;
            pilih = k.stream().filter(Keadaan::kartu).findFirst().orElse(p != null ? p : k.isEmpty() ? null : k.get(0));
        }
        // Simulator yang baru dinyalakan pengguna didahulukan, sekali saja.
        if (diinginkan != null) {
            Keadaan baru = k.stream().filter(x -> x.kartu && milik(diinginkan, x.pembaca)).findFirst().orElse(null);
            if (baru != null) {
                pilih = baru;
                diinginkan = null;
            }
        }
        mengatur = true;
        pembaca.getItems().setAll(k.stream().map(Keadaan::pembaca).toList());
        pembaca.setValue(pilih == null ? null : pilih.pembaca);
        mengatur = false;
        if (pilih != null && pilih.kartu) {
            kenali();
        } else {
            entri.values().forEach(e -> e.tanda.setText(""));
            status.setText(pilih == null ? "Pasang reader atau nyalakan Simulator" : pilih.pembaca.simulator()
                    ? "Menunggu kartu: nyalakan Simulator" : "Menunggu kartu: tempelkan kartu");
        }
    }

    private static boolean milik(Simulator s, Pembaca p) {
        return p.simulator() && p.nama().startsWith("Infineon") == (s == Simulator.INFINEON);
    }

    /** Mencoba SELECT AID setiap modul untuk menandai applet yang ada di kartu. */
    @Override
    public void kenali() {
        Pembaca p = pembaca.getValue();
        if (p == null || sibuk.get()) {
            return;
        }
        Map<ModulApplet, byte[]> aid = new LinkedHashMap<>();
        entri.keySet().stream().filter(m -> m.aid() != null).forEach(m -> aid.put(m, m.aid()));
        jalankan("Kenali kartu", ch -> {
            Map<ModulApplet, Boolean> ada = new HashMap<>();
            for (Map.Entry<ModulApplet, byte[]> m : aid.entrySet()) {
                ada.put(m.getKey(), ch.transmit(new CommandAPDU(0x00, 0xA4, 0x04, 0x0C, m.getValue())).getSW() == 0x9000);
            }
            return ada;
        }, ada -> entri.forEach((m, e) -> e.tanda.setText(!ada.containsKey(m) ? "" : ada.get(m) ? "Terpasang di kartu" : "Belum terpasang")),
                x -> entri.values().forEach(e -> e.tanda.setText("")));
    }

    // ---------------------------------------------------------------- KONTEKS

    @Override
    public <T> void jalankan(String nama, Pembaca.Kerja<T> kerja, Consumer<T> berhasil, Consumer<Exception> gagal) {
        Pembaca p = pembaca.getValue();
        if (p == null) {
            gagal.accept(new IllegalStateException("Pilih pembaca kartu dulu"));
            return;
        }
        status.setText(nama + "...");
        catat("--- " + nama + " | " + p.nama());
        latar(() -> p.pakai(this::catat, kerja), h -> {
            status.setText("Siap");
            berhasil.accept(h);
        }, e -> {
            status.setText(nama + " gagal");
            catat("GAGAL " + e);
            gagal.accept(e);
        });
    }

    private interface Tugas<T> {
        T jalan() throws Exception;
    }

    private <T> void latar(Tugas<T> t, Consumer<T> berhasil, Consumer<Exception> gagal) {
        sibuk.set(true);
        pekerja.execute(() -> {
            T h;
            try {
                h = t.jalan();
            } catch (Exception | LinkageError e) {
                Exception x = e instanceof Exception y ? y : new IllegalStateException(e.toString(), e);
                Exception pesan = x.getMessage() == null ? new IllegalStateException(x.toString(), x) : x;
                Platform.runLater(() -> {
                    sibuk.set(false);
                    gagal.accept(pesan);
                });
                return;
            }
            Platform.runLater(() -> {
                sibuk.set(false);
                berhasil.accept(h);
            });
        });
    }

    private void catat(String s) {
        Platform.runLater(() -> {
            if (log.getLength() > LOG_MAKS) {
                log.deleteText(0, LOG_MAKS / 2);
            }
            log.appendText(s + "\n");
        });
    }

    @Override
    public Pembaca pembaca() {
        return pembaca.getValue();
    }

    @Override
    public String pemilikPaket(byte[] paket) {
        return entri.keySet().stream().filter(m -> Arrays.equals(paket, m.paket())).map(ModulApplet::nama).findFirst().orElse(null);
    }

    @Override
    public Kunci induk() {
        return induk;
    }

    @Override
    public GlobalPlatform.KunciKartu kunciKartu() throws IOException {
        Path f = berkasKunci.get();
        Pembaca r = pembaca.getValue();
        // Kunci kartu fisik tidak pernah ditebak: percobaan yang salah bisa memblokir kartu.
        if (f == null && r != null && r.simulator()) {
            f = Repo.berkas(r.nama().startsWith("Infineon") ? "cli-test/infineon.properties" : "cli-test/client.config.properties");
        }
        return f == null ? null : GlobalPlatform.KunciKartu.dari(f);
    }

    @Override
    public Node barisKunci() {
        Label nama = new Label();
        nama.textProperty().bind(Bindings.createStringBinding(() -> berkasKunci.get() == null
                ? !adaRepo.get() ? "Simulator: pilih folder emrtd. Kartu fisik: pilih berkas kunci dari penjual kartu."
                        : "Tidak perlu untuk simulator. Untuk kartu fisik, pilih berkas kunci dari penjual kartu." : berkasKunci.get().getFileName().toString(), berkasKunci, adaRepo));
        Button b = new Button("Pilih kunci kartu...");
        b.setOnAction(e -> {
            FileChooser c = new FileChooser();
            c.getExtensionFilters().add(new FileChooser.ExtensionFilter("Kunci kartu", "*.properties"));
            File f = c.showOpenDialog(jendela);
            if (f != null) {
                berkasKunci.set(f.toPath());
            }
        });
        Button repo = new Button("Pilih folder emrtd...");
        repo.getStyleClass().add("pilih-emrtd");
        repo.setOnAction(e -> pilihRepo());
        repo.visibleProperty().bind(adaRepo.not());
        repo.managedProperty().bind(repo.visibleProperty());
        HBox h = new HBox(12, b, repo, nama);
        h.setAlignment(Pos.CENTER_LEFT);
        return h;
    }

    @Override
    public boolean setuju(String judul, String akibat) {
        Pembaca r = pembaca.getValue();
        if (r == null || r.simulator()) {
            return true; // tanpa pembaca, jalankan() yang menolak
        }
        ButtonType ya = new ButtonType("Lanjutkan", ButtonBar.ButtonData.OK_DONE);
        Alert a = new Alert(Alert.AlertType.WARNING, "Pembaca: " + r.nama() + "\n\n" + akibat, ButtonType.CANCEL, ya);
        a.setHeaderText(judul);
        a.initOwner(jendela);
        return a.showAndWait().filter(b -> b == ya).isPresent();
    }

    @Override
    public ObservableBooleanValue sibuk() {
        return sibuk;
    }

    @Override
    public Window jendela() {
        return jendela;
    }

    public static void main(String[] args) {
        launch(args);
    }
}
