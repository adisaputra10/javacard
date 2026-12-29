package id.training.kartu.modul.emrtd;

import id.training.kartu.inti.Der;
import id.training.kartu.inti.Kripto;
import id.training.kartu.inti.Kunci;

import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.time.ZoneOffset;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.TreeMap;

import javax.imageio.ImageIO;

/** Pembuat dan pemeriksa isi paspor: MRZ, EF.COM, DG1, DG2, DG14, DG15, EF.CardAccess, dan EF.SOD (LDS 1.7). */
final class Dokumen {
    static final String OID_SIGNED_DATA = "1.2.840.113549.1.7.2";
    static final String OID_LDS_SO = "2.23.136.1.1.1";
    static final String OID_SHA256 = "2.16.840.1.101.3.4.2.1";
    static final String OID_ECDSA_SHA256 = "1.2.840.10045.4.3.2";
    static final String OID_RSA_SHA256 = "1.2.840.113549.1.1.11";
    static final String OID_CONTENT_TYPE = "1.2.840.113549.1.9.3";
    static final String OID_MESSAGE_DIGEST = "1.2.840.113549.1.9.4";

    private Dokumen() {
    }

    // ------------------------------------------------------------------ MRZ

    static char digit(String s) {
        int sum = 0;
        int[] w = {7, 3, 1};
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int v = c == '<' ? 0 : c <= '9' ? c - '0' : c - 'A' + 10;
            sum += v * w[i % 3];
        }
        return (char) ('0' + sum % 10);
    }

    private static String field(Properties p, String key, String pattern) {
        String v = p.getProperty(key, "").trim().toUpperCase();
        if (!v.matches(pattern)) {
            throw new IllegalArgumentException("Isi '" + key + "' tidak sah: " + v);
        }
        return v.replace(' ', '<');
    }

    private static String fill(String s, int n) {
        if (s.length() > n) {
            throw new IllegalArgumentException("Terlalu panjang untuk MRZ: " + s);
        }
        return s + "<".repeat(n - s.length());
    }

    /** MRZ paspor (TD3), 2 baris x 44 huruf, digabung menjadi 88. */
    static String mrz(Properties p) {
        String line1 = fill("P<" + fill(field(p, "negara", "[A-Z]{1,3}"), 3)
                + field(p, "nama_keluarga", "[A-Z ]+") + "<<" + field(p, "nama_depan", "[A-Z ]+"), 44);
        String no = fill(field(p, "nomor", "[A-Z0-9]{1,9}"), 9);
        String dob = field(p, "lahir", "\\d{6}");
        String exp = field(p, "berlaku_sampai", "\\d{6}");
        String pers = fill(field(p, "nomor_pribadi", "[A-Z0-9 ]{0,14}"), 14);
        String a = no + digit(no);
        String b = dob + digit(dob);
        String c = exp + digit(exp) + pers + digit(pers);
        return line1 + a + fill(field(p, "kewarganegaraan", "[A-Z]{1,3}"), 3) + b
                + field(p, "kelamin", "[MF]") + c + digit(a + b + c);
    }

    /** Nomor + lahir + berlaku, masing-masing dengan digit pemeriksa: password PACE. */
    static String mrzInfo(String mrz) {
        String l = mrz.substring(44);
        return l.substring(0, 10) + l.substring(13, 20) + l.substring(21, 28);
    }

    static boolean digitsValid(String mrz) {
        String l = mrz.substring(44);
        return digit(l.substring(0, 9)) == l.charAt(9) && digit(l.substring(13, 19)) == l.charAt(19)
                && digit(l.substring(21, 27)) == l.charAt(27)
                && digit(l.substring(0, 10) + l.substring(13, 20) + l.substring(21, 43)) == l.charAt(43);
    }

    // ----------------------------------------------------------- DATA GROUP

    static byte[] com(int... tags) {
        byte[] list = new byte[tags.length];
        for (int i = 0; i < tags.length; i++) {
            list[i] = (byte) tags[i];
        }
        return Der.tlv(0x60, Der.tlv(0x5F01, "0107".getBytes(StandardCharsets.US_ASCII)),
                Der.tlv(0x5F36, "040000".getBytes(StandardCharsets.US_ASCII)), Der.tlv(0x5C, list));
    }

    static byte[] dg1(String mrz) {
        return Der.tlv(0x61, Der.tlv(0x5F1F, mrz.getBytes(StandardCharsets.US_ASCII)));
    }

    /** Gambar siluet, bukan foto orang. */
    static byte[] silhouette() throws Exception {
        BufferedImage im = new BufferedImage(300, 400, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = im.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setColor(new Color(0xDCE6EE));
        g.fillRect(0, 0, 300, 400);
        g.setColor(new Color(0x5B7288));
        g.fillOval(90, 80, 120, 155);
        g.fillRect(125, 215, 50, 60);
        g.fillOval(30, 255, 240, 260);
        g.setColor(new Color(0x9A2B2B));
        g.setFont(g.getFont().deriveFont(java.awt.Font.BOLD, 28f));
        g.drawString("SPECIMEN", 75, 40);
        g.dispose();
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(im, "jpg", o);
        return o.toByteArray();
    }

    /** DG2: CBEFF berisi rekaman wajah ISO/IEC 19794-5. */
    static byte[] dg2(byte[] jpeg, char sex) throws Exception {
        BufferedImage im = ImageIO.read(new ByteArrayInputStream(jpeg));
        int block = 20 + 12 + jpeg.length;
        ByteBuffer f = ByteBuffer.allocate(14 + block);
        f.put(new byte[] {'F', 'A', 'C', 0, '0', '1', '0', 0});
        f.putInt(14 + block).putShort((short) 1);
        f.putInt(block).putShort((short) 0).put((byte) (sex == 'F' ? 2 : 1)).put(new byte[13]);
        f.put((byte) 1).put((byte) 0).putShort((short) im.getWidth()).putShort((short) im.getHeight());
        f.put((byte) 1).put((byte) 0).putShort((short) 0).putShort((short) 0);
        f.put(jpeg);
        byte[] bht = Der.tlv(0xA1, Der.tlv(0x80, Kripto.hex("0101")), Der.tlv(0x81, Kripto.hex("02")), Der.tlv(0x82, Kripto.hex("00")),
                Der.tlv(0x87, Kripto.hex("0101")), Der.tlv(0x88, Kripto.hex("0008")));
        return Der.tlv(0x75, Der.tlv(0x7F61, Der.integer(1), Der.tlv(0x7F60, bht, Der.tlv(0x5F2E, f.array()))));
    }

    static byte[] photo(byte[] dg2) {
        byte[] fac = Der.parse(dg2).find(0x7F61).find(0x7F60).find(0x5F2E).value;
        if (fac.length < 46 || fac[0] != 'F' || fac[1] != 'A' || fac[2] != 'C') {
            throw new IllegalArgumentException("Rekaman wajah DG2 rusak");
        }
        int points = ByteBuffer.wrap(fac).getShort(18);
        return Arrays.copyOfRange(fac, 46 + 8 * points, fac.length);
    }

    /** EF.CardAccess: dibaca sebelum PACE, jadi belum terlindungi tanda tangan. */
    static byte[] cardAccess() {
        return Der.set(Pace.info());
    }

    /** DG14: salinan PACEInfo yang ditandatangani, Active Authentication ecdsa-plain-SHA256, dan data EAC. */
    static byte[] dg14(byte[] caPoint) {
        return Der.tlv(0x6E, Der.set(Pace.info(), Der.seq(Der.oid("2.23.136.1.1.5"), Der.integer(1),
                Der.oid("0.4.0.127.0.7.1.1.4.1.3")), Eac.infos(caPoint)));
    }

    /** Setiap isi EF.CardAccess harus ada juga di DG14 supaya protokol tidak bisa diturunkan diam-diam. */
    static boolean accessInfoSigned(byte[] cardAccess, byte[] dg14) {
        for (Der a : Der.parse(cardAccess).children()) {
            boolean ada = false;
            for (Der b : Der.parse(dg14).child(0).children()) {
                ada |= Arrays.equals(a.raw, b.raw);
            }
            if (!ada) {
                return false;
            }
        }
        return true;
    }

    /** DG15: kunci publik Active Authentication (P-256) dari titik 04|x|y. */
    static byte[] dg15(byte[] point) {
        return Der.tlv(0x6F, spki(point));
    }

    static byte[] spki(byte[] point) {
        if (point.length != 65 || point[0] != 4) {
            throw new IllegalArgumentException("Titik kunci publik salah");
        }
        return Der.seq(Der.seq(Der.oid("1.2.840.10045.2.1"), Der.oid("1.2.840.10045.3.1.7")),
                Der.tlv(0x03, new byte[] {0}, point));
    }

    // ------------------------------------------------------- PKI DAN EF.SOD

    record Signer(PrivateKey key, X509Certificate cert) {
    }

    record Pki(Signer csca, Signer ds) {
    }

    /** Membuat CSCA dan Document Signer latihan sekali, lalu memakai ulang. */
    static Pki pki(Path dir, Kunci kunci) throws Exception {
        Files.createDirectories(dir);
        if (!Files.exists(dir.resolve("ds.cer"))) {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair ca = g.generateKeyPair();
            KeyPair ds = g.generateKeyPair();
            byte[] caName = name("CSCA Utopia LATIHAN");
            byte[] caId = keyId(ca.getPublic());
            byte[] caCert = cert(caName, caName, ca.getPublic(), ca.getPrivate(), 15,
                    ext("2.5.29.19", true, Der.seq(Der.tlv(0x01, Kripto.hex("FF")), Der.integer(0))),
                    ext("2.5.29.15", true, Kripto.hex("03020106")), ext("2.5.29.14", false, Der.tlv(0x04, caId)));
            byte[] dsCert = cert(caName, name("Document Signer Utopia LATIHAN"), ds.getPublic(), ca.getPrivate(), 11,
                    ext("2.5.29.35", false, Der.seq(Der.tlv(0x80, caId))), ext("2.5.29.15", true, Kripto.hex("03020780")));
            Files.write(dir.resolve("csca.key.enc"), kunci.seal("csca", ca.getPrivate().getEncoded()));
            Files.write(dir.resolve("csca.cer"), caCert);
            Files.write(dir.resolve("ds.key.enc"), kunci.seal("ds", ds.getPrivate().getEncoded()));
            Files.write(dir.resolve("ds.cer"), dsCert);
        }
        return new Pki(load(dir, "csca", kunci), load(dir, "ds", kunci));
    }

    private static Signer load(Path dir, String n, Kunci kunci) throws Exception {
        PrivateKey k = KeyFactory.getInstance("EC")
                .generatePrivate(new PKCS8EncodedKeySpec(kunci.open(n, Files.readAllBytes(dir.resolve(n + ".key.enc")))));
        return new Signer(k, x509(Files.readAllBytes(dir.resolve(n + ".cer"))));
    }

    static X509Certificate x509(byte[] der) throws Exception {
        return (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
    }

    private static byte[] name(String cn) {
        return Der.seq(Der.set(Der.seq(Der.oid("2.5.4.6"), Der.tlv(0x13, "UT".getBytes(StandardCharsets.US_ASCII)))),
                Der.set(Der.seq(Der.oid("2.5.4.3"), Der.tlv(0x0C, cn.getBytes(StandardCharsets.UTF_8)))));
    }

    private static byte[] keyId(PublicKey k) throws Exception {
        return MessageDigest.getInstance("SHA-1").digest(k.getEncoded());
    }

    private static byte[] ext(String oid, boolean critical, byte[] value) {
        return Der.seq(Der.oid(oid), critical ? Der.tlv(0x01, Kripto.hex("FF")) : new byte[0], Der.tlv(0x04, value));
    }

    private static byte[] cert(byte[] issuer, byte[] subject, PublicKey pub, PrivateKey signer, int years,
            byte[]... exts) throws Exception {
        byte[] serial = new byte[8];
        new SecureRandom().nextBytes(serial);
        serial[0] = (byte) (serial[0] & 0x7F | 0x40);
        ZonedDateTime from = ZonedDateTime.now(ZoneOffset.UTC).minusDays(1);
        DateTimeFormatter f = DateTimeFormatter.ofPattern("yyMMddHHmmss'Z'");
        byte[] alg = Der.seq(Der.oid(OID_ECDSA_SHA256));
        byte[] tbs = Der.seq(Der.tlv(0xA0, Der.integer(2)), Der.tlv(0x02, serial), alg, issuer,
                Der.seq(Der.tlv(0x17, from.format(f).getBytes(StandardCharsets.US_ASCII)),
                        Der.tlv(0x17, from.plusYears(years).format(f).getBytes(StandardCharsets.US_ASCII))),
                subject, pub.getEncoded(), Der.tlv(0xA3, Der.seq(exts)));
        return Der.seq(tbs, alg, Der.tlv(0x03, new byte[] {0}, sign(signer, tbs)));
    }

    private static byte[] sign(PrivateKey k, byte[] data) throws Exception {
        Signature s = Signature.getInstance("SHA256withECDSA");
        s.initSign(k);
        s.update(data);
        return s.sign();
    }

    static byte[] sha256(byte[] d) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(d);
    }

    static byte[] sod(Map<Integer, byte[]> dgs, Signer ds) throws Exception {
        byte[] alg = Der.seq(Der.oid(OID_SHA256));
        byte[] hashes = new byte[0];
        for (Map.Entry<Integer, byte[]> e : new TreeMap<>(dgs).entrySet()) {
            hashes = Der.cat(hashes, Der.seq(Der.integer(e.getKey()), Der.tlv(0x04, sha256(e.getValue()))));
        }
        byte[] lds = Der.seq(Der.integer(0), alg, Der.seq(hashes));
        byte[] attrs = Der.cat(Der.seq(Der.oid(OID_CONTENT_TYPE), Der.set(Der.oid(OID_LDS_SO))),
                Der.seq(Der.oid(OID_MESSAGE_DIGEST), Der.set(Der.tlv(0x04, sha256(lds)))));
        byte[] info = Der.seq(Der.integer(1),
                Der.seq(ds.cert.getIssuerX500Principal().getEncoded(),
                        Der.tlv(0x02, ds.cert.getSerialNumber().toByteArray())),
                alg, Der.tlv(0xA0, attrs), Der.seq(Der.oid(OID_ECDSA_SHA256)),
                Der.tlv(0x04, sign(ds.key, Der.set(attrs))));
        byte[] sd = Der.seq(Der.integer(3), Der.set(alg),
                Der.seq(Der.oid(OID_LDS_SO), Der.tlv(0xA0, Der.tlv(0x04, lds))),
                Der.tlv(0xA0, ds.cert.getEncoded()), Der.set(info));
        return Der.tlv(0x77, Der.seq(Der.oid(OID_SIGNED_DATA), Der.tlv(0xA0, sd)));
    }

    private static void need(boolean ok, String msg) {
        if (!ok) {
            throw new SecurityException(msg);
        }
    }

    /**
     * Passive Authentication: rantai CSCA > DS, tanda tangan SOD, lalu hash setiap DG yang dibaca.
     * Melempar SecurityException kalau ada yang tidak cocok; mengembalikan sertifikat DS.
     */
    static X509Certificate passiveAuth(byte[] sod, Map<Integer, byte[]> dgs, List<X509Certificate> dipercaya) throws Exception {
        Der cms = Der.parse(sod).child(0);
        need(Arrays.equals(cms.child(0).raw, Der.oid(OID_SIGNED_DATA)), "SOD bukan SignedData");
        Der sd = cms.child(1).child(0);
        Der encap = sd.child(2);
        need(Arrays.equals(encap.child(0).raw, Der.oid(OID_LDS_SO)), "Isi SOD bukan LDS Security Object");
        byte[] lds = encap.child(1).child(0).value;
        X509Certificate ds = x509(sd.child(3).child(0).raw);

        X509Certificate csca = null;
        boolean dikenal = false;
        for (X509Certificate c : dipercaya) { // beberapa CSCA boleh bernama sama, misalnya setelah pergantian kunci
            if (c.getBasicConstraints() >= 0 && ds.getIssuerX500Principal().equals(c.getSubjectX500Principal())) {
                dikenal = true;
                try {
                    ds.verify(c.getPublicKey());
                    csca = c;
                } catch (java.security.GeneralSecurityException e) {
                    // coba CSCA berikutnya
                }
            }
        }
        need(dikenal, "penerbitnya belum dipercaya: " + ds.getIssuerX500Principal().getName());
        need(csca != null, "Sertifikat DS tidak ditandatangani CSCA tepercaya");
        csca.checkValidity();
        ds.checkValidity();

        Der info = sd.child(4).child(0);
        need(new java.math.BigInteger(info.child(1).child(1).value).equals(ds.getSerialNumber()),
                "SignerInfo menunjuk sertifikat lain");
        Der attrs = info.child(3);
        boolean type = false;
        boolean digest = false;
        for (Der a : attrs.children()) {
            Der v = a.child(1).child(0);
            if (Arrays.equals(a.child(0).raw, Der.oid(OID_CONTENT_TYPE))) {
                type = Arrays.equals(v.raw, Der.oid(OID_LDS_SO));
            } else if (Arrays.equals(a.child(0).raw, Der.oid(OID_MESSAGE_DIGEST))) {
                digest = MessageDigest.isEqual(v.value, sha256(lds));
            }
        }
        need(type && digest, "Atribut tanda tangan SOD tidak cocok");
        byte[] alg = info.child(4).child(0).raw;
        boolean rsa = Arrays.equals(alg, Der.oid(OID_RSA_SHA256));
        need(rsa || Arrays.equals(alg, Der.oid(OID_ECDSA_SHA256)), "Jenis tanda tangan SOD belum didukung");
        Signature s = Signature.getInstance(rsa ? "SHA256withRSA" : "SHA256withECDSA");
        s.initVerify(ds.getPublicKey());
        s.update(Der.set(attrs.value));
        need(s.verify(info.child(5).value), "Tanda tangan SOD salah");

        Map<Integer, byte[]> signed = new TreeMap<>();
        for (Der h : Der.parse(lds).child(2).children()) {
            signed.put((int) h.child(0).value[0], h.child(1).value);
        }
        // DG3 dan DG4 boleh tidak terbaca (butuh EAC), tetapi DG lain wajib lengkap dan tidak boleh ada tambahan.
        java.util.Set<Integer> wajib = new java.util.TreeSet<>(signed.keySet());
        wajib.removeAll(List.of(3, 4));
        need(signed.keySet().containsAll(dgs.keySet()) && dgs.keySet().containsAll(wajib), "Daftar DG berbeda dengan SOD");
        for (Map.Entry<Integer, byte[]> e : dgs.entrySet()) {
            need(MessageDigest.isEqual(signed.get(e.getKey()), sha256(e.getValue())), "Hash DG" + e.getKey() + " tidak cocok");
        }
        return ds;
    }

    static boolean activeAuth(byte[] dg15, byte[] challenge, byte[] sig) throws Exception {
        Pace.Kunci chip = Pace.Kunci.dari(Der.parse(dg15).child(0));
        if (chip.curve() == Pace.BRAINPOOL) {
            return chip.curve().verify(chip.point(), sha256(challenge), sig);
        }
        PublicKey k = KeyFactory.getInstance("EC").generatePublic(new X509EncodedKeySpec(Der.parse(dg15).child(0).raw));
        Signature s = Signature.getInstance("SHA256withECDSAinP1363Format");
        s.initVerify(k);
        s.update(challenge);
        return sig.length == 64 && s.verify(sig);
    }
}
