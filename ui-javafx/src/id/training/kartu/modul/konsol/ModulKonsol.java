package id.training.kartu.modul.konsol;

import java.util.ArrayList;
import java.util.List;

import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;

import id.training.kartu.inti.Konteks;
import id.training.kartu.inti.Kripto;
import id.training.kartu.inti.ModulApplet;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** Mengirim APDU mentah ke applet apa pun. Contoh modul paling sederhana. */
public final class ModulKonsol implements ModulApplet {
    @Override
    public String nama() {
        return "Konsol APDU";
    }

    @Override
    public byte[] aid() {
        return null;
    }

    @Override
    public Node layar(Konteks k) {
        Label petunjuk = new Label("Satu APDU per baris dalam heksadesimal. Semua baris dikirim dalam satu sambungan; "
                + "kartu di-reset setelahnya. Baris yang diawali # diabaikan.");
        petunjuk.setWrapText(true);
        petunjuk.getStyleClass().add("redup");
        TextArea masuk = new TextArea("# SELECT applet e-paspor\n00A4040007A0000002471001\n# Baca DG1 tanpa PACE: harus 6982\n00A4020C020101");
        masuk.setId("konsolMasuk");
        masuk.getStyleClass().add("mono");
        masuk.setPrefRowCount(8);
        TextArea keluar = new TextArea();
        keluar.setId("konsolKeluar");
        keluar.setEditable(false);
        keluar.getStyleClass().add("mono");
        VBox.setVgrow(keluar, Priority.ALWAYS);
        Button kirim = new Button("Kirim");
        kirim.setId("tombolKirim");
        kirim.getStyleClass().add("utama");
        kirim.disableProperty().bind(k.sibuk());
        kirim.setOnAction(e -> {
            List<CommandAPDU> daftar = new ArrayList<>();
            int no = 0;
            for (String b : masuk.getText().split("\n")) {
                no++;
                String s = b.replaceAll("\\s", "");
                if (s.isEmpty() || s.startsWith("#")) {
                    continue;
                }
                try {
                    daftar.add(new CommandAPDU(Kripto.hex(s)));
                } catch (IllegalArgumentException x) {
                    keluar.setText("Baris " + no + " bukan APDU yang sah: " + b);
                    return;
                }
            }
            keluar.clear();
            k.jalankan("Kirim APDU", ch -> {
                StringBuilder o = new StringBuilder();
                for (CommandAPDU c : daftar) {
                    ResponseAPDU r = ch.transmit(c);
                    o.append("> ").append(Kripto.hex(c.getBytes())).append("\n< ").append(Kripto.hex(r.getData()))
                            .append(r.getData().length > 0 ? " " : "").append(Kripto.sw(r.getSW())).append("\n\n");
                }
                return o.toString();
            }, keluar::setText, x -> keluar.setText(x.getMessage()));
        });
        VBox v = new VBox(12, petunjuk, masuk, kirim, keluar);
        v.getStyleClass().add("isi");
        return v;
    }
}
