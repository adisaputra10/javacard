package id.training.kartu.inti;

import java.io.IOException;
import java.util.function.Consumer;

import javafx.beans.value.ObservableBooleanValue;
import javafx.scene.Node;
import javafx.stage.Window;

/** Layanan jendela utama untuk modul. */
public interface Konteks {
    /**
     * Menjalankan pekerjaan kartu di luar thread UI. Hasil dan galat dikembalikan di thread UI.
     */
    <T> void jalankan(String nama, Pembaca.Kerja<T> kerja, Consumer<T> berhasil, Consumer<Exception> gagal);

    /** Memeriksa ulang applet yang ada di kartu; dipanggil modul setelah memasang atau menghapus applet. */
    void kenali();

    /** Pembaca yang dipilih, atau null. */
    Pembaca pembaca();

    /** Kunci dari berkas pilihan pengguna, atau kunci simulator yang dikenal. Null untuk kartu fisik tanpa pilihan. */
    GlobalPlatform.KunciKartu kunciKartu() throws IOException;

    /** Baris tombol untuk memilih berkas kunci kartu; pilihannya berlaku untuk semua modul. */
    Node barisKunci();

    /** Meminta persetujuan sebelum mengubah kartu fisik. Selalu benar untuk simulator. */
    boolean setuju(String judul, String akibat);

    /** Nama modul bawaan yang mengisi paket ini, atau null. */
    String pemilikPaket(byte[] paket);

    /** Meminta folder emrtd, lalu memakai kunci dan simulator di dalamnya. Benar kalau berhasil. */
    boolean pilihRepo();

    /** Membuat kunci penerbit latihan untuk PC ini. Benar kalau berhasil. */
    boolean buatKunci();

    /** Kunci induk penerbit, atau null kalau PC ini bukan penerbit. */
    Kunci induk();

    /** Menghapus modul dari menu. */
    void lepas(ModulApplet m);

    /** Benar selama ada pekerjaan kartu, untuk mematikan tombol. */
    ObservableBooleanValue sibuk();

    Window jendela();
}
