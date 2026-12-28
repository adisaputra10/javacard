package id.training.kartu.inti;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Penulis dan pembaca TLV/DER sederhana (tag 1 atau 2 byte). */
public final class Der {
    public final int tag;
    public final byte[] raw;
    public final byte[] value;

    private Der(int tag, byte[] raw, byte[] value) {
        this.tag = tag;
        this.raw = raw;
        this.value = value;
    }

    public static byte[] cat(byte[]... parts) {
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        for (byte[] p : parts) {
            o.writeBytes(p);
        }
        return o.toByteArray();
    }

    public static byte[] tlv(int tag, byte[]... parts) {
        byte[] v = cat(parts);
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        if (tag > 0xFF) {
            o.write(tag >> 8);
        }
        o.write(tag);
        if (v.length < 0x80) {
            o.write(v.length);
        } else if (v.length < 0x100) {
            o.write(0x81);
            o.write(v.length);
        } else if (v.length < 0x10000) {
            o.write(0x82);
            o.write(v.length >> 8);
            o.write(v.length);
        } else {
            throw new IllegalArgumentException("TLV terlalu panjang: " + v.length);
        }
        o.writeBytes(v);
        return o.toByteArray();
    }

    public static byte[] seq(byte[]... parts) {
        return tlv(0x30, parts);
    }

    public static byte[] set(byte[]... parts) {
        return tlv(0x31, parts);
    }

    public static byte[] integer(long v) {
        return tlv(0x02, java.math.BigInteger.valueOf(v).toByteArray());
    }

    public static byte[] oid(String dotted) {
        String[] a = dotted.split("\\.");
        ByteArrayOutputStream o = new ByteArrayOutputStream();
        o.write(Integer.parseInt(a[0]) * 40 + Integer.parseInt(a[1]));
        for (int i = 2; i < a.length; i++) {
            long v = Long.parseLong(a[i]);
            int shift = 56;
            while (shift > 0 && (v >> shift) == 0) {
                shift -= 7;
            }
            for (; shift > 0; shift -= 7) {
                o.write((int) ((v >> shift) & 0x7F) | 0x80);
            }
            o.write((int) (v & 0x7F));
        }
        return tlv(0x06, o.toByteArray());
    }

    public static Der parse(byte[] b) {
        List<Der> l = parseAll(b);
        if (l.size() != 1) {
            throw new IllegalArgumentException("Diharapkan satu TLV, ada " + l.size());
        }
        return l.get(0);
    }

    public static List<Der> parseAll(byte[] b) {
        List<Der> out = new ArrayList<>();
        int p = 0;
        while (p < b.length) {
            int start = p;
            int tag = b[p++] & 0xFF;
            if ((tag & 0x1F) == 0x1F) {
                tag = tag << 8 | (b[p++] & 0xFF);
            }
            int len = b[p++] & 0xFF;
            if (len > 0x80) {
                int n = len & 0x7F;
                len = 0;
                for (int i = 0; i < n; i++) {
                    len = len << 8 | (b[p++] & 0xFF);
                }
            }
            if (len < 0 || p + len > b.length) {
                throw new IllegalArgumentException("TLV rusak pada posisi " + start);
            }
            out.add(new Der(tag, Arrays.copyOfRange(b, start, p + len), Arrays.copyOfRange(b, p, p + len)));
            p += len;
        }
        return out;
    }

    public List<Der> children() {
        return parseAll(value);
    }

    public Der child(int i) {
        return children().get(i);
    }

    /** Anak pertama dengan tag tertentu. */
    public Der find(int t) {
        for (Der d : children()) {
            if (d.tag == t) {
                return d;
            }
        }
        throw new IllegalArgumentException("Tag tidak ditemukan: " + Integer.toHexString(t));
    }
}
