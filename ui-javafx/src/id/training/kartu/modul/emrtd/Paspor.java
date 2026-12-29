package id.training.kartu.modul.emrtd;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;
import java.util.function.Consumer;

import javax.imageio.IIOImage;
import javax.imageio.ImageIO;
import javax.imageio.ImageWriteParam;
import javax.imageio.ImageWriter;
import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;

import id.training.kartu.inti.BerkasCap;
import id.training.kartu.inti.Der;
import id.training.kartu.inti.GlobalPlatform;
import id.training.kartu.inti.Kripto;
import id.training.kartu.inti.Kunci;
import id.training.kartu.inti.Scp03;

/** Dua pekerjaan e-paspor tanpa urusan tampilan: tap (baca dan periksa) dan perso (pasang dan isi). */
public final class Paspor {
    static final byte[] AID = Kripto.hex("A0000002471001");
    static final byte[] PAKET = Kripto.hex("F0454D525444");
    static final byte[] KELAS = Kripto.hex("F0454D52544401");
    /** Nomor DG > {tag di EF.COM, file ID}. */
    private static final Map<Integer, int[]> DG = new TreeMap<>(Map.of(1, new int[] {0x61, 0x0101}, 2,
            new int[] {0x75, 0x0102}, 3, new int[] {0x63, 0x0103}, 14, new int[] {0x6E, 0x010E}, 15, new int[] {0x6F, 0x010F}));
    /** Tag DG1 sampai DG16 di EF.COM; file ID-nya 0x0100 + nomor. */
    private static final int[] TAG_DG = {0x61, 0x75, 0x63, 0x76, 0x65, 0x66, 0x67, 0x68, 0x69, 0x6A, 0x6B, 0x6C, 0x6D, 0x6E, 0x6F, 0x70};
    private static final int FOTO_MAKS = 15000;

    public enum Status { LULUS, GAGAL, DILEWATI }

    /** jari null kalau DG3 tidak dibuka. */
    public record Hasil(String mrz, byte[] foto, byte[] jari, Map<String, Status> periksa, String penandaTangan, long ms) {
        public boolean diterima() {
            return !periksa.containsValue(Status.GAGAL);
        }
    }

    /** Kartu memutus sambungan karena applet-nya belum dipilih; ulangi di sambungan baru dengan pilihAid = true. */
    public static final class PerluPilihAid extends CardException {
        private static final long serialVersionUID = 1L;

        PerluPilihAid(CardException sebab) {
            super(sebab.getMessage(), sebab);
        }
    }

    private Paspor() {
    }

    // ------------------------------------------------------------------ SANDI

    /** Password PACE dari nomor paspor, tanggal lahir, dan tanggal berlaku; digit pemeriksa dihitung di sini. */
    public static String sandiMrz(String nomor, String lahir, String berlaku) {
        String n = nomor.trim().toUpperCase();
        if (!n.matches("[A-Z0-9]{1,9}")) {
            throw new IllegalArgumentException("Nomor paspor harus 1 sampai 9 huruf atau angka");
        }
        tanggal(lahir, "Tanggal lahir");
        tanggal(berlaku, "Tanggal berlaku");
        n += "<".repeat(9 - n.length());
        return n + Dokumen.digit(n) + lahir + Dokumen.digit(lahir) + berlaku + Dokumen.digit(berlaku);
    }

    private static void tanggal(String s, String nama) {
        if (!s.matches("\\d{2}(0[1-9]|1[0-2])(0[1-9]|[12]\\d|3[01])")) {
            throw new IllegalArgumentException(nama + " harus berbentuk YYMMDD, misalnya 740812");
        }
    }

    public static String sandiCan(String can) {
        if (!can.matches("\\d{6}")) {
            throw new IllegalArgumentException("CAN harus 6 angka");
        }
        return can;
    }

    // -------------------------------------------------------------------- TAP

    /**
     * Membaca dan memeriksa paspor. induk boleh null: sidik jari (DG3) lalu tidak dibuka,
     * karena kunci alat pembaca untuk Terminal Authentication tersimpan di bawah kunci induk.
     */
    public static Hasil tap(CardChannel ch, boolean pakaiCan, String sandi, Path data, Kunci induk, Consumer<String> info)
            throws Exception {
        return tap(ch, false, pakaiCan, sandi, data, induk, info);
    }

    public static Hasil tap(CardChannel ch, boolean pilihAid, boolean pakaiCan, String sandi, Path data, Kunci induk,
            Consumer<String> info) throws Exception {
        long t0 = System.nanoTime();
        Map<String, Status> hasil = new LinkedHashMap<>();
        byte[] akses = cardAccess(ch, pilihAid);
        Pace.Curve kurva = Pace.choose(akses);
        if (kurva == null) {
            throw new CardException("Paspor ini memakai jenis PACE yang belum didukung aplikasi ini");
        }
        info.accept("PACE");
        Pace sm;
        try {
            sm = Pace.authenticate(ch, kurva, pakaiCan ? Pace.CAN : Pace.MRZ, sandi);
        } catch (CardException e) {
            if (e.getMessage().contains("6300")) {
                throw new CardException(pakaiCan ? "CAN salah" : "Nomor paspor, tanggal lahir, atau tanggal berlaku salah");
            }
            if (e.getMessage().contains("6983")) {
                throw new CardException("CAN ditangguhkan karena terlalu sering salah; buka dengan MRZ sekali untuk memulihkannya");
            }
            throw e;
        }
        hasil.put("PACE (akses dengan " + (pakaiCan ? "CAN" : "MRZ") + ")", Status.LULUS);
        harus("SELECT aplikasi eMRTD", sm.send(ch, 0xA4, 0x04, 0x0C, AID, 0).getSW());

        info.accept("Baca data");
        byte[] com = baca(ch, sm, 0x011E);
        byte[] sod = baca(ch, sm, 0x011D);
        Map<Integer, byte[]> dg = new TreeMap<>();
        for (byte tag : Der.parse(com).find(0x5C).value) {
            for (int n = 1; n <= TAG_DG.length; n++) {
                if (TAG_DG[n - 1] == (tag & 0xFF) && n != 3 && n != 4) { // DG3 dan DG4 menunggu EAC
                    dg.put(n, baca(ch, sm, 0x0100 + n));
                }
            }
        }
        for (int wajib : new int[] {1, 2, 14, 15}) {
            if (!dg.containsKey(wajib)) {
                throw new CardException("DG" + wajib + " tidak ada di chip");
            }
        }
        String mrz = new String(Der.parse(dg.get(1)).find(0x5F1F).value, StandardCharsets.US_ASCII);
        if (mrz.length() != 88) {
            throw new CardException("MRZ di DG1 bukan format paspor (TD3)");
        }
        hasil.put("MRZ di chip sah" + (pakaiCan ? "" : " dan sama dengan yang diketik"),
                status(Dokumen.digitsValid(mrz) && (pakaiCan || Dokumen.mrzInfo(mrz).equals(sandi))));

        info.accept("Chip Authentication");
        byte[] ifdX = Eac.chipAuth(ch, sm, Eac.ChipAuth.dari(dg.get(14)));
        // Pembacaan pertama dengan kunci sesi baru: gagal kalau chip tidak memegang kunci privat pasangan DG14.
        String cvca = new String(Der.parseAll(baca(ch, sm, 0x011C)).get(0).value, StandardCharsets.US_ASCII);
        hasil.put("Chip Authentication (chip asli)", Status.LULUS);

        String ta = "Terminal Authentication (izin sidik jari)";
        if (induk == null || !Files.exists(data.resolve("pki-eac/is.pub"))) {
            hasil.put(ta, Status.DILEWATI);
        } else {
            info.accept("Terminal Authentication");
            Eac.Hierarchy eac = Eac.load(data.resolve("pki-eac"), induk);
            if (cvca.equals(eac.cvca().name())) {
                Eac.terminalAuth(ch, sm, eac, ifdX);
                dg.put(3, baca(ch, sm, 0x0103));
                hasil.put(ta, Status.LULUS);
            } else {
                hasil.put(ta, Status.DILEWATI);
            }
        }

        info.accept("Periksa keaslian");
        String penandaTangan = "-";
        String pa = "Passive Authentication (data asli)";
        try {
            penandaTangan = Csca.nama(Dokumen.passiveAuth(sod, dg, Csca.semua(data)));
            hasil.put(pa, Status.LULUS);
        } catch (SecurityException | java.security.cert.CertificateException e) {
            hasil.put(pa + ": " + e.getMessage(), Status.GAGAL);
        }
        hasil.put("Protokol akses tidak diturunkan (DG14)", status(Dokumen.accessInfoSigned(akses, dg.get(14))));
        byte[] acak = new byte[8];
        new SecureRandom().nextBytes(acak);
        ResponseAPDU aa = sm.send(ch, 0x88, 0, 0, acak, 256);
        hasil.put("Active Authentication (chip bukan salinan)",
                status(aa.getSW() == 0x9000 && Dokumen.activeAuth(dg.get(15), acak, aa.getData())));
        String kini = LocalDate.now().format(DateTimeFormatter.ofPattern("yyMMdd"));
        hasil.put("Masa berlaku", status(mrz.substring(65, 71).compareTo(kini) >= 0));

        return new Hasil(mrz, Dokumen.photo(dg.get(2)), dg.containsKey(3) ? Eac.fingerImage(dg.get(3)) : null, hasil,
                penandaTangan, (System.nanoTime() - t0) / 1_000_000);
    }

    private static Status status(boolean ok) {
        return ok ? Status.LULUS : Status.GAGAL;
    }

    /**
     * Paspor sungguhan langsung bisa dibaca tanpa memilih AID. Applet yang tidak menjadi pilihan otomatis perlu dipilih dulu,
     * dan sebagian applet malah memutus sambungan; keduanya ditangani di sini.
     */
    private static byte[] cardAccess(CardChannel ch, boolean pilihAid) throws CardException {
        byte[] b = null;
        if (!pilihAid) {
            try {
                b = bacaAkses(ch);
            } catch (CardException e) {
                throw new PerluPilihAid(e);
            }
        }
        if (b == null && ch.transmit(new CommandAPDU(0x00, 0xA4, 0x04, 0x0C, AID)).getSW() == 0x9000) {
            b = bacaAkses(ch);
        }
        if (b == null) {
            throw new CardException("Tidak ada e-paspor yang siap dibaca di kartu ini. Isi dulu lewat tab Perso.");
        }
        return b;
    }

    /** EF.CardAccess, atau null kalau kartu tidak punya. */
    private static byte[] bacaAkses(CardChannel ch) throws CardException {
        if (ch.transmit(new CommandAPDU(0x00, 0xA4, 0x00, 0x0C, Kripto.hex("3F00"))).getSW() != 0x9000
                || ch.transmit(new CommandAPDU(0x00, 0xA4, 0x02, 0x0C, Kripto.hex("011C"))).getSW() != 0x9000) {
            return null;
        }
        ResponseAPDU r = ch.transmit(new CommandAPDU(0x00, 0xB0, 0, 0, 200));
        return r.getSW() == 0x9000 && r.getData().length > 0 ? r.getData() : null;
    }

    private static byte[] baca(CardChannel ch, Pace sm, int fid) throws Exception {
        harus(String.format("SELECT file %04X", fid),
                sm.send(ch, 0xA4, 0x02, 0x0C, new byte[] {(byte) (fid >> 8), (byte) fid}, 0).getSW());
        byte[] out = potong(ch, sm, 0, 8);
        int head = (out[1] & 0xFF) < 0x80 ? 2 : 2 + (out[1] & 0x7F);
        int len = head == 2 ? out[1] : 0;
        for (int i = 2; i < head; i++) {
            len = len << 8 | (out[i] & 0xFF);
        }
        int total = head + len;
        while (out.length < total) {
            out = Der.cat(out, potong(ch, sm, out.length, Math.min(223, total - out.length)));
        }
        return out;
    }

    private static byte[] potong(CardChannel ch, Pace sm, int off, int n) throws Exception {
        ResponseAPDU r = sm.send(ch, 0xB0, off >> 8, off & 0xFF, null, n);
        if (r.getSW() != 0x9000 || r.getData().length == 0) {
            throw new CardException("READ BINARY di " + off + " gagal: " + Kripto.sw(r.getSW()));
        }
        return r.getData();
    }

    // ------------------------------------------------------------------ PERSO

    /** Memeriksa isian sebelum kartu disentuh; mengembalikan MRZ 88 huruf. */
    public static String susunMrz(Properties p) {
        tanggal(p.getProperty("lahir", ""), "Tanggal lahir");
        tanggal(p.getProperty("berlaku_sampai", ""), "Tanggal berlaku");
        sandiCan(p.getProperty("can", ""));
        return Dokumen.mrz(p);
    }

    /**
     * Menghapus paspor lama di kartu, memasang applet, mengisi data, lalu mengunci kartu ke tahap operasi.
     * foto null berarti siluet spesimen.
     */
    public static void perso(CardChannel ch, Properties p, byte[] foto, Path cap, Path data, Kunci induk,
            GlobalPlatform.KunciKartu pabrik, Consumer<String> info) throws Exception {
        String mrz = susunMrz(p);
        byte[] jpeg = foto == null ? Dokumen.silhouette() : foto;
        Dokumen.Pki pki = Dokumen.pki(data.resolve("pki"), induk);
        Eac.Hierarchy eac = Eac.load(data.resolve("pki-eac"), induk);

        info.accept("Buka kartu dengan kunci penerbit");
        GlobalPlatform gp = GlobalPlatform.ambilAlih(ch, induk, pabrik);
        info.accept("Hapus paspor lama");
        gp.hapus(PAKET);
        gp.hapus(Arrays.copyOf(AID, 6)); // applet e-paspor lain, misalnya THD89, yang memakai AID aplikasi yang sama
        info.accept("Muat applet");
        gp.muat(BerkasCap.baca(cap));
        gp.pasang(PAKET, KELAS, AID, true);
        harus("SELECT applet", ch.transmit(new CommandAPDU(0x00, 0xA4, 0x04, 0x0C, AID)).getSW());

        info.accept("Buat kunci di chip");
        Scp03 sc = gp.kanal();
        ResponseAPDU aa = sc.send(0x46, 0, 0, new byte[0]);
        harus("Buat kunci Active Authentication", aa.getSW());
        ResponseAPDU ca = sc.send(0x46, 1, 0, new byte[0]);
        harus("Buat kunci Chip Authentication", ca.getSW());

        Map<Integer, byte[]> dg = new TreeMap<>();
        dg.put(1, Dokumen.dg1(mrz));
        dg.put(2, Dokumen.dg2(jpeg, p.getProperty("kelamin").trim().charAt(0)));
        dg.put(3, Eac.dg3(Eac.pattern()));
        dg.put(14, Dokumen.dg14(ca.getData()));
        dg.put(15, Dokumen.dg15(aa.getData()));
        tulis(sc, info, "EF.CardAccess", 0x011C, Dokumen.cardAccess());
        tulis(sc, info, "EF.COM", 0x011E, Dokumen.com(DG.values().stream().mapToInt(v -> v[0]).toArray()));
        for (Map.Entry<Integer, byte[]> e : dg.entrySet()) {
            tulis(sc, info, "DG" + e.getKey(), DG.get(e.getKey())[1], e.getValue());
        }
        tulis(sc, info, "EF.CVCA", 0x1C01, Eac.efCvca(eac.cvca()));
        tulis(sc, info, "EF.SOD", 0x011D, Dokumen.sod(dg, pki.ds()));

        info.accept("Pasang password lalu kunci kartu");
        harus("Titik kepercayaan CVCA", sc.send(0xDA, 0, 0x03, Eac.trustPoint(eac.cvca(), LocalDate.now())).getSW());
        harus("Password MRZ", sc.send(0xDA, 0, 0x01, Dokumen.mrzInfo(mrz).getBytes(StandardCharsets.US_ASCII)).getSW());
        harus("Password CAN", sc.send(0xDA, 0, 0x02, p.getProperty("can").getBytes(StandardCharsets.US_ASCII)).getSW());
        harus("Kunci perso", sc.send(0xDA, 0, 0xFF, new byte[0]).getSW());
    }

    private static void tulis(Scp03 sc, Consumer<String> info, String nama, int fid, byte[] d) throws Exception {
        info.accept("Tulis " + nama + " (" + d.length + " byte)");
        harus("Buat " + nama, sc.send(0xE0, 0, 0, new byte[] {(byte) (fid >> 8), (byte) fid,
            (byte) (d.length >> 8), (byte) d.length}).getSW());
        for (int off = 0; off < d.length; off += Scp03.MAX_DATA) {
            harus("Tulis " + nama + " di " + off, sc.send(0xD6, off >> 8, off & 0xFF,
                    Arrays.copyOfRange(d, off, Math.min(d.length, off + Scp03.MAX_DATA))).getSW());
        }
    }

    /** Memotong foto ke rasio 3:4, mengecilkan ke 300x400, dan menekan ukurannya supaya muat di chip. */
    public static byte[] siapkanFoto(Path berkas) throws IOException {
        BufferedImage asal = ImageIO.read(berkas.toFile());
        if (asal == null) {
            throw new IOException("Berkas bukan gambar yang dikenali (JPEG, PNG, BMP, GIF)");
        }
        double skala = Math.max(300.0 / asal.getWidth(), 400.0 / asal.getHeight());
        int w = (int) Math.ceil(asal.getWidth() * skala);
        int h = (int) Math.ceil(asal.getHeight() * skala);
        BufferedImage im = new BufferedImage(300, 400, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setColor(Color.WHITE);
        g.fillRect(0, 0, 300, 400);
        g.drawImage(asal, (300 - w) / 2, (400 - h) / 2, w, h, null);
        g.dispose();
        ImageWriter tulis = ImageIO.getImageWritersByFormatName("jpg").next();
        try {
            for (float mutu = 0.9f; mutu > 0.05f; mutu -= 0.1f) {
                ImageWriteParam q = tulis.getDefaultWriteParam();
                q.setCompressionMode(ImageWriteParam.MODE_EXPLICIT);
                q.setCompressionQuality(mutu);
                ByteArrayOutputStream o = new ByteArrayOutputStream();
                try (var ios = ImageIO.createImageOutputStream(o)) {
                    tulis.setOutput(ios);
                    tulis.write(null, new IIOImage(im, null, null), q);
                }
                if (o.size() <= FOTO_MAKS) {
                    return o.toByteArray();
                }
            }
        } finally {
            tulis.dispose();
        }
        throw new IOException("Foto terlalu rumit untuk ditekan sampai " + FOTO_MAKS + " byte");
    }

    private static void harus(String apa, int sw) throws CardException {
        if (sw != 0x9000) {
            throw new CardException(apa + " gagal: " + Kripto.sw(sw));
        }
    }
}
