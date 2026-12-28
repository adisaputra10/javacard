package id.training.kartu.inti;

import java.io.ByteArrayOutputStream;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Satu tombol di layar applet dinamis. Ditulis pengguna dalam teks:
 *
 * <pre>
 * [Tambah]
 * kepala=80100000
 * data={Bilangan 1:angka2}{Bilangan 2:angka2}
 * le=2
 * balasan=angka
 * </pre>
 */
public record Perintah(String nama, byte[] kepala, List<Bagian> data, Integer le, String balasan, String dahului) {
    private static final Pattern BAGIAN = Pattern.compile("\\{([^:{}]+):(angka[1-8]|hex|teks)\\}|((?:[0-9A-Fa-f]{2})+)");
    private static final List<String> BALASAN = List.of("hex", "angka", "angka-bertanda", "teks");

    /** Isian (nama dan jenis) atau byte tetap. */
    public record Bagian(String nama, String jenis, byte[] tetap) {
    }

    /** Membaca semua perintah. Kunci sebelum bagian pertama, misalnya nama=, masuk ke umum. */
    public static List<Perintah> urai(String teks, Map<String, String> umum) {
        List<Perintah> out = new ArrayList<>();
        String nama = null;
        Map<String, String> isi = new LinkedHashMap<>();
        int no = 0;
        for (String b : (teks + "\n[]").split("\\R")) {
            no++;
            String s = b.strip();
            if (s.isEmpty() || s.startsWith("#")) {
                continue;
            }
            if (s.startsWith("[") && s.endsWith("]")) {
                if (nama != null) {
                    out.add(buat(nama, isi));
                }
                nama = s.substring(1, s.length() - 1).strip();
                isi = new LinkedHashMap<>();
                continue;
            }
            int i = s.indexOf('=');
            if (i < 1) {
                throw new IllegalArgumentException("Baris " + no + " bukan kunci=nilai: " + s);
            }
            (nama == null ? umum : isi).put(s.substring(0, i).strip(), s.substring(i + 1).strip());
        }
        for (Perintah p : out) {
            if (p.dahului != null && out.stream().noneMatch(q -> q.nama.equals(p.dahului) && q.dahului == null)) {
                throw new IllegalArgumentException(
                        "[" + p.nama + "] dahului harus menunjuk perintah lain yang tidak punya dahului: " + p.dahului);
            }
        }
        return out;
    }

    private static Perintah buat(String nama, Map<String, String> isi) {
        for (String k : isi.keySet()) {
            if (!List.of("kepala", "data", "le", "balasan", "dahului").contains(k)) {
                throw salah(nama, "kunci tidak dikenal: " + k);
            }
        }
        if (nama.isEmpty()) {
            throw salah(nama, "nama perintah kosong");
        }
        String k = isi.getOrDefault("kepala", "").replaceAll("\\s", "");
        if (!k.matches("[0-9A-Fa-f]{8}")) {
            throw salah(nama, "kepala harus 4 byte heksadesimal (CLA INS P1 P2)");
        }
        List<Bagian> data = new ArrayList<>();
        // Spasi di luar kurung kurawal boleh untuk kerapian.
        String d = isi.getOrDefault("data", "").replaceAll("\\s+(?![^{]*\\})", "");
        Matcher m = BAGIAN.matcher(d);
        int p = 0;
        while (p < d.length()) {
            if (!m.find(p) || m.start() != p) {
                throw salah(nama, "data tidak dikenal mulai dari: " + d.substring(p));
            }
            data.add(m.group(3) != null ? new Bagian(null, null, Kripto.hex(m.group(3))) : new Bagian(m.group(1).strip(), m.group(2), null));
            p = m.end();
        }
        Integer le = null;
        if (isi.containsKey("le")) {
            if (!isi.get("le").matches("\\d{1,3}") || Integer.parseInt(isi.get("le")) > 256 || Integer.parseInt(isi.get("le")) == 0) {
                throw salah(nama, "le harus 1 sampai 256");
            }
            le = Integer.valueOf(isi.get("le"));
        }
        String b = isi.getOrDefault("balasan", "hex");
        if (!BALASAN.contains(b)) {
            throw salah(nama, "balasan harus salah satu dari " + String.join(", ", BALASAN));
        }
        return new Perintah(nama, Kripto.hex(k), data, le, b, isi.get("dahului"));
    }

    private static IllegalArgumentException salah(String nama, String pesan) {
        return new IllegalArgumentException("[" + nama + "] " + pesan);
    }

    public List<Bagian> isian() {
        return data.stream().filter(b -> b.nama != null).toList();
    }

    /** APDU lengkap; nilai diurutkan seperti isian(). */
    public byte[] apdu(List<String> nilai) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        int i = 0;
        for (Bagian b : data) {
            o.writeBytes(b.tetap != null ? b.tetap : sandikan(b, nilai.get(i++).strip()));
        }
        byte[] d = o.toByteArray();
        if (d.length > 255) {
            throw salah(nama, "data lebih dari 255 byte");
        }
        return Der.cat(kepala, d.length == 0 ? d : Der.cat(new byte[] {(byte) d.length}, d),
                le == null ? new byte[0] : new byte[] {le.byteValue()});
    }

    private static byte[] sandikan(Bagian b, String s) {
        switch (b.jenis) {
        case "teks":
            return s.getBytes(StandardCharsets.UTF_8);
        case "hex":
            String h = s.replaceAll("\\s", "");
            if (!h.matches("([0-9A-Fa-f]{2})*")) {
                throw salah(b.nama, "harus heksadesimal dengan jumlah angka genap");
            }
            return Kripto.hex(h);
        default:
            int n = b.jenis.charAt(5) - '0';
            if (!s.matches("-?\\d{1,20}")) {
                throw salah(b.nama, "harus bilangan bulat");
            }
            BigInteger v = new BigInteger(s);
            BigInteger batas = BigInteger.ONE.shiftLeft(8 * n);
            if (v.compareTo(batas) >= 0 || v.compareTo(batas.shiftRight(1).negate()) < 0) {
                throw salah(b.nama, "tidak muat dalam " + n + " byte");
            }
            byte[] r = new byte[n];
            for (int i = n - 1; i >= 0; i--) {
                r[i] = v.byteValue();
                v = v.shiftRight(8);
            }
            return r;
        }
    }

    public String tafsir(byte[] d) {
        if (d.length == 0) {
            return "";
        }
        return switch (balasan) {
            case "angka" -> new BigInteger(1, d).toString();
            case "angka-bertanda" -> new BigInteger(d).toString();
            case "teks" -> new String(d, StandardCharsets.UTF_8);
            default -> Kripto.hex(d);
        };
    }
}
