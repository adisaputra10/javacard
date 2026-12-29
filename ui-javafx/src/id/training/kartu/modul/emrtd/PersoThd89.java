package id.training.kartu.modul.emrtd;

import java.io.IOException;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.function.Consumer;

import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;

import id.training.kartu.inti.BerkasCap;
import id.training.kartu.inti.Der;
import id.training.kartu.inti.GlobalPlatform;
import id.training.kartu.inti.Kunci;
import id.training.kartu.inti.Rak;
import id.training.kartu.inti.Repo;

/**
 * Perso applet e-paspor THD89 dengan pustaka bawaannya. CAP dan pustakanya tidak ikut di aplikasi ini: keduanya diambil dari
 * folder emrtd_applet yang dipilih pengguna, lewat API yang dijelaskan di API.md folder itu.
 */
final class PersoThd89 {
    private static final String CAP = "dist/id/emrtd/javacard/emrtd.cap";
    private static final String JAR = "perso-java/emrtd-perso.jar";
    private static final String CVCA = "test_data/cvca_selfsigned.cvcert";
    private static final String TANDA_TANGAN = "test_data/signature.jpg";
    private static final String P = "id.emrtd.perso.";

    private PersoThd89() {
    }

    // ----------------------------------------------------------------- FOLDER

    private static Path catatan() {
        return Rak.dasar().resolve("thd89.txt");
    }

    private static boolean sah(Path f) {
        return List.of(CAP, JAR, CVCA).stream().allMatch(n -> Files.isRegularFile(f.resolve(n)));
    }

    /** Folder yang pernah dipilih, atau emrtd_applet di sebelah folder emrtd; null kalau tidak ada. */
    static Path folder() {
        try {
            Path f = Path.of(Files.readString(catatan()).strip());
            if (sah(f)) {
                return f;
            }
        } catch (IOException | java.nio.file.InvalidPathException e) {
            // belum pernah dipilih
        }
        Path f = Repo.folder() == null ? null : Repo.folder().resolve("emrtd_applet");
        return f != null && sah(f) ? f : null;
    }

    static void pilih(Path f) throws IOException {
        if (!sah(f)) {
            throw new IOException("Bukan folder emrtd_applet. Di dalamnya harus ada " + CAP + ", " + JAR + ", dan " + CVCA + ".");
        }
        Files.createDirectories(Rak.dasar());
        Files.writeString(catatan(), f.toAbsolutePath().toString());
    }

    // ------------------------------------------------------------------ PERSO

    /** Mengembalikan sertifikat CSCA yang menandatangani paspor ini. */
    static X509Certificate perso(CardChannel ch, Properties isian, byte[] foto, Path folder, Kunci induk,
            GlobalPlatform.KunciKartu kunci, Consumer<String> info) throws Exception {
        String mrz = Dokumen.mrz(isian);
        byte[] jpeg = foto == null ? Dokumen.silhouette() : foto;
        BerkasCap cap = BerkasCap.baca(folder.resolve(CAP));
        // Dua kunci transport acak sekali pakai: dipasang, diganti, lalu tidak berguna lagi setelah kartu terkunci.
        byte[] awal = new byte[16];
        byte[] ganti = new byte[16];
        new SecureRandom().nextBytes(awal);
        new SecureRandom().nextBytes(ganti);

        info.accept("Buka kartu");
        GlobalPlatform gp = GlobalPlatform.buka(ch, induk, kunci);
        info.accept("Hapus paspor lama");
        gp.hapus(Paspor.PAKET); // AID aplikasinya sama, jadi tidak bisa berdampingan
        gp.hapus(cap.paket());
        info.accept("Muat applet");
        gp.muat(cap);
        gp.pasang(cap.paket(), cap.kelas().get(0), Paspor.AID, true, awal);

        try (URLClassLoader l = new URLClassLoader(new URL[] {folder.resolve(JAR).toUri().toURL()},
                PersoThd89.class.getClassLoader())) {
            return isi(ch, new Pustaka(l), mrz, jpeg, folder, awal, ganti, info);
        } catch (ClassNotFoundException | NoSuchMethodException | NoSuchFieldException | LinkageError e) {
            throw new IOException("Versi emrtd-perso.jar ini tidak cocok dengan aplikasi: " + e);
        }
    }

    private static X509Certificate isi(CardChannel ch, Pustaka u, String mrz, byte[] jpeg, Path folder, byte[] awal, byte[] ganti,
            Consumer<String> info) throws Exception {
        Object kurva = u.nilai("eac.PACE", "EC_BRAINPOOL_P256");
        int param = (int) u.nilai("dps.Lds", "PARAM_ID_BRAINPOOL");
        Object p = u.kelas("SecurePersonalizer").getConstructor(int.class).newInstance(0);
        // Pustakanya mencari reader PC/SC sendiri; di sini ia memakai sambungan aplikasi supaya simulator Oracle dan log ikut jalan.
        Object sambungan = Pustaka.isi(p, "connection");
        Pustaka.atur(sambungan, "card", ch.getCard());
        Pustaka.atur(sambungan, "channel", ch);

        info.accept("Ganti kunci transport");
        u.panggil(p, "select");
        u.panggil(p, "openSecureSession", awal, null, kurva);
        u.panggil(p, "rotateTransportKey", (Object) ganti);
        u.panggil(p, "select");
        u.panggil(p, "openSecureSession", ganti, null, kurva);
        u.panggil(p, "configureDomainParameters", param);
        byte[] ca = Arrays.copyOf((byte[]) u.panggil(p, "getCaPublicKey"), 65);
        byte[] aa = Arrays.copyOf((byte[]) u.panggil(p, "getAaPublicKey"), 65);

        info.accept("Siapkan data");
        // Kunci CSCA dan DS latihan dibuat sekali untuk PC ini, di luar folder emrtd_applet.
        Path pki = Rak.dasar().resolve("penerbit-thd89");
        Files.createDirectories(pki);
        Object b = u.statis("pki.Pki", "ensurePki", pki);
        Object ds = Pustaka.isi(b, "dsCert");
        Object dsKunci = Pustaka.isi(b, "dsKey");
        byte[] cs = (byte[]) u.statis("pki.Pki", "buildCardSecurity", u.statis("dps.Lds", "securityInfos", ca, true, param), ds, dsKunci);
        Map<Integer, byte[]> dg = new LinkedHashMap<>();
        dg.put(14, (byte[]) u.statis("dps.Lds", "dg14", ca, param));
        dg.put(15, (byte[]) u.statis("dps.Lds", "dg15", aa, param));
        dg.put(1, (byte[]) u.statis("dps.Lds", "dg1", (Object) new String[] {mrz.substring(0, 44), mrz.substring(44)}));
        dg.put(2, (byte[]) u.statis("dps.Lds", "dg2", (Object) jpeg));
        dg.put(3, (byte[]) u.statis("dps.Lds", "dg3"));
        dg.put(4, (byte[]) u.statis("dps.Lds", "dg4"));
        if (Files.exists(folder.resolve(TANDA_TANGAN))) {
            dg.put(7, (byte[]) u.statis("dps.Lds", "dg7", (Object) Files.readAllBytes(folder.resolve(TANDA_TANGAN))));
        }
        byte[] sod = (byte[]) u.statis("pki.Pki", "buildSod", dg, ds, dsKunci);
        Object titik = u.statis("dps.TrustPoint", "trustPointObject", folder.resolve(CVCA));

        Map<String, byte[]> urutan = new LinkedHashMap<>();
        urutan.put("DG14", dg.get(14));
        urutan.put("DG15", dg.get(15));
        urutan.put("EF.CardSecurity", Der.tlv(0x5F2D, cs));
        urutan.put("EF.CardAccess", (byte[]) u.statis("dps.Lds", "cardAccess", param));
        urutan.put("titik kepercayaan", (byte[]) Pustaka.isi(titik, "object"));
        dg.forEach((n, d) -> urutan.putIfAbsent("DG" + n, d));
        urutan.put("EF.COM", (byte[]) u.statis("dps.Lds", "com", dg.keySet()));
        urutan.put("EF.SOD", sod); // terakhir: applet memeriksa hash lalu mengunci diri
        for (Map.Entry<String, byte[]> e : urutan.entrySet()) {
            info.accept("Tulis " + e.getKey());
            u.panggil(p, "secureStoreChunked", e.getValue(), e.getKey());
        }

        info.accept("Periksa");
        if (!(boolean) u.panggil(p, "verifyPaceMrz", Dokumen.mrzInfo(mrz).getBytes(StandardCharsets.US_ASCII), null, kurva)) {
            throw new CardException("Data tertulis, tetapi kartu tidak bisa dibuka dengan MRZ-nya");
        }
        return (X509Certificate) Pustaka.isi(b, "cscaCert");
    }

    /** Pemanggil kelas di emrtd-perso.jar. */
    private record Pustaka(ClassLoader l) {
        Class<?> kelas(String nama) throws ClassNotFoundException {
            return Class.forName(P + nama, true, l);
        }

        Object nilai(String kelas, String nama) throws ReflectiveOperationException {
            return kelas(kelas).getField(nama).get(null);
        }

        static Object isi(Object o, String nama) throws ReflectiveOperationException {
            return o.getClass().getField(nama).get(o);
        }

        static void atur(Object o, String nama, Object v) throws ReflectiveOperationException {
            Field f = o.getClass().getDeclaredField(nama);
            f.setAccessible(true);
            f.set(o, v);
        }

        Object panggil(Object o, String nama, Object... a) throws Exception {
            return jalan(o.getClass(), o, nama, a);
        }

        Object statis(String kelas, String nama, Object... a) throws Exception {
            return jalan(kelas(kelas), null, nama, a);
        }

        private static Object jalan(Class<?> c, Object o, String nama, Object[] a) throws Exception {
            for (Method m : c.getMethods()) {
                if (m.getName().equals(nama) && cocok(m, a)) {
                    try {
                        return m.invoke(o, a);
                    } catch (InvocationTargetException e) {
                        Throwable t = e.getCause();
                        throw new CardException("Perso THD89 gagal di " + nama + ": " + String.valueOf(t.getMessage()).lines().findFirst().orElse("tanpa keterangan"), t);
                    }
                }
            }
            throw new NoSuchMethodException(c.getName() + "." + nama);
        }

        private static boolean cocok(Method m, Object[] a) {
            Class<?>[] t = m.getParameterTypes();
            if (t.length != a.length || m.isVarArgs()) {
                return false;
            }
            for (int i = 0; i < a.length; i++) {
                Class<?> k = t[i] == int.class ? Integer.class : t[i] == boolean.class ? Boolean.class : t[i];
                if (a[i] == null ? t[i].isPrimitive() : !k.isInstance(a[i])) {
                    return false;
                }
            }
            return true;
        }
    }
}
