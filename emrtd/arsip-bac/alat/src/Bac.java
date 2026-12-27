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

/** Sisi alat pembaca: BAC dan secure messaging 3DES (ICAO Doc 9303-11). */
final class Bac {
    private final byte[] ksEnc;
    private final byte[] ksMac;
    private final byte[] ssc;
    /** Apakah balasan terakhir dilindungi MAC. */
    boolean lastProtected;

    Bac(byte[] ksEnc, byte[] ksMac, byte[] ssc) {
        this.ksEnc = ksEnc;
        this.ksMac = ksMac;
        this.ssc = ssc.clone();
    }

    static byte[] seed(String mrzInfo) throws Exception {
        return Arrays.copyOf(MessageDigest.getInstance("SHA-1").digest(mrzInfo.getBytes(StandardCharsets.US_ASCII)), 16);
    }

    static byte[] derive(byte[] seed, int counter) throws Exception {
        byte[] h = MessageDigest.getInstance("SHA-1").digest(Der.cat(seed, new byte[] {0, 0, 0, (byte) counter}));
        byte[] k = Arrays.copyOf(h, 16);
        for (int i = 0; i < 16; i++) {
            k[i] = (byte) ((k[i] & 0xFE) | (~Integer.bitCount(k[i] & 0xFE) & 1));
        }
        return k;
    }

    static byte[] des3(int mode, byte[] k, byte[] data) throws Exception {
        Cipher c = Cipher.getInstance("DESede/CBC/NoPadding");
        c.init(mode, new SecretKeySpec(Der.cat(k, Arrays.copyOf(k, 8)), "DESede"), new IvParameterSpec(new byte[8]));
        return c.doFinal(data);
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

    /** MAC ISO 9797-1 algoritma 3 (retail MAC), padding metode 2. */
    static byte[] mac(byte[] k, byte[] data) throws Exception {
        byte[] d = pad(data, 8);
        Cipher cbc = Cipher.getInstance("DES/CBC/NoPadding");
        cbc.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(k, 0, 8, "DES"), new IvParameterSpec(new byte[8]));
        byte[] all = cbc.doFinal(d);
        byte[] last = Arrays.copyOfRange(all, all.length - 8, all.length);
        Cipher e = Cipher.getInstance("DES/ECB/NoPadding");
        e.init(Cipher.DECRYPT_MODE, new SecretKeySpec(k, 8, 8, "DES"));
        last = e.doFinal(last);
        e.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(k, 0, 8, "DES"));
        return e.doFinal(last);
    }

    static Bac authenticate(CardChannel ch, String mrzInfo) throws Exception {
        byte[] seed = seed(mrzInfo);
        byte[] kEnc = derive(seed, 1);
        byte[] kMac = derive(seed, 2);
        ResponseAPDU r = ch.transmit(new CommandAPDU(0x00, 0x84, 0, 0, 8));
        if (r.getSW() != 0x9000 || r.getData().length != 8) {
            throw new CardException("GET CHALLENGE gagal: " + sw(r.getSW()));
        }
        byte[] rndIc = r.getData();
        byte[] rnd = new byte[24]; // RND.IFD | K.IFD
        new SecureRandom().nextBytes(rnd);
        byte[] rndIfd = Arrays.copyOf(rnd, 8);
        byte[] kIfd = Arrays.copyOfRange(rnd, 8, 24);
        byte[] eIfd = des3(Cipher.ENCRYPT_MODE, kEnc, Der.cat(rndIfd, rndIc, kIfd));
        r = ch.transmit(new CommandAPDU(0x00, 0x82, 0, 0, Der.cat(eIfd, mac(kMac, eIfd)), 40));
        if (r.getSW() != 0x9000) {
            throw new CardException("BAC ditolak kartu: " + sw(r.getSW()));
        }
        byte[] d = r.getData();
        byte[] eIc = Arrays.copyOf(d, 32);
        if (!MessageDigest.isEqual(mac(kMac, eIc), Arrays.copyOfRange(d, 32, 40))) {
            throw new CardException("MAC balasan BAC salah");
        }
        byte[] p = des3(Cipher.DECRYPT_MODE, kEnc, eIc);
        if (!Arrays.equals(Arrays.copyOf(p, 8), rndIc) || !Arrays.equals(Arrays.copyOfRange(p, 8, 16), rndIfd)) {
            throw new CardException("Balasan BAC tidak cocok dengan tantangan");
        }
        byte[] s = new byte[16];
        for (int i = 0; i < 16; i++) {
            s[i] = (byte) (kIfd[i] ^ p[16 + i]);
        }
        return new Bac(derive(s, 1), derive(s, 2),
                Der.cat(Arrays.copyOfRange(rndIc, 4, 8), Arrays.copyOfRange(rndIfd, 4, 8)));
    }

    private void step() {
        for (int i = 7; i >= 0 && ++ssc[i] == 0; i--) {
            // lanjut ke byte berikutnya selama ada simpanan
        }
    }

    CommandAPDU protect(int ins, int p1, int p2, byte[] data, int le) throws Exception {
        byte[] head = {0x0C, (byte) ins, (byte) p1, (byte) p2};
        byte[] dos = new byte[0];
        if (data != null) {
            dos = Der.tlv(0x87, new byte[] {1}, des3(Cipher.ENCRYPT_MODE, ksEnc, pad(data, 8)));
        }
        if (le > 0) {
            dos = Der.cat(dos, Der.tlv(0x97, new byte[] {(byte) le}));
        }
        step();
        byte[] m = mac(ksMac, Der.cat(ssc, pad(head, 8), dos));
        return new CommandAPDU(0x0C, ins, p1, p2, Der.cat(dos, Der.tlv(0x8E, m)), 256);
    }

    /** Mengirim perintah terlindungi; balasan berisi data terbuka dan SW yang sudah diperiksa MAC-nya. */
    ResponseAPDU send(CardChannel ch, int ins, int p1, int p2, byte[] data, int le) throws Exception {
        ResponseAPDU r = ch.transmit(protect(ins, p1, p2, data, le));
        byte[] body = r.getData();
        lastProtected = body.length > 0;
        if (!lastProtected) {
            // Sebagian platform (termasuk simulator Infineon) membuang data balasan pada SW galat.
            // Applet tetap menaikkan SSC untuk balasan itu, kecuali saat sesi memang ditutup.
            int sw = r.getSW();
            if (sw == 0x9000) {
                throw new CardException("Balasan tanpa secure messaging");
            }
            if (sw != 0x6987 && sw != 0x6988 && sw != 0x6982) {
                step();
            }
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
        step();
        if (got == null || swDo == null || !MessageDigest.isEqual(got, mac(ksMac, Der.cat(ssc, covered)))) {
            throw new CardException("MAC secure messaging salah");
        }
        if (plain.length > 0) {
            plain = unpad(des3(Cipher.DECRYPT_MODE, ksEnc, Arrays.copyOfRange(plain, 1, plain.length)));
        }
        return new ResponseAPDU(Der.cat(plain, swDo));
    }

    static String sw(int sw) {
        return String.format("SW %04X", sw);
    }
}
