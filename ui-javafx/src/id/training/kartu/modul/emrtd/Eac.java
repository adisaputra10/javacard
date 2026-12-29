package id.training.kartu.modul.emrtd;

import id.training.kartu.inti.Der;
import id.training.kartu.inti.Kripto;
import id.training.kartu.inti.Kunci;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.Signature;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Arrays;

import javax.imageio.ImageIO;
import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;
import javax.smartcardio.ResponseAPDU;

/** EAC versi 1 (BSI TR-03110): sertifikat CV, Chip Authentication, Terminal Authentication, dan DG3. */
final class Eac {
    static final String OID_CA = "0.4.0.127.0.7.2.2.3.2.2";
    static final String OID_CA_256 = "0.4.0.127.0.7.2.2.3.2.4";
    static final String OID_PK = "0.4.0.127.0.7.2.2.1.2";
    static final String OID_TA = "0.4.0.127.0.7.2.2.2";
    static final String OID_TA_ECDSA = "0.4.0.127.0.7.2.2.2.2.3";
    static final String OID_ROLE_IS = "0.4.0.127.0.7.3.1.2.1";
    static final int CVCA = 0xC0;
    static final int DV = 0x80;
    static final int IS = 0x00;
    static final int DG3 = 0x01;

    private Eac() {
    }

    // ------------------------------------------------------------------ KUNCI DAN SERTIFIKAT

    /** Pasangan kunci bernama; pub = titik 04|x|y. */
    record Holder(String name, PrivateKey key, byte[] pub) {
        static Holder create(String name) throws Exception {
            KeyPairGenerator g = KeyPairGenerator.getInstance("EC");
            g.initialize(new ECGenParameterSpec("secp256r1"));
            KeyPair k = g.generateKeyPair();
            ECPublicKey p = (ECPublicKey) k.getPublic();
            return new Holder(name, k.getPrivate(),
                    Pace.encode(new BigInteger[] {p.getW().getAffineX(), p.getW().getAffineY()}));
        }

        byte[] sign(byte[] data) throws Exception {
            Signature s = Signature.getInstance("SHA256withECDSAinP1363Format");
            s.initSign(key);
            s.update(data);
            return s.sign();
        }
    }

    record Hierarchy(Holder cvca, Holder dv, Holder is) {
        static Hierarchy create() throws Exception {
            return new Hierarchy(Holder.create("UTCVCA00001"), Holder.create("UTDV0000001"), Holder.create("UTIS0000001"));
        }

        /** Rantai DV lalu IS, berlaku 90 dan 30 hari. */
        byte[][] chain(LocalDate from) throws Exception {
            return new byte[][] {cert(cvca, dv, DV | DG3, from, from.plusDays(90)), cert(dv, is, IS | DG3, from, from.plusDays(30))};
        }
    }

    /** Kunci dibuat sekali dan disimpan terenkripsi dengan kunci induk. */
    static Hierarchy load(Path dir, Kunci kunci) throws Exception {
        Files.createDirectories(dir);
        if (!Files.exists(dir.resolve("is.pub"))) {
            Hierarchy h = Hierarchy.create();
            save(dir, "cvca", h.cvca, kunci);
            save(dir, "dv", h.dv, kunci);
            save(dir, "is", h.is, kunci);
        }
        return new Hierarchy(read(dir, "cvca", "UTCVCA00001", kunci), read(dir, "dv", "UTDV0000001", kunci),
                read(dir, "is", "UTIS0000001", kunci));
    }

    private static void save(Path dir, String n, Holder h, Kunci kunci) throws Exception {
        Files.write(dir.resolve(n + ".key.enc"), kunci.seal("eac-" + n, h.key.getEncoded()));
        Files.write(dir.resolve(n + ".pub"), h.pub);
    }

    private static Holder read(Path dir, String n, String name, Kunci kunci) throws Exception {
        PrivateKey k = KeyFactory.getInstance("EC").generatePrivate(
                new PKCS8EncodedKeySpec(kunci.open("eac-" + n, Files.readAllBytes(dir.resolve(n + ".key.enc")))));
        return new Holder(name, k, Files.readAllBytes(dir.resolve(n + ".pub")));
    }

    static byte[] ascii(String s) {
        return s.getBytes(StandardCharsets.US_ASCII);
    }

    static byte[] date(LocalDate d) {
        byte[] r = ascii(d.format(DateTimeFormatter.ofPattern("yyMMdd")));
        for (int i = 0; i < 6; i++) {
            r[i] -= '0';
        }
        return r;
    }

    static byte[] cert(Holder issuer, Holder subject, int role, LocalDate from, LocalDate to) throws Exception {
        byte[] body = Der.tlv(0x7F4E, Der.tlv(0x5F29, new byte[] {0}), Der.tlv(0x42, ascii(issuer.name)),
                Der.tlv(0x7F49, Der.oid(OID_TA_ECDSA), Der.tlv(0x86, subject.pub)),
                Der.tlv(0x5F20, ascii(subject.name)),
                Der.tlv(0x7F4C, Der.oid(OID_ROLE_IS), Der.tlv(0x53, new byte[] {(byte) role})),
                Der.tlv(0x5F25, date(from)), Der.tlv(0x5F24, date(to)));
        return Der.cat(body, Der.tlv(0x5F37, issuer.sign(body)));
    }

    /** Data perso titik kepercayaan: panjang nama | nama | kunci publik | tanggal | tanggal akhir CVCA (3 tahun). */
    static byte[] trustPoint(Holder cvca, LocalDate today) {
        return Der.cat(new byte[] {(byte) cvca.name.length()}, ascii(cvca.name), cvca.pub, date(today), date(today.plusYears(3)));
    }

    /** EF.CVCA: nama CVCA yang dipercaya chip, dipadatkan nol sampai 36 byte. */
    static byte[] efCvca(Holder cvca) {
        return Arrays.copyOf(Der.tlv(0x42, ascii(cvca.name)), 36);
    }

    /** SecurityInfo EAC untuk DG14; kunci publik CA ikut ditandatangani lewat SOD. */
    static byte[] infos(byte[] caPoint) {
        return Der.cat(Der.seq(Der.oid(OID_CA), Der.integer(1)),
                Der.seq(Der.oid(OID_PK), Dokumen.spki(caPoint)), Der.seq(Der.oid(OID_TA), Der.integer(1)));
    }

    /** Kunci dan jenis Chip Authentication yang ditawarkan DG14. */
    record ChipAuth(Pace.Kunci kunci, boolean aes256) {
        static ChipAuth dari(byte[] dg14) {
            Pace.Kunci k = null;
            Boolean aes256 = null;
            for (Der d : Der.parse(dg14).child(0).children()) {
                byte[] o = d.child(0).raw;
                if (Arrays.equals(o, Der.oid(OID_PK))) {
                    k = Pace.Kunci.dari(d.child(1));
                } else if (Arrays.equals(o, Der.oid(OID_CA)) || Arrays.equals(o, Der.oid(OID_CA_256))) {
                    aes256 = Arrays.equals(o, Der.oid(OID_CA_256));
                }
            }
            if (k == null || aes256 == null) {
                throw new SecurityException("DG14 tidak memuat Chip Authentication yang didukung (ECDH dengan AES-128 atau AES-256)");
            }
            return new ChipAuth(k, aes256);
        }
    }

    // ------------------------------------------------------------------------------- PROTOKOL

    private static ResponseAPDU ok(ResponseAPDU r, String what) throws CardException {
        if (r.getSW() != 0x9000) {
            throw new CardException(what + " ditolak kartu: " + Kripto.sw(r.getSW()));
        }
        return r;
    }

    /** Chip Authentication. Mengembalikan X kunci sementara alat pembaca, dipakai di Terminal Authentication. */
    static byte[] chipAuth(CardChannel ch, Pace sm, ChipAuth ca) throws Exception {
        String oid = ca.aes256 ? OID_CA_256 : OID_CA;
        Pace.Curve c = ca.kunci.curve();
        ok(sm.send(ch, 0x22, 0x41, 0xA4, Der.tlv(0x80, Der.parse(Der.oid(oid)).value), 0), "MSE Chip Authentication");
        BigInteger d = c.scalar();
        byte[] mine = Pace.encode(c.mul(d, c.g()));
        ok(sm.send(ch, 0x86, 0, 0, Der.tlv(0x7C, Der.tlv(0x80, mine)), 256), "Chip Authentication");
        sm.rekey(Pace.fixed(c.mul(d, c.point(ca.kunci.point()))[0]), ca.aes256);
        return Arrays.copyOfRange(mine, 1, 33);
    }

    static int present(CardChannel ch, Pace sm, String issuer, byte[] cert) throws Exception {
        ResponseAPDU r = sm.send(ch, 0x22, 0x81, 0xB6, Der.tlv(0x83, ascii(issuer)), 0);
        return r.getSW() != 0x9000 ? r.getSW() : sm.send(ch, 0x2A, 0x00, 0xBE, cert, 0).getSW();
    }

    static int prove(CardChannel ch, Pace sm, Holder is, byte[] ifdX) throws Exception {
        ResponseAPDU r = sm.send(ch, 0x22, 0x81, 0xA4, Der.tlv(0x83, ascii(is.name)), 0);
        if (r.getSW() != 0x9000) {
            return r.getSW();
        }
        byte[] rnd = ok(sm.send(ch, 0x84, 0, 0, null, 8), "Tantangan Terminal Authentication").getData();
        return sm.send(ch, 0x82, 0, 0, is.sign(Der.cat(sm.chipId, rnd, ifdX)), 0).getSW();
    }

    static void terminalAuth(CardChannel ch, Pace sm, Hierarchy h, byte[] ifdX) throws Exception {
        byte[][] c = h.chain(LocalDate.now());
        String[] issuer = {h.cvca.name, h.dv.name};
        for (int i = 0; i < 2; i++) {
            int sw = present(ch, sm, issuer[i], c[i]);
            if (sw != 0x9000) {
                throw new CardException("Sertifikat ke-" + (i + 1) + " ditolak kartu: " + Kripto.sw(sw));
            }
        }
        int sw = prove(ch, sm, h.is, ifdX);
        if (sw != 0x9000) {
            throw new CardException("Terminal Authentication ditolak kartu: " + Kripto.sw(sw));
        }
    }

    // ------------------------------------------------------------------------------------ DG3

    /** Pola garis buatan, bukan sidik jari orang. */
    static byte[] pattern() throws Exception {
        BufferedImage im = new BufferedImage(160, 200, BufferedImage.TYPE_BYTE_GRAY);
        for (int y = 0; y < 200; y++) {
            for (int x = 0; x < 160; x++) {
                double dx = x - 80;
                double dy = (y - 110) * 0.8;
                double r = Math.hypot(dx, dy);
                double v = Math.sin(r * 0.75 + 1.6 * Math.sin(Math.atan2(dy, dx) * 2));
                boolean dalam = Math.pow(dx / 74, 2) + Math.pow((y - 100) / 94.0, 2) < 1;
                int g = dalam ? (int) (150 + 90 * v) : 255;
                im.getRaster().setSample(x, y, 0, g);
            }
        }
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        ImageIO.write(im, "jpg", o);
        return o.toByteArray();
    }

    /** DG3: CBEFF berisi satu rekaman sidik jari ISO/IEC 19794-4 (telunjuk kanan, JPEG). */
    static byte[] dg3(byte[] jpeg) {
        ByteBuffer f = ByteBuffer.allocate(32 + 14 + jpeg.length);
        f.put(new byte[] {'F', 'I', 'R', 0, '0', '1', '0', 0}).putShort((short) 0).putInt(f.capacity());
        f.putShort((short) 0).putShort((short) 31).put((byte) 1).put((byte) 1);
        f.putShort((short) 500).putShort((short) 500).putShort((short) 500).putShort((short) 500);
        f.put((byte) 8).put((byte) 3).putShort((short) 0);
        f.putInt(14 + jpeg.length).put((byte) 2).put((byte) 1).put((byte) 1).put((byte) 0).put((byte) 0);
        f.putShort((short) 160).putShort((short) 200).put((byte) 0).put(jpeg);
        byte[] bht = Der.tlv(0xA1, Der.tlv(0x81, Kripto.hex("08")), Der.tlv(0x82, Kripto.hex("09")),
                Der.tlv(0x87, Kripto.hex("0101")), Der.tlv(0x88, Kripto.hex("0007")));
        return Der.tlv(0x63, Der.tlv(0x7F61, Der.integer(1), Der.tlv(0x7F60, bht, Der.tlv(0x5F2E, f.array()))));
    }

    static byte[] fingerImage(byte[] dg3) {
        byte[] f = Der.parse(dg3).find(0x7F61).find(0x7F60).find(0x5F2E).value;
        if (f.length < 46 || f[0] != 'F' || f[1] != 'I' || f[2] != 'R') {
            throw new IllegalArgumentException("Rekaman sidik jari DG3 rusak");
        }
        return Arrays.copyOfRange(f, 46, f.length);
    }
}
