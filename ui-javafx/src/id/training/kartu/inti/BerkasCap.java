package id.training.kartu.inti;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;
import java.util.zip.ZipOutputStream;

/** Isi berkas CAP yang diperlukan untuk memasang applet: AID paket, AID kelas applet, dan komponennya. */
public final class BerkasCap {
    /** Urutan muat komponen menurut spesifikasi Java Card VM. Descriptor tidak dikirim ke kartu. */
    private static final List<String> URUTAN = List.of("Header", "Directory", "Import", "Applet", "Class", "Method",
            "StaticField", "Export", "ConstantPool", "RefLocation");
    private static final int MAKS = 4_000_000;

    private final byte[] paket;
    private final String versi;
    private final List<byte[]> kelas = new ArrayList<>();
    private final Map<String, byte[]> komponen = new LinkedHashMap<>();
    private final Map<String, byte[]> entri = new LinkedHashMap<>();

    public static BerkasCap baca(Path f) throws IOException {
        if (Files.size(f) > MAKS) {
            throw new IOException("Berkas terlalu besar untuk CAP: " + f.getFileName());
        }
        try {
            return new BerkasCap(Files.readAllBytes(f));
        } catch (IndexOutOfBoundsException e) {
            throw new IOException("Berkas CAP rusak: " + f.getFileName());
        }
    }

    private BerkasCap(byte[] zip) throws IOException {
        int total = 0;
        try (ZipInputStream z = new ZipInputStream(new ByteArrayInputStream(zip))) {
            for (ZipEntry e; (e = z.getNextEntry()) != null;) {
                String n = e.getName().substring(e.getName().lastIndexOf('/') + 1);
                if (n.endsWith(".cap")) {
                    byte[] b = z.readNBytes(MAKS);
                    total += b.length;
                    if (total >= MAKS) {
                        throw new IOException("Isi CAP terlalu besar");
                    }
                    komponen.put(n.substring(0, n.length() - 4), b);
                    entri.put(e.getName(), b);
                }
            }
        }
        byte[] h = komponen.get("Header");
        if (h == null || h.length < 13 || !Arrays.equals(Arrays.copyOfRange(h, 3, 7), Kripto.hex("DECAFFED"))) {
            throw new IOException("Bukan berkas CAP Java Card");
        }
        if ((h[9] & 0x08) != 0) {
            throw new IOException("CAP format extended belum didukung");
        }
        versi = h[11] + "." + h[10];
        paket = aid(h, 12);
        byte[] a = komponen.get("Applet");
        if (a == null || a[3] == 0) {
            throw new IOException("CAP ini pustaka, tidak berisi applet");
        }
        for (int i = 0, p = 4; i < a[3]; i++) {
            byte[] k = aid(a, p);
            kelas.add(k);
            p += 1 + k.length + 2;
        }
    }

    private static byte[] aid(byte[] b, int p) {
        if (b[p] < 5 || b[p] > 16 || p + 1 + b[p] > b.length) {
            throw new IndexOutOfBoundsException();
        }
        return Arrays.copyOfRange(b, p + 1, p + 1 + b[p]);
    }

    public byte[] paket() {
        return paket;
    }

    public String versi() {
        return versi;
    }

    public List<byte[]> kelas() {
        return kelas;
    }

    byte[] isiMuat() {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (String k : URUTAN) {
            if (komponen.containsKey(k)) {
                o.writeBytes(komponen.get(k));
            }
        }
        return o.toByteArray();
    }

    /** Menyimpan komponen kartu saja. Berkas .class dan info debug, yang mudah dijadikan kode sumber lagi, dibuang. */
    public void simpanRingkas(Path f) throws IOException {
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(f))) {
            for (Map.Entry<String, byte[]> e : entri.entrySet()) {
                if (!e.getKey().endsWith("/Debug.cap")) {
                    z.putNextEntry(new ZipEntry(e.getKey()));
                    z.write(e.getValue());
                }
            }
        }
    }
}
