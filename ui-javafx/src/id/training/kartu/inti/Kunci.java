package id.training.kartu.inti;

import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.Arrays;

import javax.crypto.Cipher;
import javax.crypto.Mac;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/**
 * Kunci milik penerbit sendiri. Semua diturunkan dari satu kunci induk 32 byte yang tidak pernah
 * ditulis polos ke disk (skrip PowerShell membungkusnya dengan DPAPI Windows).
 */
public final class Kunci {
    /** Versi kunci kartu milik penerbit; versi lain berarti masih kunci pabrik. */
    public static final int VERSI = 0x30;

    private final byte[] master;

    public Kunci(byte[] master) {
        if (master.length != 32) {
            throw new IllegalArgumentException("Kunci induk harus 32 byte");
        }
        this.master = master.clone();
    }

    public static Kunci fromEnv() {
        String h = System.getenv("EMRTD_MASTER");
        if (h == null) {
            throw new IllegalStateException("Kunci induk belum disiapkan; jalankan lewat jalankan.ps1");
        }
        return new Kunci(Kripto.hex(h));
    }

    public static Kunci random() {
        byte[] b = new byte[32];
        new SecureRandom().nextBytes(b);
        return new Kunci(b);
    }

    private byte[] derive(String label, byte[] context) throws Exception {
        Mac m = Mac.getInstance("HmacSHA256");
        m.init(new SecretKeySpec(master, "HmacSHA256"));
        m.update(label.getBytes(StandardCharsets.US_ASCII));
        m.update((byte) 0);
        return m.doFinal(context);
    }

    /** Kunci kartu ENC, MAC, atau DEK: berbeda untuk setiap kartu (diversifikasi memakai identitas kartu). */
    public byte[] card(String kind, byte[] cardId, int length) throws Exception {
        return Arrays.copyOf(derive("kartu-" + kind, cardId), length);
    }

    public byte[] seal(String name, byte[] data) throws Exception {
        byte[] iv = new byte[12];
        new SecureRandom().nextBytes(iv);
        return Der.cat(iv, gcm(Cipher.ENCRYPT_MODE, name, iv, data));
    }

    public byte[] open(String name, byte[] sealed) throws Exception {
        return gcm(Cipher.DECRYPT_MODE, name, Arrays.copyOf(sealed, 12), Arrays.copyOfRange(sealed, 12, sealed.length));
    }

    private byte[] gcm(int mode, String name, byte[] iv, byte[] data) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(mode, new SecretKeySpec(derive("simpan", new byte[0]), "AES"), new GCMParameterSpec(128, iv));
        c.updateAAD(name.getBytes(StandardCharsets.UTF_8));
        return c.doFinal(data);
    }
}
