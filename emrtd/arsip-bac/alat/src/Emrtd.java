import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.Provider;
import java.security.SecureRandom;
import java.security.Security;
import java.security.cert.X509Certificate;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.ServiceLoader;
import java.util.TreeMap;

import javax.crypto.Cipher;
import javax.smartcardio.Card;
import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;
import javax.smartcardio.CardTerminal;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;
import javax.smartcardio.TerminalFactory;

import com.oracle.javacard.ams.AMService;
import com.oracle.javacard.ams.AMServiceFactory;
import com.oracle.javacard.ams.config.CAPFile;
import com.oracle.javacard.ams.script.APDUScript;
import com.oracle.javacard.ams.script.ScriptFailedException;

/**
 * Pemakaian: Emrtd perso|tap|uji -host=... -dir=folder emrtd [-cap=... -props=...]
 * perso: pasang applet dan isi paspor. tap: baca dan periksa paspor. uji: tes tambahan setelah perso.
 */
public final class Emrtd {
    static final String ISD = "aid:A000000151000000";
    static final String PKG = "aid:F0454D525444";
    static final String CLS = "aid:F0454D52544401";
    static final String INST = "aid:A0000002471001";
    static final byte[] AID = Dokumen.hex("A0000002471001");
    /** DG yang disimpan: nomor DG > {tag di EF.COM, file ID}. */
    static final Map<Integer, int[]> DG = new TreeMap<>(Map.of(1, new int[] {0x61, 0x0101}, 2,
            new int[] {0x75, 0x0102}, 14, new int[] {0x6E, 0x010E}, 15, new int[] {0x6F, 0x010F}));

    private static int gagal = 0;

    public static void main(String[] args) {
        int code = 1;
        Card card = null;
        if (args[0].equals("cek")) {
            cek();
            return;
        }
        try {
            Path dir = Path.of(arg(args, "dir"));
            Properties p = new Properties();
            try (InputStream in = Files.newInputStream(dir.resolve("data/paspor.properties"))) {
                p.load(in);
            }
            CardTerminal t = terminal(arg(args, "host"));
            // Pustaka soket Oracle ikut memuat semua penyedia kripto saat dibuat, sehingga SunEC kadang
            // gugur karena pemuatan berulang (urutannya acak). Muat langsung kalau hilang.
            if (Security.getProvider("SunEC") == null) {
                Security.addProvider(ServiceLoader.load(Provider.class).stream()
                        .filter(x -> x.type().getName().equals("sun.security.ec.SunEC")).findFirst().orElseThrow().get());
            }
            if (!t.waitForCardPresent(10000)) {
                throw new CardException("Kartu tidak terdeteksi");
            }
            card = t.connect("*");
            System.out.println("Pembaca : " + t.getName() + " | protokol " + card.getProtocol() + " | ATR "
                    + java.util.HexFormat.of().withUpperCase().formatHex(card.getATR().getBytes()));
            CardChannel ch = card.getBasicChannel();
            switch (args[0]) {
            case "perso" -> perso(ch, p, dir, Path.of(arg(args, "cap")), Path.of(arg(args, "props")));
            case "tap" -> tap(ch, p, dir);
            case "uji" -> uji(ch, p, dir);
            default -> throw new IllegalArgumentException("Perintah tidak dikenal: " + args[0]);
            }
            code = gagal == 0 ? 0 : 1;
        } catch (Exception e) {
            System.out.println("GAGAL: " + e);
            if (!(e instanceof SecurityException || e instanceof CardException)) {
                e.printStackTrace(System.out);
            }
        } finally {
            if (card != null) {
                try {
                    card.disconnect(true);
                } catch (CardException e) {
                    System.out.println("Pemutusan kartu: " + e.getMessage());
                }
            }
        }
        System.exit(code);
    }

    /** Menampilkan pembaca kartu yang terlihat; tidak mengirim apa pun ke kartu. */
    private static void cek() {
        try {
            List<CardTerminal> semua = TerminalFactory.getDefault().terminals().list();
            if (semua.isEmpty()) {
                System.out.println("  (tidak ada)");
            }
            for (CardTerminal t : semua) {
                System.out.println("  " + t.getName() + " : " + (t.isCardPresent() ? "ADA KARTU" : "kosong"));
            }
        } catch (Exception e) {
            System.out.println("  Tidak ada pembaca yang terlihat (" + e.getMessage() + ")");
        }
    }

    // ---------------------------------------------------------------- PERSO

    private static void perso(CardChannel ch, Properties p, Path dir, Path cap, Path props) throws Exception {
        Properties keys = new Properties();
        try (InputStream in = Files.newInputStream(props)) {
            keys.load(in);
        }
        AMService ams = AMServiceFactory.getInstance("GP2.2");
        ams.setProperties(keys);
        CAPFile file = CAPFile.from(cap.toString());
        if (select(ch).getSW() == 0x9000) {
            System.out.println("[1] Paspor lama ditemukan di kartu, dihapus dulu");
            new Script().add(ams.openSession(ISD).uninstall(INST).unload(PKG).close()).exec(ch);
        }
        System.out.println("[1] Pasang applet eMRTD (SCP03)");
        new Script().add(ams.openSession(ISD).load(PKG, file.getBytes()).install(PKG, CLS, INST).close()).exec(ch);

        expect("SELECT applet", select(ch).getSW(), 0x9000);
        check("Perintah perso tanpa kanal aman ditolak",
                ch.transmit(new CommandAPDU(0x80, 0xE0, 0, 0, Dokumen.hex("01010010"))).getSW() == 0x6982);

        System.out.println("[2] Buka kanal aman perso (SCP03, C-MAC + enkripsi)");
        Scp03 sc = Scp03.open(ch, key(keys, "enc"), key(keys, "mac"));
        check("Penguncian sebelum data lengkap ditolak", sc.send(0xDA, 0, 0xFF, new byte[0]).getSW() == 0x6985);

        String mrz = Dokumen.mrz(p);
        System.out.println("[3] Susun data paspor\n      " + mrz.substring(0, 44) + "\n      " + mrz.substring(44));
        ResponseAPDU r = sc.send(0x46, 0, 0, new byte[0]);
        expect("Buat kunci Active Authentication di chip", r.getSW(), 0x9000);

        Path foto = dir.resolve("data/foto.jpg");
        byte[] jpeg = Files.exists(foto) ? Files.readAllBytes(foto) : Dokumen.silhouette();
        Map<Integer, byte[]> dg = new TreeMap<>();
        dg.put(1, Dokumen.dg1(mrz));
        dg.put(2, Dokumen.dg2(jpeg, p.getProperty("kelamin").trim().charAt(0)));
        dg.put(14, Dokumen.dg14());
        dg.put(15, Dokumen.dg15(r.getData()));
        Dokumen.Pki pki = Dokumen.pki(dir.resolve("data/pki"));

        System.out.println("[4] Tulis file ke chip");
        write(sc, "EF.COM", 0x011E, Dokumen.com(DG.values().stream().mapToInt(v -> v[0]).toArray()));
        for (Map.Entry<Integer, byte[]> e : dg.entrySet()) {
            write(sc, "DG" + e.getKey(), DG.get(e.getKey())[1], e.getValue());
        }
        write(sc, "EF.SOD", 0x011D, Dokumen.sod(dg, pki.ds()));
        expect("Kunci BAC dari MRZ", sc.send(0xDA, 0, 0x01,
                Dokumen.mrzInfo(mrz).getBytes(StandardCharsets.US_ASCII)).getSW(), 0x9000);
        expect("Kunci perso (permanen)", sc.send(0xDA, 0, 0xFF, new byte[0]).getSW(), 0x9000);
        System.out.println("[5] Perso selesai, paspor siap di-tap");
    }

    private static void write(Scp03 sc, String name, int fid, byte[] data) throws Exception {
        expect("Buat " + name, sc.send(0xE0, 0, 0, new byte[] {(byte) (fid >> 8), (byte) fid,
            (byte) (data.length >> 8), (byte) data.length}).getSW(), 0x9000);
        for (int off = 0; off < data.length; off += Scp03.MAX_DATA) {
            int sw = sc.send(0xD6, off >> 8, off & 0xFF,
                    Arrays.copyOfRange(data, off, Math.min(data.length, off + Scp03.MAX_DATA))).getSW();
            if (sw != 0x9000) {
                throw new CardException("Tulis " + name + " di " + off + " gagal: " + Bac.sw(sw));
            }
        }
        System.out.printf("      %-7s %6d byte%n", name, data.length);
    }

    private static byte[] key(Properties p, String kind) {
        for (String n : p.stringPropertyNames()) {
            if (n.contains("_scp03" + kind + "_")) {
                return Dokumen.hex(p.getProperty(n).trim());
            }
        }
        throw new IllegalArgumentException("Kunci " + kind + " tidak ada di file properties");
    }

    // ------------------------------------------------------------------ TAP

    private static void tap(CardChannel ch, Properties p, Path dir) throws Exception {
        long t0 = System.nanoTime();
        String printed = Dokumen.mrz(p); // hasil "pindai" halaman data paspor
        System.out.println("[1] MRZ dari halaman data:\n      " + printed.substring(0, 44) + "\n      " + printed.substring(44));
        expect("[2] SELECT aplikasi eMRTD", select(ch).getSW(), 0x9000);
        Bac sm = Bac.authenticate(ch, Dokumen.mrzInfo(printed));
        System.out.println("[3] BAC berhasil, kanal terenkripsi aktif");

        byte[] com = read(ch, sm, 0x011E);
        byte[] sod = read(ch, sm, 0x011D);
        Map<Integer, byte[]> dg = new TreeMap<>();
        for (byte tag : Der.parse(com).find(0x5C).value) {
            for (Map.Entry<Integer, int[]> e : DG.entrySet()) {
                if (e.getValue()[0] == (tag & 0xFF)) {
                    dg.put(e.getKey(), read(ch, sm, e.getValue()[1]));
                }
            }
        }
        StringBuilder sizes = new StringBuilder();
        dg.forEach((n, d) -> sizes.append(" DG").append(n).append('=').append(d.length));
        System.out.println("[4] File terbaca: COM=" + com.length + " SOD=" + sod.length + sizes + " byte");

        Map<String, Boolean> hasil = new LinkedHashMap<>();
        hasil.put("BAC (akses dengan MRZ)", true);
        String mrz = new String(Der.parse(dg.get(1)).find(0x5F1F).value, StandardCharsets.US_ASCII);
        hasil.put("MRZ chip sama dengan halaman data", mrz.equals(printed) && Dokumen.digitsValid(mrz));

        X509Certificate csca = Dokumen.x509(Files.readAllBytes(dir.resolve("data/pki/csca.cer")));
        String signer = "-";
        try {
            signer = Dokumen.passiveAuth(sod, dg, csca).getSubjectX500Principal().getName();
            hasil.put("Passive Authentication (data asli)", true);
        } catch (SecurityException e) {
            System.out.println("      " + e.getMessage());
            hasil.put("Passive Authentication (data asli)", false);
        }

        byte[] rnd = new byte[8];
        new SecureRandom().nextBytes(rnd);
        ResponseAPDU aa = sm.send(ch, 0x88, 0, 0, rnd, 256);
        hasil.put("Active Authentication (chip bukan salinan)",
                aa.getSW() == 0x9000 && Dokumen.activeAuth(dg.get(15), rnd, aa.getData()));

        String exp = mrz.substring(44 + 21, 44 + 27);
        String now = java.time.LocalDate.now().format(java.time.format.DateTimeFormatter.ofPattern("yyMMdd"));
        hasil.put("Masa berlaku", exp.compareTo(now) >= 0);
        long ms = (System.nanoTime() - t0) / 1_000_000;

        System.out.println("[5] Pemeriksaan");
        hasil.forEach(Emrtd::check);
        Path out = Files.createDirectories(dir.resolve("hasil"));
        byte[] foto = Dokumen.photo(dg.get(2));
        Files.write(out.resolve("foto-dari-chip.jpg"), foto);
        Files.writeString(out.resolve("hasil-tap.html"), html(mrz, foto, hasil, signer, ms));
        System.out.println("[6] " + (gagal == 0 ? "PASPOR DITERIMA" : "PASPOR DITOLAK") + " dalam " + ms
                + " ms; laporan: " + out.resolve("hasil-tap.html"));
    }

    private static byte[] read(CardChannel ch, Bac sm, int fid) throws Exception {
        ResponseAPDU r = sm.send(ch, 0xA4, 0x02, 0x0C, new byte[] {(byte) (fid >> 8), (byte) fid}, 0);
        if (r.getSW() != 0x9000) {
            throw new CardException(String.format("SELECT file %04X gagal: %s", fid, Bac.sw(r.getSW())));
        }
        byte[] out = chunk(ch, sm, 0, 8);
        int head = (out[1] & 0xFF) < 0x80 ? 2 : 2 + (out[1] & 0x7F);
        int len = head == 2 ? out[1] : 0;
        for (int i = 2; i < head; i++) {
            len = len << 8 | (out[i] & 0xFF);
        }
        int total = head + len;
        while (out.length < total) {
            out = Der.cat(out, chunk(ch, sm, out.length, Math.min(223, total - out.length)));
        }
        return out;
    }

    private static byte[] chunk(CardChannel ch, Bac sm, int off, int n) throws Exception {
        ResponseAPDU r = sm.send(ch, 0xB0, off >> 8, off & 0xFF, null, n);
        if (r.getSW() != 0x9000 || r.getData().length == 0) {
            throw new CardException("READ BINARY di " + off + " gagal: " + Bac.sw(r.getSW()));
        }
        return r.getData();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String html(String mrz, byte[] foto, Map<String, Boolean> hasil, String signer, long ms) {
        String[] nama = mrz.substring(5, 44).split("<<", 2);
        String l = mrz.substring(44);
        String[][] f = {{"Nama keluarga", nama[0].replace('<', ' ').trim()},
            {"Nama depan", nama[1].replace('<', ' ').trim()}, {"Nomor paspor", l.substring(0, 9).replace("<", "")},
            {"Kewarganegaraan", l.substring(10, 13)}, {"Lahir (YYMMDD)", l.substring(13, 19)},
            {"Jenis kelamin", l.substring(20, 21)}, {"Berlaku sampai (YYMMDD)", l.substring(21, 27)},
            {"Penanda tangan data", signer}, {"Lama tap", ms + " ms"}};
        StringBuilder a = new StringBuilder();
        for (String[] x : f) {
            a.append("<dt>").append(x[0]).append("</dt><dd>").append(esc(x[1])).append("</dd>");
        }
        StringBuilder b = new StringBuilder();
        hasil.forEach((k, v) -> b.append("<li class='").append(v ? "ok" : "no").append("'>")
                .append(v ? "Lulus" : "Gagal").append(" &middot; ").append(esc(k)).append("</li>"));
        boolean ok = !hasil.containsValue(false);
        return """
                <!DOCTYPE html><html lang="id"><meta charset="utf-8"><title>Hasil tap paspor</title>
                <style>body{font:16px/1.5 "Segoe UI",sans-serif;background:#eef1f4;color:#1c2833;margin:0;padding:32px}
                main{max-width:820px;margin:auto;background:#fff;border:1px solid #ccd5dd;padding:28px}
                h1{font-size:24px;margin:0 0 4px}.no{color:#a12622}.ok{color:#17663a}
                .g{display:flex;gap:28px;flex-wrap:wrap;margin-top:20px}img{width:210px;height:280px;border:1px solid #ccd5dd}
                dl{display:grid;grid-template-columns:auto 1fr;gap:4px 18px;margin:0;flex:1;min-width:300px}dt{color:#5a6875}dd{margin:0}
                pre{background:#f4f6f8;padding:12px;overflow-x:auto;font-size:15px}ul{list-style:none;padding:0}</style><main>
                <h1 class="%s">%s</h1><div>Data spesimen untuk latihan, bukan dokumen perjalanan.</div>
                <div class="g"><img alt="Foto dari chip (DG2)" src="data:image/jpeg;base64,%s"><dl>%s</dl></div>
                <ul>%s</ul><pre>%s
                %s</pre></main></html>
                """.formatted(ok ? "ok" : "no", ok ? "Paspor diterima" : "Paspor ditolak",
                Base64.getEncoder().encodeToString(foto), a, b, esc(mrz.substring(0, 44)), esc(l));
    }

    // ------------------------------------------------------------------ UJI

    private static void uji(CardChannel ch, Properties p, Path dir) throws Exception {
        System.out.println("Contoh hitung resmi ICAO Doc 9303-11 Lampiran D");
        byte[] seed = Bac.seed("L898902C<369080619406236");
        check("Benih kunci", Arrays.equals(seed, Dokumen.hex("239AB9CB282DAF66231DC5A4DF6BFBAE")));
        check("K.Enc", Arrays.equals(Bac.derive(seed, 1), Dokumen.hex("AB94FDECF2674FDFB9B391F85D7F76F2")));
        check("K.MAC", Arrays.equals(Bac.derive(seed, 2), Dokumen.hex("7962D9ECE03D1ACD4C76089DCE131543")));
        Bac icao = new Bac(Dokumen.hex("979EC13B1CBFE9DCD01AB0FED307EAE5"),
                Dokumen.hex("F1CB1F1FB5ADF208806B89DC579DC1F8"), Dokumen.hex("887022120C06C226"));
        check("SELECT EF.COM terlindungi", Arrays.equals(icao.protect(0xA4, 0x02, 0x0C, Dokumen.hex("011E"), 0).getData(),
                Dokumen.hex("8709016375432908C044F68E08BF8B92D635FF24F8")));

        String mrz = Dokumen.mrz(p);
        String info = Dokumen.mrzInfo(mrz);
        System.out.println("Kontrol akses di kartu");
        expect("SELECT applet", select(ch).getSW(), 0x9000);
        sw(ch, "SELECT DG1 tanpa BAC ditolak", new CommandAPDU(0x00, 0xA4, 0x02, 0x0C, Dokumen.hex("0101")), 0x6982);
        sw(ch, "READ BINARY tanpa BAC ditolak", new CommandAPDU(0x00, 0xB0, 0, 0, 8), 0x6982);
        sw(ch, "Secure messaging tanpa sesi ditolak", new CommandAPDU(0x0C, 0xB0, 0, 0, Dokumen.hex("9701048E080000000000000000"), 256), 0x6982);
        sw(ch, "Kanal perso tertutup setelah dikunci", new CommandAPDU(0x80, 0x50, 0, 0, new byte[8], 256), 0x6D00);
        sw(ch, "Buat file setelah dikunci ditolak", new CommandAPDU(0x80, 0xE0, 0, 0, Dokumen.hex("01030010")), 0x6D00);
        sw(ch, "Jawaban BAC tanpa tantangan ditolak", new CommandAPDU(0x00, 0x82, 0, 0, new byte[40], 40), 0x6985);
        String salah = (info.charAt(0) == 'X' ? "Y" : "X") + info.substring(1);
        try {
            Bac.authenticate(ch, salah);
            check("BAC dengan MRZ salah ditolak", false);
        } catch (CardException e) {
            check("BAC dengan MRZ salah ditolak", e.getMessage().contains("6300"));
        }

        Bac sm = Bac.authenticate(ch, info);
        boolean hilang = sm.send(ch, 0xA4, 0x02, 0x0C, Dokumen.hex("0103"), 0).getSW() == 0x6A82;
        check("File tidak ada: SW 6A82, balasan " + (sm.lastProtected ? "ber-MAC" : "tanpa MAC (data dibuang platform)"), hilang);
        byte[] sod = read(ch, sm, 0x011D);
        Map<Integer, byte[]> dg = new TreeMap<>();
        for (Map.Entry<Integer, int[]> e : DG.entrySet()) {
            dg.put(e.getKey(), read(ch, sm, e.getValue()[1]));
        }
        check("Baca di luar ukuran file: SW 6B00", sm.send(ch, 0xB0, 0x7F, 0xFF, null, 8).getSW() == 0x6B00);
        byte[] rnd = new byte[8];
        ResponseAPDU aa = sm.send(ch, 0x88, 0, 0, rnd, 256);
        check("Active Authentication sah", Dokumen.activeAuth(dg.get(15), rnd, aa.getData()));
        check("Tanda tangan AA untuk tantangan lain ditolak",
                !Dokumen.activeAuth(dg.get(15), new byte[] {1, 2, 3, 4, 5, 6, 7, 8}, aa.getData()));

        CommandAPDU c = sm.protect(0xB0, 0, 0, null, 8);
        byte[] rusak = c.getData();
        rusak[rusak.length - 1] ^= 1;
        sw(ch, "Perintah yang diubah di jalan ditolak", new CommandAPDU(0x0C, 0xB0, 0, 0, rusak, 256), 0x6988);
        sw(ch, "Sesi langsung ditutup setelah itu", sm.protect(0xB0, 0, 0, null, 8), 0x6982);

        System.out.println("Pemalsuan data");
        X509Certificate csca = Dokumen.x509(Files.readAllBytes(dir.resolve("data/pki/csca.cer")));
        Dokumen.passiveAuth(sod, dg, csca);
        check("Data asli diterima", true);
        for (int n : DG.keySet()) {
            Map<Integer, byte[]> palsu = new TreeMap<>(dg);
            byte[] d = dg.get(n).clone();
            d[d.length - 1] ^= 1;
            palsu.put(n, d);
            check("DG" + n + " yang diubah satu bit terdeteksi", tertolak(sod, palsu, csca));
        }
        Path tmp = Files.createTempDirectory("pki-palsu");
        Dokumen.Pki lain = Dokumen.pki(tmp);
        check("Paspor bertanda tangan CSCA lain ditolak", tertolak(Dokumen.sod(dg, lain.ds()), dg, csca));
        for (String n : List.of("csca.key", "csca.cer", "ds.key", "ds.cer")) {
            Files.delete(tmp.resolve(n));
        }
        Files.delete(tmp);
        System.out.println(gagal == 0 ? "SEMUA TES LULUS" : gagal + " TES GAGAL");
    }

    private static boolean tertolak(byte[] sod, Map<Integer, byte[]> dg, X509Certificate csca) throws Exception {
        try {
            Dokumen.passiveAuth(sod, dg, csca);
            return false;
        } catch (SecurityException e) {
            return true;
        }
    }

    private static void sw(CardChannel ch, String name, CommandAPDU c, int want) throws CardException {
        int got = ch.transmit(c).getSW();
        check(name + " (" + Bac.sw(got) + ")", got == want);
    }

    // ----------------------------------------------------------------- UMUM

    private static ResponseAPDU select(CardChannel ch) throws CardException {
        return ch.transmit(new CommandAPDU(0x00, 0xA4, 0x04, 0x0C, AID));
    }

    private static void check(String name, boolean ok) {
        System.out.println("      " + (ok ? "LULUS  " : "GAGAL  ") + name);
        if (!ok) {
            gagal++;
        }
    }

    private static void expect(String name, int sw, int want) throws CardException {
        if (sw != want) {
            throw new CardException(name + " gagal: " + Bac.sw(sw));
        }
    }

    private static String arg(String[] args, String n) {
        for (String a : args) {
            if (a.startsWith("-" + n + "=")) {
                return a.substring(n.length() + 2);
            }
        }
        throw new IllegalArgumentException("Argumen -" + n + " belum diisi");
    }

    /** socket:host:port untuk simulator Oracle, atau pcsc:awalan nama pembaca. */
    private static CardTerminal terminal(String host) throws Exception {
        String[] a = host.split(":");
        if (a[0].equals("socket")) {
            return TerminalFactory.getInstance("SocketCardTerminalFactoryType",
                    List.of(new InetSocketAddress(a[1], Integer.parseInt(a[2]))), "SocketCardTerminalProvider")
                    .terminals().list().get(0);
        }
        // Bisa ada lebih dari satu pembaca bernama sama; pakai yang berisi kartu.
        for (int i = 0; i < 20; i++) {
            for (CardTerminal t : TerminalFactory.getDefault().terminals().list()) {
                if (t.getName().toLowerCase().startsWith(a[1].toLowerCase()) && t.isCardPresent()) {
                    return t;
                }
            }
            Thread.sleep(500);
        }
        throw new CardException("Tidak ada kartu di pembaca: " + a[1]);
    }

    private static final class Script extends APDUScript {
        Script add(com.oracle.javacard.ams.script.Scriptable<CardChannel, CommandAPDU, ResponseAPDU> s) {
            append(s);
            return this;
        }

        void exec(CardChannel ch) throws ScriptFailedException {
            super.run(ch, c -> c, r -> r.getSW() != 0x9000);
        }
    }
}
