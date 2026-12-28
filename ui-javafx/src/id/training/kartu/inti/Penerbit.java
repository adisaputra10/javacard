package id.training.kartu.inti;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;

/**
 * Folder data penerbit (emrtd/data) di PC ini. Yang diingat hanya letaknya: kunci tidak disalin, dan kunci induknya
 * tetap terbungkus DPAPI sehingga hanya akun Windows pembuatnya yang bisa membukanya.
 */
public final class Penerbit {
    private Penerbit() {
    }

    private static Path catatan() {
        return Rak.dasar().resolve("penerbit.txt");
    }

    /** Folder yang pernah dipilih, atau null. */
    public static Path folder() {
        try {
            Path f = Path.of(Files.readString(catatan()).strip());
            return Files.exists(induk(f)) ? f : null;
        } catch (IOException | java.nio.file.InvalidPathException e) {
            return null;
        }
    }

    private static Path induk(Path data) {
        return data.resolve("kunci").resolve("induk.dpapi");
    }

    /** Memeriksa bahwa kunci induknya bisa dibuka, lalu mengingat foldernya. */
    public static void pilih(Path data) throws IOException {
        if (!Files.exists(induk(data))) {
            throw new IOException("kunci\\induk.dpapi tidak ada di folder itu. Pilih folder data di dalam emrtd.");
        }
        buka(data);
        Files.createDirectories(Rak.dasar());
        Files.writeString(catatan(), data.toAbsolutePath().toString());
    }

    public static Kunci buka(Path data) throws IOException {
        String s = dpapi("[Convert]::ToBase64String([Security.Cryptography.ProtectedData]::Unprotect("
                + "[IO.File]::ReadAllBytes($env:KARTU_INDUK), $null, 'CurrentUser'))", data);
        if (s.isEmpty()) {
            throw new IOException("Kunci induk tidak bisa dibuka. Hanya akun Windows yang membuatnya, di PC yang sama, yang bisa.");
        }
        return new Kunci(Base64.getDecoder().decode(s));
    }

    /**
     * Membuat kunci induk latihan baru untuk PC ini, dibungkus DPAPI. PKI-nya dibuat saat perso pertama.
     * Kunci dibuat di dalam PowerShell sehingga nilai polosnya tidak pernah ditulis ke disk. Yang sudah ada tidak ditimpa.
     */
    public static void buat() throws IOException {
        Path data = Rak.dasar().resolve("data");
        if (!Files.exists(induk(data))) {
            Files.createDirectories(induk(data).getParent());
            String s = dpapi("$b = New-Object byte[] 32; [Security.Cryptography.RandomNumberGenerator]::Create().GetBytes($b); "
                    + "[IO.File]::WriteAllBytes($env:KARTU_INDUK, [Security.Cryptography.ProtectedData]::Protect($b, $null, 'CurrentUser')); 'OK'", data);
            if (!s.equals("OK")) {
                throw new IOException("Kunci latihan tidak bisa dibuat di komputer ini");
            }
        }
        pilih(data);
    }

    private static String dpapi(String perintah, Path data) throws IOException {
        ProcessBuilder b = new ProcessBuilder(System.getenv("SystemRoot") + "\\System32\\WindowsPowerShell\\v1.0\\powershell.exe",
                "-NoProfile", "-NonInteractive", "-Command",
                "$ErrorActionPreference = 'Stop'; Add-Type -AssemblyName System.Security; " + perintah);
        b.environment().put("KARTU_INDUK", induk(data).toAbsolutePath().toString());
        b.redirectError(ProcessBuilder.Redirect.DISCARD);
        Process p = b.start();
        p.getOutputStream().close();
        try {
            String s = new String(p.getInputStream().readAllBytes(), StandardCharsets.US_ASCII).strip();
            return p.waitFor() == 0 ? s : "";
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Dibatalkan");
        }
    }
}
