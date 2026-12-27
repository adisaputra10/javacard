import java.nio.ByteBuffer;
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

/** Kanal aman GlobalPlatform SCP03 (mode S8) tingkat C-MAC + C-DECRYPTION untuk perso. */
final class Scp03 {
    /** Data polos terbesar per perintah: 239 + padding = 240, ditambah MAC 8 byte. */
    static final int MAX_DATA = 239;

    private final CardChannel ch;
    private final byte[] sEnc;
    private final byte[] sMac;
    private byte[] chain = new byte[16];
    private int counter = 0;

    private Scp03(CardChannel ch, byte[] sEnc, byte[] sMac) {
        this.ch = ch;
        this.sEnc = sEnc;
        this.sMac = sMac;
    }

    /** Versi kunci (byte 0) dan identitas kartu (10 byte) dari INITIALIZE UPDATE, tanpa autentikasi. */
    static byte[] identify(CardChannel ch) throws Exception {
        ResponseAPDU r = ch.transmit(new CommandAPDU(0x80, 0x50, 0, 0, new byte[8], 256));
        if (r.getSW() != 0x9000 || r.getData().length < 29) {
            throw new CardException("INITIALIZE UPDATE gagal: " + Pace.sw(r.getSW()));
        }
        return Der.cat(new byte[] {r.getData()[10]}, Arrays.copyOf(r.getData(), 10));
    }

    /** Mengganti kunci kartu (PUT KEY, tiga kunci AES sekaligus). dek = kunci DEK yang sedang berlaku. */
    void putKeys(int oldVersion, int newVersion, byte[] dek, byte[]... keys) throws Exception {
        byte[] data = {(byte) newVersion};
        byte[] want = {(byte) newVersion};
        for (byte[] k : keys) {
            byte[] ones = new byte[16];
            Arrays.fill(ones, (byte) 1);
            byte[] kcv = Arrays.copyOf(Pace.aes(Cipher.ENCRYPT_MODE, k, new byte[16], ones), 3);
            byte[] wrapped = Pace.aes(Cipher.ENCRYPT_MODE, dek, new byte[16], k);
            data = Der.cat(data, new byte[] {(byte) 0x88, (byte) (k.length + 1), (byte) k.length}, wrapped,
                    new byte[] {3}, kcv);
            want = Der.cat(want, kcv);
        }
        ResponseAPDU r = send(0xD8, oldVersion, 0x81, data);
        if (r.getSW() != 0x9000) {
            throw new CardException("PUT KEY gagal: " + Pace.sw(r.getSW()));
        }
        if (!Arrays.equals(r.getData(), want)) {
            throw new CardException("Nilai periksa kunci baru tidak cocok");
        }
    }

    static Scp03 open(CardChannel ch, byte[] kEnc, byte[] kMac) throws Exception {
        byte[] host = new byte[8];
        new SecureRandom().nextBytes(host);
        ResponseAPDU r = ch.transmit(new CommandAPDU(0x80, 0x50, 0, 0, host, 256));
        byte[] d = r.getData();
        if (r.getSW() != 0x9000 || d.length < 29) {
            throw new CardException("INITIALIZE UPDATE gagal: " + Pace.sw(r.getSW()));
        }
        if (d[11] != 3) {
            throw new CardException("Kartu memakai SCP0" + d[11] + ", bukan SCP03");
        }
        byte[] ctx = Der.cat(host, Arrays.copyOfRange(d, 13, 21));
        byte[] sMac = kdf(kMac, 6, kMac.length * 8, ctx);
        if (!MessageDigest.isEqual(kdf(sMac, 0, 64, ctx), Arrays.copyOfRange(d, 21, 29))) {
            throw new CardException("Kriptogram kartu salah: kunci perso tidak cocok");
        }
        Scp03 s = new Scp03(ch, kdf(kEnc, 4, kEnc.length * 8, ctx), sMac);
        r = s.transmitMac(0x82, 0x03, 0x00, kdf(sMac, 1, 64, ctx));
        if (r.getSW() != 0x9000) {
            throw new CardException("EXTERNAL AUTHENTICATE gagal: " + Pace.sw(r.getSW()));
        }
        return s;
    }

    ResponseAPDU send(int ins, int p1, int p2, byte[] data) throws Exception {
        counter++;
        byte[] body = data;
        if (data.length > 0) {
            Cipher ecb = Cipher.getInstance("AES/ECB/NoPadding");
            ecb.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(sEnc, "AES"));
            byte[] icv = ecb.doFinal(ByteBuffer.allocate(16).putInt(12, counter).array());
            Cipher cbc = Cipher.getInstance("AES/CBC/NoPadding");
            cbc.init(Cipher.ENCRYPT_MODE, new SecretKeySpec(sEnc, "AES"), new IvParameterSpec(icv));
            body = cbc.doFinal(Pace.pad(data, 16));
        }
        return transmitMac(ins, p1, p2, body);
    }

    private ResponseAPDU transmitMac(int ins, int p1, int p2, byte[] body) throws Exception {
        byte[] head = {(byte) 0x84, (byte) ins, (byte) p1, (byte) p2, (byte) (body.length + 8)};
        chain = cmac(sMac, Der.cat(chain, head, body));
        return ch.transmit(new CommandAPDU(0x84, ins, p1, p2, Der.cat(body, Arrays.copyOf(chain, 8)), 256));
    }

    /** KDF mode counter NIST SP 800-108 dengan AES-CMAC. */
    static byte[] kdf(byte[] key, int constant, int bits, byte[] ctx) throws Exception {
        byte[] out = new byte[0];
        for (int i = 1; out.length < bits / 8; i++) {
            byte[] label = new byte[16];
            label[11] = (byte) constant;
            label[13] = (byte) (bits >> 8);
            label[14] = (byte) bits;
            label[15] = (byte) i;
            out = Der.cat(out, cmac(key, Der.cat(label, ctx)));
        }
        return Arrays.copyOf(out, bits / 8);
    }

    static byte[] cmac(byte[] key, byte[] msg) throws Exception {
        SecretKeySpec k = new SecretKeySpec(key, "AES");
        Cipher ecb = Cipher.getInstance("AES/ECB/NoPadding");
        ecb.init(Cipher.ENCRYPT_MODE, k);
        byte[] sub = dbl(ecb.doFinal(new byte[16]));
        byte[] m = msg;
        if (msg.length == 0 || msg.length % 16 != 0) {
            sub = dbl(sub);
            m = Pace.pad(msg, 16);
        } else {
            m = msg.clone();
        }
        for (int i = 0; i < 16; i++) {
            m[m.length - 16 + i] ^= sub[i];
        }
        Cipher cbc = Cipher.getInstance("AES/CBC/NoPadding");
        cbc.init(Cipher.ENCRYPT_MODE, k, new IvParameterSpec(new byte[16]));
        byte[] c = cbc.doFinal(m);
        return Arrays.copyOfRange(c, c.length - 16, c.length);
    }

    private static byte[] dbl(byte[] b) {
        byte[] r = new byte[16];
        for (int i = 0; i < 16; i++) {
            r[i] = (byte) (b[i] << 1 | (i < 15 ? (b[i + 1] & 0xFF) >> 7 : 0));
        }
        if (b[0] < 0) {
            r[15] ^= (byte) 0x87;
        }
        return r;
    }
}
