package id.training.kartu.inti;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Applet yang dimasukkan pengguna. Satu folder per paket: applet.cap dan layar.txt.
 * Formatnya sama dengan versi Rust, dan keduanya memakai folder yang sama.
 */
public final class Rak {
    /** Satu applet di rak. */
    public record Isi(Path folder, BerkasCap cap, String layar) {
        public String nama() {
            Map<String, String> u = new LinkedHashMap<>();
            Perintah.urai(layar, u);
            String n = u.getOrDefault("nama", "");
            return n.isEmpty() ? Kripto.hex(cap.paket()) : n;
        }

        public void simpanLayar(String teks) throws IOException {
            Files.writeString(folder.resolve("layar.txt"), teks);
        }

        /** Hanya dua berkas milik rak yang dihapus. */
        public void hapus() throws IOException {
            Files.deleteIfExists(folder.resolve("layar.txt"));
            Files.deleteIfExists(folder.resolve("applet.cap"));
            Files.deleteIfExists(folder);
        }
    }

    private Rak() {
    }

    private static Path folder() {
        String f = System.getProperty("kartu.rak");
        if (f != null) {
            return Path.of(f);
        }
        return dasar().resolve("applet");
    }

    /** Folder data aplikasi milik pengguna. */
    public static Path dasar() {
        String f = System.getProperty("kartu.dasar");
        if (f != null) {
            return Path.of(f);
        }
        String rumah = System.getProperty("user.home");
        String os = System.getProperty("os.name").toLowerCase();
        if (os.contains("win")) {
            String a = System.getenv("APPDATA");
            return Path.of(a != null ? a : rumah, "KartuApplet");
        }
        return os.contains("mac") ? Path.of(rumah, "Library", "Application Support", "KartuApplet")
                : Path.of(rumah, ".local", "share", "KartuApplet");
    }

    /** Applet yang rusak dilewati dan dilaporkan lewat galat. */
    public static List<Isi> semua(List<String> galat) {
        List<Isi> out = new ArrayList<>();
        if (!Files.isDirectory(folder())) {
            return out;
        }
        try (Stream<Path> s = Files.list(folder())) {
            for (Path f : s.sorted().toList()) {
                if (Files.exists(f.resolve("applet.cap"))) {
                    try {
                        out.add(buka(f));
                    } catch (IOException | IllegalArgumentException e) {
                        galat.add(f.getFileName() + ": " + e.getMessage());
                    }
                }
            }
        } catch (IOException e) {
            galat.add(e.getMessage());
        }
        return out;
    }

    private static Isi buka(Path f) throws IOException {
        Path l = f.resolve("layar.txt");
        Isi i = new Isi(f, BerkasCap.baca(f.resolve("applet.cap")), Files.exists(l) ? Files.readString(l) : "");
        i.nama();
        return i;
    }

    /**
     * Memasukkan CAP. Kalau di sebelahnya ada .txt bernama sama, itu dipakai sebagai layarnya.
     * CAP dengan AID paket yang sama diganti, layar lamanya dipertahankan.
     */
    public static Isi tambah(Path berkas) throws IOException {
        BerkasCap cap = BerkasCap.baca(berkas);
        String n = berkas.getFileName().toString().replaceFirst("\\.[^.]*$", "");
        Path teman = berkas.resolveSibling(n + ".txt");
        Path f = folder().resolve(Kripto.hex(cap.paket()));
        Path layar = f.resolve("layar.txt");
        String isi = Files.exists(teman) ? Files.readString(teman) : Files.exists(layar) ? Files.readString(layar)
                : "nama=" + n + "\n";
        Perintah.urai(isi, new LinkedHashMap<>());
        Files.createDirectories(f);
        cap.simpanRingkas(f.resolve("applet.cap"));
        Files.writeString(layar, isi);
        return buka(f);
    }
}
