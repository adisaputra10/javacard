package id.training.kartu.inti;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;

import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;

/** Pengelolaan isi kartu lewat ISD: ambil alih kunci, hapus paket, muat CAP, dan pasang applet. */
public final class GlobalPlatform {
    private static final byte[] ISD = Kripto.hex("A000000151000000");

    /** Kunci kartu ENC, MAC, dan DEK. */
    public record KunciKartu(byte[] enc, byte[] mac, byte[] dek) {
        /** Membaca kunci pabrik dari berkas properties berisi nama ..._scp03enc_.., ..mac_.., ..dek_... */
        public static KunciKartu dari(Path berkas) throws IOException {
            Properties p = new Properties();
            try (var in = Files.newInputStream(berkas)) {
                p.load(in);
            }
            return new KunciKartu(cari(p, "enc"), cari(p, "mac"), cari(p, "dek"));
        }

        private static byte[] cari(Properties p, String jenis) {
            for (String n : p.stringPropertyNames()) {
                if (n.contains("_scp03" + jenis + "_")) {
                    return Kripto.hex(p.getProperty(n).trim());
                }
            }
            throw new IllegalArgumentException("Kunci " + jenis + " tidak ada di berkas kunci pabrik");
        }
    }

    private final CardChannel ch;
    private final KunciKartu kunci;

    private GlobalPlatform(CardChannel ch, KunciKartu kunci) {
        this.ch = ch;
        this.kunci = kunci;
    }

    /** Memilih ISD lalu membaca versi kunci (byte 0) dan identitas kartu (10 byte). */
    public static byte[] kenali(CardChannel ch) throws Exception {
        pilih(ch, ISD);
        return Scp03.identify(ch);
    }

    public static boolean kunciSendiri(byte[] id) {
        return (id[0] & 0xFF) == Kunci.VERSI;
    }

    /** Memakai kunci milik sendiri. Kunci pabrik (boleh null kalau kartu sudah diambil alih) diganti permanen. */
    public static GlobalPlatform ambilAlih(CardChannel ch, Kunci induk, KunciKartu pabrik) throws Exception {
        byte[] id = kenali(ch);
        byte[] kartu = Arrays.copyOfRange(id, 1, 11);
        boolean sendiri = kunciSendiri(id);
        if (!sendiri && pabrik == null) {
            throw new CardException("Kartu masih memakai kunci pabrik; berkas kunci pabrik belum dipilih");
        }
        // Panjang kunci kartu mengikuti kunci pabriknya; kalau kunci pabrik tidak diketahui, coba keduanya.
        int[] panjang = !sendiri ? new int[] {pabrik.enc.length}
                : pabrik != null && pabrik.enc.length == 16 ? new int[] {16, 32} : new int[] {32, 16};
        CardException salah = null;
        for (int n : panjang) {
            KunciKartu baru = new KunciKartu(induk.card("enc", kartu, n), induk.card("mac", kartu, n), induk.card("dek", kartu, n));
            if (!sendiri) {
                int lama = id[0] & 0xFF;
                Scp03.open(ch, pabrik.enc, pabrik.mac)
                        .putKeys(lama == 0xFF ? 0 : lama, Kunci.VERSI, pabrik.dek, baru.enc, baru.mac, baru.dek);
                return new GlobalPlatform(ch, baru);
            }
            try {
                Scp03.open(ch, baru.enc, baru.mac);
                return new GlobalPlatform(ch, baru);
            } catch (CardException e) {
                salah = e;
                pilih(ch, ISD);
            }
        }
        throw salah;
    }

    /**
     * Membuka kartu tanpa mengganti kuncinya: kunci milik sendiri kalau kartu sudah diambil alih, selain itu
     * kunci dari berkas. Dipakai untuk memasang dan menghapus applet biasa.
     */
    public static GlobalPlatform buka(CardChannel ch, Kunci induk, KunciKartu berkas) throws Exception {
        byte[] id = kenali(ch);
        if (kunciSendiri(id) && induk != null) {
            try {
                return ambilAlih(ch, induk, berkas);
            } catch (CardException e) {
                if (berkas == null) {
                    throw e;
                }
                pilih(ch, ISD); // versi kuncinya kebetulan sama; coba kunci dari berkas
            }
        }
        if (berkas == null) {
            throw new CardException("Pilih berkas kunci kartu dulu");
        }
        GlobalPlatform gp = new GlobalPlatform(ch, berkas);
        gp.kanal();
        return gp;
    }

    /** Kanal aman ke aplikasi yang sedang dipilih. */
    public Scp03 kanal() throws Exception {
        return Scp03.open(ch, kunci.enc, kunci.mac);
    }

    private Scp03 kanalIsd() throws Exception {
        pilih(ch, ISD);
        return kanal();
    }

    /** Menghapus paket beserta semua instance-nya. Mengembalikan false kalau paket tidak ada. */
    public boolean hapus(byte[] paket) throws Exception {
        int sw = kanalIsd().send(0xE4, 0, 0x80, Der.tlv(0x4F, paket)).getSW();
        if (sw == 0x6A88 || sw == 0x6A82) {
            return false;
        }
        harus("Hapus paket", sw);
        return true;
    }

    public void muat(BerkasCap cap) throws Exception {
        byte[] isi = Der.tlv(0xC4, cap.isiMuat());
        Scp03 sc = kanalIsd();
        harus("INSTALL [for load]", sc.send(0xE6, 0x02, 0, Der.cat(lv(cap.paket()), lv(ISD), new byte[3])).getSW());
        int blok = 0;
        for (int off = 0; off < isi.length; off += Scp03.MAX_DATA) {
            int akhir = Math.min(isi.length, off + Scp03.MAX_DATA);
            harus("LOAD blok " + blok, sc.send(0xE8, akhir == isi.length ? 0x80 : 0, blok & 0xFF,
                    Arrays.copyOfRange(isi, off, akhir)).getSW());
            blok++;
        }
    }

    /** Hanya satu applet di kartu yang boleh menjadi pilihan otomatis (utama). */
    public void pasang(byte[] paket, byte[] kelas, byte[] instance, boolean utama) throws Exception {
        pasang(paket, kelas, instance, utama, new byte[0]);
    }

    /** parameter diteruskan ke install() applet, tanpa tag C9. */
    public void pasang(byte[] paket, byte[] kelas, byte[] instance, boolean utama, byte[] parameter) throws Exception {
        harus("INSTALL [for install]", kanalIsd().send(0xE6, 0x0C, 0, Der.cat(lv(paket), lv(kelas), lv(instance),
                new byte[] {1, (byte) (utama ? 0x04 : 0)}, lv(Der.tlv(0xC9, parameter)), new byte[1])).getSW());
    }

    private static byte[] lv(byte[] a) {
        return Der.cat(new byte[] {(byte) a.length}, a);
    }

    private static void pilih(CardChannel ch, byte[] aid) throws CardException {
        ResponseAPDU r = ch.transmit(new CommandAPDU(0x00, 0xA4, 0x04, 0x00, aid, 256));
        harus("SELECT pengelola kartu", r.getSW());
    }

    private static void harus(String apa, int sw) throws CardException {
        if (sw != 0x9000) {
            throw new CardException(apa + " gagal: " + Kripto.sw(sw));
        }
    }
}
