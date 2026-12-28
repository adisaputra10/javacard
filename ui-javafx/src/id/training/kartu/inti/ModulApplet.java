package id.training.kartu.inti;

import javafx.scene.Node;

/**
 * Satu applet di aplikasi ini. Modul baru didaftarkan di
 * META-INF/services/id.training.kartu.inti.ModulApplet; kode inti dan jendela utama tidak perlu diubah.
 */
public interface ModulApplet {
    String nama();

    /** AID untuk mengenali applet di kartu, atau null kalau modul tidak terikat satu applet. */
    byte[] aid();

    /** AID paket yang diisi modul ini, atau null. Memasang CAP dengan paket sama menghapus isinya, jadi ditanyakan dulu. */
    default byte[] paket() {
        return null;
    }

    /** Dipanggil sekali, saat jendela dibuat. */
    Node layar(Konteks k);
}
