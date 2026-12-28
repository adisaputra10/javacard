package id.training.kartu.inti;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * Letak folder emrtd di PC ini; yang dicatat adalah folder di atasnya. Dari sini aplikasi menemukan simulator Oracle, kunci simulator, dan kunci penerbit,
 * yang karena lisensi atau rahasia tidak ikut di dalam installer. Yang disimpan hanya letaknya.
 */
public final class Repo {
    private Repo() {
    }

    /** Folder repo, atau null kalau belum diketahui. */
    public static Path folder() {
        String s = System.getProperty("kartu.repo");
        if (s != null) {
            return Path.of(s);
        }
        try {
            Path f = Path.of(Files.readString(Rak.dasar().resolve("repo.txt")).strip());
            if (sah(f)) {
                return f;
            }
        } catch (IOException | java.nio.file.InvalidPathException e) {
            // belum pernah dipilih
        }
        Path data = Penerbit.folder();
        Path f = data == null ? null : data.resolve("../..").normalize();
        return f != null && sah(f) ? f : null;
    }

    private static boolean sah(Path f) {
        return Files.isDirectory(f.resolve("emrtd").resolve("data"));
    }

    /** Menerima folder emrtd (atau folder di atas maupun di dalamnya). Kunci penerbit ikut dikenali kalau ada. */
    public static void pilih(Path f) throws IOException {
        Path r = f.toAbsolutePath().normalize();
        while (r != null && !sah(r)) {
            r = r.getParent();
        }
        if (r == null) {
            throw new IOException("Bukan folder emrtd. Pilih misalnya C:\\repo\\applet\\emrtd.");
        }
        Files.createDirectories(Rak.dasar());
        Files.writeString(Rak.dasar().resolve("repo.txt"), r.toString());
        Path data = r.resolve("emrtd").resolve("data");
        if (Files.exists(data.resolve("kunci").resolve("induk.dpapi"))) {
            Penerbit.pilih(data);
        }
    }

    /** Berkas di dalam repo, atau null kalau tidak ada. */
    public static Path berkas(String nama) {
        Path f = folder() == null ? null : folder().resolve(nama);
        return f != null && Files.exists(f) ? f : null;
    }
}
