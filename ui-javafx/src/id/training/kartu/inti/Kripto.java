package id.training.kartu.inti;

import java.util.Arrays;
import java.util.HexFormat;

import javax.crypto.Cipher;
import javax.crypto.spec.IvParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** Fungsi dasar yang dipakai semua modul: AES, CMAC, padding, dan heksadesimal. */
public final class Kripto {
    private Kripto() {
    }

    public static byte[] hex(String s) {
        return HexFormat.of().parseHex(s);
    }

    public static String hex(byte[] b) {
        return HexFormat.of().withUpperCase().formatHex(b);
    }

    public static String sw(int sw) {
        return String.format("SW %04X", sw);
    }

    public static byte[] pad(byte[] d, int block) {
        byte[] r = Arrays.copyOf(d, (d.length / block + 1) * block);
        r[d.length] = (byte) 0x80;
        return r;
    }

    public static byte[] unpad(byte[] d) {
        int i = d.length - 1;
        while (i > 0 && d[i] == 0) {
            i--;
        }
        if (d[i] != (byte) 0x80) {
            throw new IllegalStateException("Padding salah");
        }
        return Arrays.copyOf(d, i);
    }

    public static byte[] aes(int mode, byte[] k, byte[] iv, byte[] d) throws Exception {
        Cipher c = Cipher.getInstance("AES/CBC/NoPadding");
        c.init(mode, new SecretKeySpec(k, "AES"), new IvParameterSpec(iv));
        return c.doFinal(d);
    }

    public static byte[] cmac(byte[] key, byte[] msg) throws Exception {
        SecretKeySpec k = new SecretKeySpec(key, "AES");
        Cipher ecb = Cipher.getInstance("AES/ECB/NoPadding");
        ecb.init(Cipher.ENCRYPT_MODE, k);
        byte[] sub = dbl(ecb.doFinal(new byte[16]));
        byte[] m = msg;
        if (msg.length == 0 || msg.length % 16 != 0) {
            sub = dbl(sub);
            m = Kripto.pad(msg, 16);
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
