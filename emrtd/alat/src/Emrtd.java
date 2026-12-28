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
import java.util.HexFormat;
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
 * Pemakaian: Emrtd perso|tap|tap-can|uji|cek -host=... -dir=folder emrtd [-cap=... -props=...]
 * perso: pasang applet dan isi paspor. tap: baca dan periksa paspor (tap-can: memakai CAN). uji: tes tambahan setelah perso.
 */
public final class Emrtd {
    static final String ISD = "aid:A000000151000000";
    static final String PKG = "aid:F0454D525444";
    static final String CLS = "aid:F0454D52544401";
    static final String INST = "aid:A0000002471001";
    static final byte[] AID = Dokumen.hex("A0000002471001");
    /** DG yang disimpan: nomor DG > {tag di EF.COM, file ID}. */
    static final Map<Integer, int[]> DG = new TreeMap<>(Map.of(1, new int[] {0x61, 0x0101}, 2,
            new int[] {0x75, 0x0102}, 3, new int[] {0x63, 0x0103}, 14, new int[] {0x6E, 0x010E}, 15, new int[] {0x6F, 0x010F}));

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
                    + HexFormat.of().withUpperCase().formatHex(card.getATR().getBytes()));
            CardChannel ch = card.getBasicChannel();
            switch (args[0]) {
            case "perso" -> perso(ch, p, dir, Path.of(arg(args, "cap")), Path.of(arg(args, "props")));
            case "tap" -> tap(ch, p, dir, Pace.MRZ);
            case "tap-can" -> tap(ch, p, dir, Pace.CAN);
            case "uji" -> uji(ch, p, dir, Path.of(arg(args, "props")));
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
        Properties pabrik = props(props);
        Kunci kunci = Kunci.fromEnv();
        System.out.println("[1] Ambil alih kunci kartu");
        byte[] id = identify(ch);
        byte[] cardId = Arrays.copyOfRange(id, 1, 11);
        int len = key(pabrik, "enc").length;
        byte[] enc = kunci.card("enc", cardId, len);
        byte[] mac = kunci.card("mac", cardId, len);
        byte[] dek = kunci.card("dek", cardId, len);
        if (id[0] == Kunci.VERSI) {
            System.out.println("      Kartu sudah memakai kunci sendiri");
        } else {
            int lama = id[0] & 0xFF;
            Scp03.open(ch, key(pabrik, "enc"), key(pabrik, "mac"))
                    .putKeys(lama == 0xFF ? 0 : lama, Kunci.VERSI, key(pabrik, "dek"), enc, mac, dek);
            System.out.printf("      Kunci pabrik (versi %02X) diganti kunci sendiri (versi %02X), khusus kartu ini%n",
                    lama, Kunci.VERSI);
        }
        Properties keys = new Properties();
        for (String v : new String[] {"30", "00"}) {
            keys.setProperty("A000000151000000_scp03enc_" + v, HexFormat.of().formatHex(enc));
            keys.setProperty("A000000151000000_scp03mac_" + v, HexFormat.of().formatHex(mac));
            keys.setProperty("A000000151000000_scp03dek_" + v, HexFormat.of().formatHex(dek));
        }

        AMService ams = AMServiceFactory.getInstance("GP2.2");
        ams.setProperties(keys);
        CAPFile file = CAPFile.from(cap.toString());
        if (select(ch).getSW() == 0x9000) {
            System.out.println("[2] Paspor lama ditemukan di kartu, dihapus dulu");
            new Script().add(ams.openSession(ISD).uninstall(INST).unload(PKG).close()).exec(ch);
        }
        else {
            // Sisa muat sebelumnya (paket ada tapi instance tidak) bisa menolak INSTALL [for load] dengan 6985.
            try {
                new Script().add(ams.openSession(ISD).unload(PKG).close()).exec(ch);
                System.out.println("[2] Sisa paket lama di kartu dibersihkan");
            } catch (Exception e) {
                // tidak ada paket lama: lanjut
            }
        }
        System.out.println("[2] Pasang applet eMRTD (SCP03, kunci sendiri), terpilih otomatis saat tap");
        new Script().add(ams.openSession(ISD).load(PKG, file.getBytes()).close()).exec(ch);
        // INSTALL [for install and make selectable] dengan hak Default Selected (0x04).
        identify(ch);
        byte[] pasang = Der.cat(lv(PKG), lv(CLS), lv(INST), new byte[] {1, 0x04, 2, (byte) 0xC9, 0, 0});
        expect("INSTALL applet", Scp03.open(ch, enc, mac).send(0xE6, 0x0C, 0x00, pasang).getSW(), 0x9000);

        expect("SELECT applet", select(ch).getSW(), 0x9000);
        check("Perintah perso tanpa kanal aman ditolak",
                ch.transmit(new CommandAPDU(0x80, 0xE0, 0, 0, Dokumen.hex("01010010"))).getSW() == 0x6982);

        System.out.println("[3] Buka kanal aman perso (SCP03, C-MAC + enkripsi)");
        Scp03 sc = Scp03.open(ch, enc, mac);
        check("Penguncian sebelum data lengkap ditolak", sc.send(0xDA, 0, 0xFF, new byte[0]).getSW() == 0x6985);

        String mrz = Dokumen.mrz(p);
        System.out.println("[4] Susun data paspor\n      " + mrz.substring(0, 44) + "\n      " + mrz.substring(44));
        ResponseAPDU r = sc.send(0x46, 0, 0, new byte[0]);
        expect("Buat kunci Active Authentication di chip", r.getSW(), 0x9000);
        ResponseAPDU ca = sc.send(0x46, 1, 0, new byte[0]);
        expect("Buat kunci Chip Authentication di chip", ca.getSW(), 0x9000);
        Eac.Hierarchy eac = Eac.load(dir.resolve("data/pki-eac"), kunci);

        Path foto = dir.resolve("data/foto.jpg");
        byte[] jpeg = Files.exists(foto) ? Files.readAllBytes(foto) : Dokumen.silhouette();
        Map<Integer, byte[]> dg = new TreeMap<>();
        dg.put(1, Dokumen.dg1(mrz));
        dg.put(2, Dokumen.dg2(jpeg, p.getProperty("kelamin").trim().charAt(0)));
        dg.put(3, Eac.dg3(Eac.pattern()));
        dg.put(14, Dokumen.dg14(ca.getData()));
        dg.put(15, Dokumen.dg15(r.getData()));
        Dokumen.Pki pki = Dokumen.pki(dir.resolve("data/pki"), kunci);

        System.out.println("[5] Tulis file ke chip");
        write(sc, "EF.CardAccess", 0x011C, Dokumen.cardAccess());
        write(sc, "EF.COM", 0x011E, Dokumen.com(DG.values().stream().mapToInt(v -> v[0]).toArray()));
        for (Map.Entry<Integer, byte[]> e : dg.entrySet()) {
            write(sc, "DG" + e.getKey(), DG.get(e.getKey())[1], e.getValue());
        }
        write(sc, "EF.CVCA", 0x1C01, Eac.efCvca(eac.cvca()));
        write(sc, "EF.SOD", 0x011D, Dokumen.sod(dg, pki.ds()));
        check("Penguncian tanpa CVCA padahal ada sidik jari ditolak", sc.send(0xDA, 0, 0xFF, new byte[0]).getSW() == 0x6985);
        expect("Titik kepercayaan CVCA", sc.send(0xDA, 0, 0x03,
                Eac.trustPoint(eac.cvca(), java.time.LocalDate.now())).getSW(), 0x9000);
        expect("Password PACE dari MRZ", sc.send(0xDA, 0, 0x01,
                Dokumen.mrzInfo(mrz).getBytes(StandardCharsets.US_ASCII)).getSW(), 0x9000);
        expect("Password PACE dari CAN", sc.send(0xDA, 0, 0x02,
                can(p).getBytes(StandardCharsets.US_ASCII)).getSW(), 0x9000);
        expect("Kunci perso (permanen)", sc.send(0xDA, 0, 0xFF, new byte[0]).getSW(), 0x9000);
        System.out.println("[6] Perso selesai, paspor siap di-tap");
    }

    private static void write(Scp03 sc, String name, int fid, byte[] data) throws Exception {
        expect("Buat " + name, sc.send(0xE0, 0, 0, new byte[] {(byte) (fid >> 8), (byte) fid,
            (byte) (data.length >> 8), (byte) data.length}).getSW(), 0x9000);
        for (int off = 0; off < data.length; off += Scp03.MAX_DATA) {
            int sw = sc.send(0xD6, off >> 8, off & 0xFF,
                    Arrays.copyOfRange(data, off, Math.min(data.length, off + Scp03.MAX_DATA))).getSW();
            if (sw != 0x9000) {
                throw new CardException("Tulis " + name + " di " + off + " gagal: " + Pace.sw(sw));
            }
        }
        System.out.printf("      %-13s %6d byte%n", name, data.length);
    }

    private static Properties props(Path f) throws Exception {
        Properties k = new Properties();
        try (InputStream in = Files.newInputStream(f)) {
            k.load(in);
        }
        return k;
    }

    private static String can(Properties p) {
        String c = p.getProperty("can", "").trim();
        if (!c.matches("\\d{6}")) {
            throw new IllegalArgumentException("Isi 'can' harus 6 angka");
        }
        return c;
    }

    /** Memilih pengelola kartu (ISD) lalu membaca versi kunci dan identitas kartu. */
    private static byte[] identify(CardChannel ch) throws Exception {
        expect("SELECT pengelola kartu",
                ch.transmit(new CommandAPDU(0x00, 0xA4, 0x04, 0x00, Dokumen.hex("A000000151000000"), 256)).getSW(), 0x9000);
        return Scp03.identify(ch);
    }

    /** AID teks "aid:..." menjadi panjang + isi. */
    private static byte[] lv(String aid) {
        byte[] a = Dokumen.hex(aid.substring(4));
        return Der.cat(new byte[] {(byte) a.length}, a);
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

    private static void tap(CardChannel ch, Properties p, Path dir, int jenis) throws Exception {
        long t0 = System.nanoTime();
        String printed = Dokumen.mrz(p); // hasil "pindai" halaman data paspor
        System.out.println("[1] MRZ dari halaman data:\n      " + printed.substring(0, 44) + "\n      " + printed.substring(44));
        byte[] access = cardAccess(ch);
        if (!Arrays.equals(access, Dokumen.cardAccess())) {
            throw new CardException("EF.CardAccess tidak menawarkan PACE yang didukung alat ini");
        }
        System.out.println("[2] EF.CardAccess: chip meminta PACE (ECDH P-256, AES-128)");
        Pace sm = Pace.authenticate(ch, jenis, sandi(p, jenis));
        System.out.println("[3] PACE berhasil dengan " + (jenis == Pace.CAN ? "CAN" : "MRZ")
                + ", kanal terenkripsi AES aktif");
        expect("SELECT aplikasi eMRTD", sm.send(ch, 0xA4, 0x04, 0x0C, AID, 0).getSW(), 0x9000);

        byte[] com = read(ch, sm, 0x011E);
        byte[] sod = read(ch, sm, 0x011D);
        Map<Integer, byte[]> dg = new TreeMap<>();
        for (byte tag : Der.parse(com).find(0x5C).value) {
            for (Map.Entry<Integer, int[]> e : DG.entrySet()) {
                if (e.getValue()[0] == (tag & 0xFF) && e.getKey() != 3) { // DG3 menunggu EAC
                    dg.put(e.getKey(), read(ch, sm, e.getValue()[1]));
                }
            }
        }
        StringBuilder sizes = new StringBuilder();
        dg.forEach((n, d) -> sizes.append(" DG").append(n).append('=').append(d.length));
        System.out.println("[4] File terbaca: COM=" + com.length + " SOD=" + sod.length + sizes + " byte");

        Map<String, Boolean> hasil = new LinkedHashMap<>();
        hasil.put("PACE (akses dengan " + (jenis == Pace.CAN ? "CAN" : "MRZ") + ")", true);
        String mrz = new String(Der.parse(dg.get(1)).find(0x5F1F).value, StandardCharsets.US_ASCII);
        hasil.put("MRZ chip sama dengan halaman data", mrz.equals(printed) && Dokumen.digitsValid(mrz));

        // Chip Authentication dulu: gagal kalau chip tidak memegang kunci privat yang cocok dengan DG14.
        byte[] ifdX = Eac.chipAuth(ch, sm, Eac.caPoint(dg.get(14)));
        String cvca = new String(Der.parseAll(read(ch, sm, 0x011C)).get(0).value, StandardCharsets.US_ASCII);
        hasil.put("Chip Authentication (chip asli, kunci sesi baru)", true);
        Eac.Hierarchy eac = Eac.load(dir.resolve("data/pki-eac"), Kunci.fromEnv());
        if (!cvca.equals(eac.cvca().name())) {
            throw new CardException("Chip mempercayai CVCA lain: " + cvca);
        }
        Eac.terminalAuth(ch, sm, eac, ifdX);
        hasil.put("Terminal Authentication (alat pembaca berizin)", true);
        dg.put(3, read(ch, sm, 0x0103));
        System.out.println("      EAC berhasil, sidik jari DG3 terbaca: " + dg.get(3).length + " byte");

        X509Certificate csca = Dokumen.x509(Files.readAllBytes(dir.resolve("data/pki/csca.cer")));
        String signer = "-";
        try {
            signer = Dokumen.passiveAuth(sod, dg, csca).getSubjectX500Principal().getName();
            hasil.put("Passive Authentication (data asli)", true);
        } catch (SecurityException e) {
            System.out.println("      " + e.getMessage());
            hasil.put("Passive Authentication (data asli)", false);
        }

        hasil.put("Protokol akses tidak diturunkan (DG14)", Dokumen.accessInfoSigned(access, dg.get(14)));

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
        Files.writeString(out.resolve("hasil-tap.html"), html(mrz, foto, Eac.fingerImage(dg.get(3)), hasil, signer, ms));
        System.out.println("[6] " + (gagal == 0 ? "PASPOR DITERIMA" : "PASPOR DITOLAK") + " dalam " + ms
                + " ms; laporan: " + out.resolve("hasil-tap.html"));
    }

    private static String sandi(Properties p, int jenis) {
        return jenis == Pace.CAN ? can(p) : Dokumen.mrzInfo(Dokumen.mrz(p));
    }

    /** Dibaca tanpa SELECT aplikasi, langsung setelah kartu menyala, seperti alat pembaca paspor asli. */
    private static byte[] cardAccess(CardChannel ch) throws CardException {
        expect("SELECT MF", ch.transmit(new CommandAPDU(0x00, 0xA4, 0x00, 0x0C, Dokumen.hex("3F00"))).getSW(), 0x9000);
        expect("SELECT EF.CardAccess",
                ch.transmit(new CommandAPDU(0x00, 0xA4, 0x02, 0x0C, Dokumen.hex("011C"))).getSW(), 0x9000);
        ResponseAPDU r = ch.transmit(new CommandAPDU(0x00, 0xB0, 0, 0, 200));
        expect("Baca EF.CardAccess", r.getSW(), 0x9000);
        return r.getData();
    }

    private static byte[] read(CardChannel ch, Pace sm, int fid) throws Exception {
        ResponseAPDU r = sm.send(ch, 0xA4, 0x02, 0x0C, new byte[] {(byte) (fid >> 8), (byte) fid}, 0);
        if (r.getSW() != 0x9000) {
            throw new CardException(String.format("SELECT file %04X gagal: %s", fid, Pace.sw(r.getSW())));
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

    private static byte[] chunk(CardChannel ch, Pace sm, int off, int n) throws Exception {
        ResponseAPDU r = sm.send(ch, 0xB0, off >> 8, off & 0xFF, null, n);
        if (r.getSW() != 0x9000 || r.getData().length == 0) {
            throw new CardException("READ BINARY di " + off + " gagal: " + Pace.sw(r.getSW()));
        }
        return r.getData();
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String html(String mrz, byte[] foto, byte[] jari, Map<String, Boolean> hasil, String signer, long ms) {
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
                img.f{width:128px;height:160px}dl{display:grid;grid-template-columns:auto 1fr;gap:4px 18px;margin:0;flex:1;min-width:300px}dt{color:#5a6875}dd{margin:0}
                pre{background:#f4f6f8;padding:12px;overflow-x:auto;font-size:15px}ul{list-style:none;padding:0}</style><main>
                <h1 class="%s">%s</h1><div>Data spesimen untuk latihan, bukan dokumen perjalanan.</div>
                <div class="g"><img alt="Foto dari chip (DG2)" src="data:image/jpeg;base64,%s"><img class="f" alt="Pola sidik jari buatan (DG3)" src="data:image/jpeg;base64,%s"><dl>%s</dl></div>
                <ul>%s</ul><pre>%s
                %s</pre></main></html>
                """.formatted(ok ? "ok" : "no", ok ? "Paspor diterima" : "Paspor ditolak",
                Base64.getEncoder().encodeToString(foto), Base64.getEncoder().encodeToString(jari), a, b, esc(mrz.substring(0, 44)), esc(l));
    }

    // ------------------------------------------------------------------ UJI

    private static void uji(CardChannel ch, Properties p, Path dir, Path props) throws Exception {
        contohIcao();
        String info = sandi(p, Pace.MRZ);
        System.out.println("Kontrol akses di kartu");
        check("EF.CardAccess terbaca tanpa SELECT aplikasi", Arrays.equals(cardAccess(ch), Dokumen.cardAccess()));
        expect("SELECT applet", select(ch).getSW(), 0x9000);
        sw(ch, "SELECT DG1 tanpa PACE ditolak", new CommandAPDU(0x00, 0xA4, 0x02, 0x0C, Dokumen.hex("0101")), 0x6982);
        sw(ch, "READ BINARY DG1 lewat SFI tanpa PACE ditolak", new CommandAPDU(0x00, 0xB0, 0x81, 0, 8), 0x6982);
        sw(ch, "Secure messaging tanpa sesi ditolak", new CommandAPDU(0x0C, 0xB0, 0, 0, Dokumen.hex("9701048E080000000000000000"), 256), 0x6982);
        sw(ch, "BAC: GET CHALLENGE tidak ada lagi", new CommandAPDU(0x00, 0x84, 0, 0, 8), 0x6D00);
        sw(ch, "BAC: EXTERNAL AUTHENTICATE tidak ada lagi", new CommandAPDU(0x00, 0x82, 0, 0, new byte[40], 40), 0x6D00);
        sw(ch, "Kanal perso tertutup setelah dikunci", new CommandAPDU(0x80, 0x50, 0, 0, new byte[8], 256), 0x6D00);
        sw(ch, "Buat file setelah dikunci ditolak", new CommandAPDU(0x80, 0xE0, 0, 0, Dokumen.hex("01030010")), 0x6D00);

        System.out.println("PACE");
        check("Langkah PACE tanpa MSE ditolak", Pace.step(ch, 0x10).getSW() == 0x6985);
        expect("MSE", Pace.start(ch, Pace.MRZ).getSW(), 0x9000);
        check("Langkah PACE yang dilompati ditolak",
                Pace.step(ch, 0x00, Der.tlv(0x85, new byte[8])).getSW() == 0x6985);
        expect("MSE", Pace.start(ch, Pace.MRZ).getSW(), 0x9000);
        byte[] z1 = Pace.step(ch, 0x10).getData();
        byte[] luar = Pace.encode(Pace.P256.g());
        luar[64] ^= 1;
        check("Titik di luar kurva ditolak", Pace.step(ch, 0x10, Der.tlv(0x81, luar)).getSW() != 0x9000);
        expect("MSE", Pace.start(ch, Pace.MRZ).getSW(), 0x9000);
        check("Nonce berbeda setiap kali", !Arrays.equals(z1, Pace.step(ch, 0x10).getData()));
        check("PACE dengan MRZ salah ditolak",
                salah(ch, Pace.MRZ, (info.charAt(0) == 'X' ? "Y" : "X") + info.substring(1)).contains("6300"));
        Pace.authenticate(ch, Pace.CAN, can(p));
        check("PACE dengan CAN berhasil", true);
        String canSalah = can(p).equals("000000") ? "111111" : "000000";
        boolean semua = true;
        for (int i = 0; i < 10; i++) {
            semua &= salah(ch, Pace.CAN, canSalah).contains("6300");
        }
        check("10 kali CAN salah semuanya ditolak", semua);
        check("Setelah itu CAN yang benar pun ditangguhkan (SW 6983)", salah(ch, Pace.CAN, can(p)).contains("6983"));
        Pace sm = Pace.authenticate(ch, Pace.MRZ, info);
        check("MRZ tetap bisa dipakai saat CAN ditangguhkan", true);
        Pace.authenticate(ch, Pace.CAN, can(p));
        check("CAN pulih setelah PACE dengan MRZ", true);

        sm = Pace.authenticate(ch, Pace.MRZ, info);
        expect("SELECT aplikasi", sm.send(ch, 0xA4, 0x04, 0x0C, AID, 0).getSW(), 0x9000);
        boolean hilang = sm.send(ch, 0xA4, 0x02, 0x0C, Dokumen.hex("0104"), 0).getSW() == 0x6A82;
        check("File tidak ada: SW 6A82, balasan " + (sm.lastProtected ? "ber-MAC" : "tanpa MAC (data dibuang platform)"), hilang);
        byte[] sod = read(ch, sm, 0x011D);
        Map<Integer, byte[]> dg = new TreeMap<>();
        for (Map.Entry<Integer, int[]> e : DG.entrySet()) {
            if (e.getKey() != 3) {
                dg.put(e.getKey(), read(ch, sm, e.getValue()[1]));
            }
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

        ujiEac(ch, info, dg, Eac.load(dir.resolve("data/pki-eac"), Kunci.fromEnv()));

        System.out.println("Kunci sendiri");
        Properties pabrik = props(props);
        check("Versi kunci kartu milik sendiri", identify(ch)[0] == Kunci.VERSI);
        try {
            Scp03.open(ch, key(pabrik, "enc"), key(pabrik, "mac"));
            check("Kunci pabrik tidak bisa membuka kartu lagi", false);
        } catch (CardException e) {
            check("Kunci pabrik tidak bisa membuka kartu lagi", true);
        }
        Kunci orangLain = Kunci.random();
        try {
            Dokumen.pki(dir.resolve("data/pki"), orangLain);
            check("Kunci CSCA di disk tidak terbuka tanpa kunci induk", false);
        } catch (javax.crypto.AEADBadTagException e) {
            check("Kunci CSCA di disk tidak terbuka tanpa kunci induk", true);
        }
        byte[] a = orangLain.card("enc", new byte[10], 16);
        byte[] b = orangLain.card("enc", new byte[] {1, 0, 0, 0, 0, 0, 0, 0, 0, 0}, 16);
        check("Kunci tiap kartu berbeda", !Arrays.equals(a, b));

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
        Dokumen.Pki lain = Dokumen.pki(tmp, orangLain);
        check("Paspor bertanda tangan CSCA lain ditolak", tertolak(Dokumen.sod(dg, lain.ds()), dg, csca));
        for (String n : List.of("csca.key.enc", "csca.cer", "ds.key.enc", "ds.cer")) {
            Files.delete(tmp.resolve(n));
        }
        Files.delete(tmp);
        System.out.println(gagal == 0 ? "SEMUA TES LULUS" : gagal + " TES GAGAL");
    }

    private static Pace sesi(CardChannel ch, String info) throws Exception {
        Pace sm = Pace.authenticate(ch, Pace.MRZ, info);
        expect("SELECT aplikasi", sm.send(ch, 0xA4, 0x04, 0x0C, AID, 0).getSW(), 0x9000);
        return sm;
    }

    private static int pilihDg3(CardChannel ch, Pace sm) throws Exception {
        return sm.send(ch, 0xA4, 0x02, 0x0C, Dokumen.hex("0103"), 0).getSW();
    }

    private static void ujiEac(CardChannel ch, String info, Map<Integer, byte[]> dg, Eac.Hierarchy h) throws Exception {
        System.out.println("EAC dan sidik jari");
        byte[] ca = Eac.caPoint(dg.get(14));
        java.time.LocalDate hari = java.time.LocalDate.now();
        byte[][] sah = h.chain(hari);
        String cvca = h.cvca().name();
        String dv = h.dv().name();

        Pace sm = sesi(ch, info);
        check("DG3 tanpa EAC ditolak", pilihDg3(ch, sm) == 0x6982);
        check("DG3 lewat SFI tanpa EAC ditolak", sm.send(ch, 0xB0, 0x83, 0, null, 8).getSW() == 0x6982);
        check("Sertifikat sebelum Chip Authentication ditolak", Eac.present(ch, sm, cvca, sah[0]) == 0x6985);
        byte[] x = Eac.chipAuth(ch, sm, ca);
        check("Kunci sesi baru dipakai setelah Chip Authentication", read(ch, sm, 0x0101).length == dg.get(1).length);
        check("DG3 dengan Chip Authentication saja ditolak", pilihDg3(ch, sm) == 0x6982);
        check("Bukti tanpa sertifikat ditolak", Eac.prove(ch, sm, h.is(), x) == 0x6A88);

        Eac.Hierarchy palsu = Eac.Hierarchy.create();
        check("Sertifikat dari CVCA palsu ditolak", Eac.present(ch, sm, cvca, palsu.chain(hari)[0]) == 0x6300);
        check("CVCA langsung mengesahkan alat pembaca ditolak",
                Eac.present(ch, sm, cvca, Eac.cert(h.cvca(), h.is(), Eac.IS | Eac.DG3, hari, hari.plusDays(9))) == 0x6300);
        check("Sertifikat kedaluwarsa ditolak",
                Eac.present(ch, sm, cvca, Eac.cert(h.cvca(), h.dv(), Eac.DV | Eac.DG3, hari.minusDays(60), hari.minusDays(1))) == 0x6300);
        byte[] ubah = sah[0].clone();
        ubah[ubah.length - 1] ^= 1;
        check("Sertifikat yang diubah ditolak", Eac.present(ch, sm, cvca, ubah) == 0x6300);
        boolean aman = true;
        for (int n : new int[] {1, 5, 20, 70, 120, 200}) {
            aman &= Eac.present(ch, sm, cvca, Arrays.copyOf(sah[0], n)) == 0x6A80;
        }
        check("Sertifikat terpotong ditolak dengan rapi", aman);

        check("Sertifikat DV sah diterima", Eac.present(ch, sm, cvca, sah[0]) == 0x9000);
        check("DV mengesahkan DV lain ditolak",
                Eac.present(ch, sm, dv, Eac.cert(h.dv(), h.dv(), Eac.DV | Eac.DG3, hari, hari.plusDays(9))) == 0x6300);
        expect("DV", Eac.present(ch, sm, cvca, sah[0]), 0x9000);
        check("Sertifikat alat pembaca sah diterima", Eac.present(ch, sm, dv, sah[1]) == 0x9000);
        check("Bukti dengan kunci alat lain ditolak",
                Eac.prove(ch, sm, new Eac.Holder(h.is().name(), palsu.is().key(), palsu.is().pub()), x) == 0x6300);
        check("DG3 tetap tertutup setelah bukti gagal", pilihDg3(ch, sm) == 0x6982);
        check("Bukti alat pembaca sah diterima", Eac.prove(ch, sm, h.is(), x) == 0x9000);
        byte[] jari = read(ch, sm, 0x0103);
        check("DG3 terbaca setelah EAC lengkap", jari.length > 1000);
        dg.put(3, jari);

        sm = sesi(ch, info);
        check("Izin DG3 hilang di sesi baru", pilihDg3(ch, sm) == 0x6982);
        x = Eac.chipAuth(ch, sm, ca);
        expect("DV", Eac.present(ch, sm, cvca, sah[0]), 0x9000);
        expect("IS", Eac.present(ch, sm, dv, Eac.cert(h.dv(), h.is(), Eac.IS, hari, hari.plusDays(9))), 0x9000);
        expect("TA", Eac.prove(ch, sm, h.is(), x), 0x9000);
        check("Alat pembaca sah tanpa hak sidik jari ditolak", pilihDg3(ch, sm) == 0x6982);

        sm = sesi(ch, info);
        byte[] salinan = Eac.Holder.create("X").pub();
        Eac.chipAuth(ch, sm, salinan);
        boolean gagalBaca = false;
        try {
            gagalBaca = sm.send(ch, 0xA4, 0x02, 0x0C, Dokumen.hex("0101"), 0).getSW() == 0x6988;
        } catch (CardException e) {
            gagalBaca = true;
        }
        check("Chip dengan kunci CA berbeda dari DG14 terdeteksi", gagalBaca);
    }

    private static String salah(CardChannel ch, int jenis, String sandi) throws Exception {
        try {
            Pace.authenticate(ch, jenis, sandi);
            return "berhasil";
        } catch (CardException e) {
            return e.getMessage();
        }
    }

    /** Doc 9303-11 Lampiran G.1 (kurva brainpoolP256r1, AES-128, password MRZ). */
    private static void contohIcao() throws Exception {
        System.out.println("Contoh hitung PACE ICAO Doc 9303-11 Lampiran G.1");
        Pace.Curve c = Pace.curve("A9FB57DBA1EEA9BC3E660A909D838D726E3BF623D52620282013481D1F6E5377",
                "7D5A0975FC2C3057EEF67530417AFFE7FB8055C126DC5C6CE94A4B44F330B5D9",
                "26DC5C6CE94A4B44F330B5D9BBD77CBF958416295CF7E1CE6BCCDC18FF8C07B6",
                "A9FB57DBA1EEA9BC3E660A909D838D718C397AA3B561A6F7901E0E82974856A7",
                "8BD2AEB9CB7E57CB2C4B482FFC81B7AFB9DE27E1E3BD23C23A4453BD9ACE3262",
                "547EF835C3DAC4FD97F8461A14611DC9C27745132DED8E545C1D54C72F046997");
        byte[] kpi = Pace.passwordKey(Pace.MRZ, "T22000129364081251010318");
        check("Kunci password", Arrays.equals(kpi, Dokumen.hex("89DED1B26624EC1E634C1989302849DD")));
        byte[] s = Pace.aes(Cipher.DECRYPT_MODE, kpi, new byte[16], Dokumen.hex("95A3A016522EE98D01E76CB6B98B42C3"));
        check("Nonce", Arrays.equals(s, Dokumen.hex("3F00C4D39D153F2B2A214A078D899B22")));
        java.math.BigInteger d = new java.math.BigInteger("7F4EF07B9EA82FD78AD689B38D0BC78CF21F249D953BC46F4C6E19259C010F99", 16);
        java.math.BigInteger[] g2 = c.add(c.mul(new java.math.BigInteger(1, s), c.g()), c.mul(d, c.point(Dokumen.hex(
                "04824FBA91C9CBE26BEF53A0EBE7342A3BF178CEA9F45DE0B70AA601651FBA3F5730D8C879AAA9C9F73991E61B58F4D52EB87A0A0C709A49DC63719363CCD13C54"))));
        check("Titik basis baru", Arrays.equals(Pace.encode(g2), Dokumen.hex(
                "048CED63C91426D4F0EB1435E7CB1D74A46723A0AF21C89634F65A9AE87A9265E28C879506743F8611AC33645C5B985C80B5F09A0B83407C1B6A4D857AE76FE522")));
        byte[] k = Dokumen.hex("28768D20701247DAE81804C9E780EDE582A9996DB4A315020B2733197DB84925");
        check("Kunci sesi enkripsi", Arrays.equals(Pace.kdf(k, 1), Dokumen.hex("F5F0E35C0D7161EE6724EE513A0D9A7F")));
        byte[] ksMac = Pace.kdf(k, 2);
        check("Kunci sesi MAC", Arrays.equals(ksMac, Dokumen.hex("FE251C7858B356B24514B3BD5F4297D1")));
        check("Token alat pembaca", Arrays.equals(Pace.token(ksMac, Dokumen.hex(
                "049E880F842905B8B3181F7AF7CAA9F0EFB743847F44A306D2D28C1D9EC65DF6DB7764B22277A2EDDC3C265A9F018F9CB852E111B768B326904B59A0193776F094")),
                Dokumen.hex("C2B0BD78D94BA866")));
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
        check(name + " (" + Pace.sw(got) + ")", got == want);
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
            throw new CardException(name + " gagal: " + Pace.sw(sw));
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
