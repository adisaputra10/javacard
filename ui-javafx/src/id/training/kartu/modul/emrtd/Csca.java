package id.training.kartu.modul.emrtd;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import id.training.kartu.inti.Kripto;
import id.training.kartu.inti.Rak;

/**
 * Sertifikat negara penerbit (CSCA) yang dipercaya: milik penerbit di PC ini, ditambah yang dipilih pengguna.
 * Isinya publik. Paspor hanya diterima kalau penandatangannya berasal dari salah satunya.
 */
final class Csca {
    private Csca() {
    }

    private static Path folder() {
        return Rak.dasar().resolve("csca");
    }

    static List<X509Certificate> semua(Path data) throws Exception {
        List<X509Certificate> out = new ArrayList<>();
        Path milik = data.resolve("pki/csca.cer");
        if (Files.exists(milik)) {
            out.add(Dokumen.x509(Files.readAllBytes(milik)));
        }
        out.addAll(tambahan());
        return out;
    }

    static List<X509Certificate> tambahan() throws Exception {
        List<X509Certificate> out = new ArrayList<>();
        for (Path f : berkas()) {
            out.add(Dokumen.x509(Files.readAllBytes(f)));
        }
        return out;
    }

    private static List<Path> berkas() throws IOException {
        if (!Files.isDirectory(folder())) {
            return List.of();
        }
        try (Stream<Path> s = Files.list(folder())) {
            return s.filter(f -> f.toString().endsWith(".cer")).sorted().toList();
        }
    }

    /** Berkas .cer atau .crt, DER maupun PEM. Hanya sertifikat CA yang diterima. */
    static X509Certificate tambah(Path f) throws Exception {
        X509Certificate c;
        try {
            c = Dokumen.x509(Files.readAllBytes(f));
        } catch (CertificateException e) {
            throw new IllegalArgumentException("Bukan berkas sertifikat: " + f.getFileName());
        }
        if (c.getBasicConstraints() < 0) {
            throw new IllegalArgumentException("Bukan sertifikat CSCA (penerbit), melainkan milik " + nama(c));
        }
        simpan(c);
        return c;
    }

    static void simpan(X509Certificate c) throws Exception {
        Files.createDirectories(folder());
        Files.write(folder().resolve(Kripto.hex(Dokumen.sha256(c.getEncoded())).substring(0, 16) + ".cer"), c.getEncoded());
    }

    static void hapusTambahan() throws IOException {
        for (Path f : berkas()) {
            Files.delete(f);
        }
    }

    static String nama(X509Certificate c) {
        return c.getSubjectX500Principal().getName();
    }
}
