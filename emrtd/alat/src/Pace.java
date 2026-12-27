import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;
import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;

/** Sisi alat pembaca: PACE ECDH-GM AES-128 dan secure messaging AES (ICAO Doc 9303-11). */
final class Pace {
    static final String OID = "0.4.0.127.0.7.2.2.4.2.2";
    static final int PARAM_P256 = 12;
    static final int MRZ = 1;
    static final int CAN = 2;

    /** Kurva y^2 = x^3 + ax + b mod p. Alat pembaca latihan: aritmetika ini tidak berwaktu tetap. */
    record Curve(BigInteger p, BigInteger a, BigInteger b, BigInteger n, BigInteger[] g) {
        BigInteger[] add(BigInteger[] u, BigInteger[] v) {
            if (u == null) {
                return v;
            }
            if (v == null) {
                return u;
            }
            BigInteger m;
            if (u[0].equals(v[0])) {
                if (u[1].add(v[1]).mod(p).signum() == 0) {
                    return null;
                }
                m = u[0].pow(2).multiply(BigInteger.valueOf(3)).add(a).multiply(u[1].shiftLeft(1).modInverse(p));
            } else {
                m = v[1].subtract(u[1]).multiply(v[0].subtract(u[0]).mod(p).modInverse(p));
            }
            BigInteger x = m.pow(2).subtract(u[0]).subtract(v[0]).mod(p);
            return new BigInteger[] {x, m.multiply(u[0].subtract(x)).subtract(u[1]).mod(p)};
        }

        BigInteger[] mul(BigInteger k, BigInteger[] q) {
            BigInteger[] r = null;
            for (int i = k.bitLength() - 1; i >= 0; i--) {
                r = add(r, r);
                if (k.testBit(i)) {
                    r = add(r, q);
                }
            }
            return r;
        }

        BigInteger[] point(byte[] w) {
            if (w.length != 65 || w[0] != 4) {
                throw new SecurityException("Format titik kurva salah");
            }
            BigInteger x = new BigInteger(1, Arrays.copyOfRange(w, 1, 33));
            BigInteger y = new BigInteger(1, Arrays.copyOfRange(w, 33, 65));
            if (x.compareTo(p) >= 0 || y.compareTo(p) >= 0
                    || y.pow(2).subtract(x.pow(3)).subtract(a.multiply(x)).subtract(b).mod(p).signum() != 0) {
                throw new SecurityException("Titik tidak berada di kurva");
            }
            return new BigInteger[] {x, y};
        }

        BigInteger scalar() {
            return new BigInteger(320, new SecureRandom()).mod(n.subtract(BigInteger.ONE)).add(BigInteger.ONE);
        }
    }

    static final Curve P256 = curve("FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFF",
            "FFFFFFFF00000001000000000000000000000000FFFFFFFFFFFFFFFFFFFFFFFC",
            "5AC635D8AA3A93E7B3EBBD55769886BC651D06B0CC53B0F63BCE3C3E27D2604B",
            "FFFFFFFF00000000FFFFFFFFFFFFFFFFBCE6FAADA7179E84F3B9CAC2FC632551",
            "6B17D1F2E12C4247F8BCE6E563A440F277037D812DEB33A0F4A13945D898C296",
            "4FE342E2FE1A7F9B8EE7EB4A7C0F9E162BCE33576B315ECECBB6406837BF51F5");

    static Curve curve(String p, String a, String b, String n, String x, String y) {
        return new Curve(new BigInteger(p, 16), new BigInteger(a, 16), new BigInteger(b, 16), new BigInteger(n, 16),
                new BigInteger[] {new BigInteger(x, 16), new BigInteger(y, 16)});
    }

    private byte[] ksEnc;
    private byte[] ksMac;
    /** X kunci sementara chip di PACE; identitas chip pada Terminal Authentication. */
    byte[] chipId;
    private final byte[] ssc = new byte[16];
    /** Apakah balasan terakhir dilindungi MAC. */
    boolean lastProtected;

    private Pace(byte[] ksEnc, byte[] ksMac) {
        this.ksEnc = ksEnc;
        this.ksMac = ksMac;
    }

    // ---------------------------------------------------------------- FUNGSI DASAR

    static String sw(int sw) {
        return String.format("SW %04X", sw);
    }

    static byte[] pad(byte[] d, int block) {
        byte[] r = Arrays.copyOf(d, (d.length / block + 1) * block);
        r[d.length] = (byte) 0x80;
        return r;
    }

    static byte[] unpad(byte[] d) {
        int i = d.length - 1;
        while (i > 0 && d[i] == 0) {
            i--;
        }
        if (d[i] != (byte) 0x80) {
            throw new IllegalStateException("Padding salah");
        }
        return Arrays.copyOf(d, i);
    }

    static byte[] aes(int mode, byte[] k, byte[] iv, byte[] d) throws Exception {
        Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
        c.init(mode, new SecretKeySpec(k, "AES"), new IvParameterSpec(iv));
        return c.doFinal(d);
    }

    static byte[] kdf(byte[] k, int counter) throws Exception {
        return Arrays.copyOf(MessageDigest.getInstance("SHA-1")
                .digest(Der.cat(k, new byte[] {0, 0, 0, (byte) counter})), 16);
    }

    /** Kunci password: MRZ di-hash dulu, CAN dipakai apa adanya. */
    static byte[] passwordKey(int type, String secret) throws Exception {
        byte[] s = secret.getBytes(StandardCharsets.US_ASCII);
        return kdf(type == MRZ ? MessageDigest.getInstance("SHA-1").digest(s) : s, 3);
    }

    static byte[] fixed(BigInteger v) {
        byte[] b = v.toByteArray();
        byte[] r = new byte[32];
        int n = Math.min(32, b.length);
        System.arraycopy(b, b.length - n, r, 32 - n, n);
        return r;
    }

    static byte[] encode(BigInteger[] q) {
        return Der.cat(new byte[] {4}, fixed(q[0]), fixed(q[1]));
    }

    static byte[] token(byte[] ksMac, byte[] pub) throws Exception {
        return Arrays.copyOf(Scp03.cmac(ksMac, Der.tlv(0x7F49, Der.oid(OID), Der.tlv(0x86, pub))), 8);
    }

    /** Isi EF.CardAccess: satu PACEInfo. */
    static byte[] info() {
        return Der.seq(Der.oid(OID), Der.integer(2), Der.integer(PARAM_P256));
    }

    // ------------------------------------------------------------------------ PACE

    static ResponseAPDU start(CardChannel ch, int type) throws CardException {
        return ch.transmit(new CommandAPDU(0x00, 0x22, 0xC1, 0xA4, Der.cat(
                Der.tlv(0x80, Der.parse(Der.oid(OID)).value), Der.tlv(0x83, new byte[] {(byte) type}))));
    }

    static ResponseAPDU step(CardChannel ch, int cla, byte[]... data) throws CardException {
        return ch.transmit(new CommandAPDU(cla, 0x86, 0, 0, Der.tlv(0x7C, data), 256));
    }

    private static byte[] value(ResponseAPDU r, int tag, String what) throws CardException {
        if (r.getSW() != 0x9000) {
            throw new CardException(what + " ditolak kartu: " + sw(r.getSW()));
        }
        return Der.parse(r.getData()).find(tag).value;
    }

    static Pace authenticate(CardChannel ch, int type, String secret) throws Exception {
        ResponseAPDU r = start(ch, type);
        if (r.getSW() != 0x9000) {
            throw new CardException("PACE tidak bisa dimulai: " + sw(r.getSW()));
        }
        byte[] z = value(step(ch, 0x10), 0x80, "Nonce PACE");
        BigInteger s = new BigInteger(1, aes(Cipher.DECRYPT_MODE, passwordKey(type, secret), new byte[16], z));

        Curve c = P256;
        BigInteger map = c.scalar();
        byte[] peerMap = value(step(ch, 0x10, Der.tlv(0x81, encode(c.mul(map, c.g())))), 0x82, "Pemetaan PACE");
        BigInteger[] g2 = c.add(c.mul(s, c.g()), c.mul(map, c.point(peerMap)));

        BigInteger d = c.scalar();
        byte[] mine = encode(c.mul(d, g2));
        byte[] peer = value(step(ch, 0x10, Der.tlv(0x83, mine)), 0x84, "Pertukaran kunci PACE");
        if (Arrays.equals(mine, peer)) {
            throw new SecurityException("Kunci publik chip sama dengan kunci alat pembaca");
        }
        byte[] k = fixed(c.mul(d, c.point(peer))[0]);
        Pace p = new Pace(kdf(k, 1), kdf(k, 2));
        byte[] t = value(step(ch, 0x00, Der.tlv(0x85, token(p.ksMac, peer))), 0x86, "Token PACE");
        if (!MessageDigest.isEqual(t, token(p.ksMac, mine))) {
            throw new SecurityException("Token chip salah");
        }
        p.chipId = Arrays.copyOfRange(peer, 1, 33);
        return p;
    }

    /** Pindah ke kunci sesi baru setelah Chip Authentication. */
    void rekey(byte[] k) throws Exception {
        ksEnc = kdf(k, 1);
        ksMac = kdf(k, 2);
        Arrays.fill(ssc, (byte) 0);
    }

    // ------------------------------------------------------------ SECURE MESSAGING

    private void next() {
        for (int i = 15; i >= 0 && ++ssc[i] == 0; i--) {
            // lanjut ke byte berikutnya selama ada simpanan
        }
    }

    private byte[] iv() throws Exception {
        return aes(Cipher.ENCRYPT_MODE, ksEnc, new byte[16], ssc);
    }

    private byte[] mac(byte[] m) throws Exception {
        return Arrays.copyOf(Scp03.cmac(ksMac, pad(Der.cat(ssc, m), 16)), 8);
    }

    CommandAPDU protect(int ins, int p1, int p2, byte[] data, int le) throws Exception {
        byte[] head = {0x0C, (byte) ins, (byte) p1, (byte) p2};
        next();
        byte[] dos = new byte[0];
        if (data != null) {
            dos = Der.tlv(0x87, new byte[] {1}, aes(Cipher.ENCRYPT_MODE, ksEnc, iv(), pad(data, 16)));
        }
        if (le > 0) {
            dos = Der.cat(dos, Der.tlv(0x97, new byte[] {(byte) le}));
        }
        byte[] m = mac(dos.length == 0 ? head : Der.cat(pad(head, 16), dos));
        return new CommandAPDU(0x0C, ins, p1, p2, Der.cat(dos, Der.tlv(0x8E, m)), 256);
    }

    /** Mengirim perintah terlindungi; balasan berisi data terbuka dan SW yang sudah diperiksa MAC-nya. */
    ResponseAPDU send(CardChannel ch, int ins, int p1, int p2, byte[] data, int le) throws Exception {
        ResponseAPDU r = ch.transmit(protect(ins, p1, p2, data, le));
        byte[] body = r.getData();
        lastProtected = body.length > 0;
        if (!lastProtected) {
            // Sebagian platform (termasuk simulator Infineon) membuang data balasan pada SW galat.
            // Applet tetap menaikkan SSC untuk balasan itu. Kalau sesi ternyata ditutup, langkah ini tidak berpengaruh.
            if (r.getSW() == 0x9000) {
                throw new CardException("Balasan tanpa secure messaging");
            }
            next();
            return r;
        }
        byte[] plain = new byte[0];
        byte[] covered = new byte[0];
        byte[] swDo = null;
        byte[] got = null;
        for (Der d : Der.parseAll(body)) {
            if (d.tag == 0x8E) {
                got = d.value;
                break;
            }
            covered = Der.cat(covered, d.raw);
            if (d.tag == 0x87) {
                plain = d.value;
            } else if (d.tag == 0x99) {
                swDo = d.value;
            }
        }
        next();
        if (got == null || swDo == null || !MessageDigest.isEqual(got, mac(covered))) {
            throw new CardException("MAC secure messaging salah");
        }
        if (plain.length > 0) {
            plain = unpad(aes(Cipher.DECRYPT_MODE, ksEnc, iv(), Arrays.copyOfRange(plain, 1, plain.length)));
        }
        return new ResponseAPDU(Der.cat(plain, swDo));
    }
}
