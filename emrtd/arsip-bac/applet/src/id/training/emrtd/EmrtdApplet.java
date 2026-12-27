package id.training.emrtd;

import javacard.framework.APDU;
import javacard.framework.Applet;
import javacard.framework.ISO7816;
import javacard.framework.ISOException;
import javacard.framework.JCSystem;
import javacard.framework.Util;
import javacard.security.DESKey;
import javacard.security.ECKey;
import javacard.security.ECPublicKey;
import javacard.security.KeyBuilder;
import javacard.security.KeyPair;
import javacard.security.MessageDigest;
import javacard.security.PrivateKey;
import javacard.security.PublicKey;
import javacard.security.RandomData;
import javacard.security.Signature;
import javacardx.crypto.Cipher;

import org.globalplatform.GPSystem;
import org.globalplatform.SecureChannel;

/**
 * Applet eMRTD (ICAO Doc 9303) untuk latihan.
 *
 * Tahap PERSO  : perintah hanya diterima lewat kanal aman GlobalPlatform (C-MAC + C-DECRYPTION).
 * Tahap OPERASI: BAC, secure messaging 3DES, READ BINARY, dan Active Authentication ECDSA P-256.
 * Pindah tahap hanya sekali lewat perintah LOCK dan tidak bisa dibatalkan.
 */
public class EmrtdApplet extends Applet {

    // Perintah perso (CLA 80/84)
    private static final byte INS_INIT_UPDATE = (byte) 0x50;
    private static final byte INS_CREATE_FILE = (byte) 0xE0;
    private static final byte INS_WRITE = (byte) 0xD6;
    private static final byte INS_PUT_DATA = (byte) 0xDA;
    private static final byte INS_GEN_AA_KEY = (byte) 0x46;
    private static final byte P2_MRZ_INFO = (byte) 0x01;
    private static final byte P2_LOCK = (byte) 0xFF;

    // Perintah operasi
    private static final byte INS_EXTERNAL_AUTH = (byte) 0x82;
    private static final byte INS_GET_CHALLENGE = (byte) 0x84;
    private static final byte INS_INTERNAL_AUTH = (byte) 0x88;
    private static final byte INS_SELECT = (byte) 0xA4;
    private static final byte INS_READ_BINARY = (byte) 0xB0;

    private static final short SW_SM_DO_MISSING = (short) 0x6987;
    private static final short SW_SM_DO_INCORRECT = (short) 0x6988;
    private static final short SW_AUTH_FAILED = (short) 0x6300;

    private static final short FID_COM = (short) 0x011E;
    private static final short FID_SOD = (short) 0x011D;
    private static final short FID_DG1 = (short) 0x0101;
    private static final short FID_DG2 = (short) 0x0102;

    private static final byte MAX_FILES = 10;
    private static final short MRZ_INFO_LEN = 24;
    /** Data terbesar per READ BINARY supaya balasan SM muat dalam 256 byte. */
    private static final short MAX_READ = 223;

    // Isi flags (RAM)
    private static final byte F_CHALLENGE = 0;
    private static final byte F_SESSION = 1;
    // Isi cursor (RAM)
    private static final byte C_FILE = 0;

    private static final byte[] EC_P = {
        (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
        (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF };
    private static final byte[] EC_A = {
        (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0, 0, 0,
        0, 0, 0, 0, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
        (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFC };
    private static final byte[] EC_B = {
        0x5A, (byte) 0xC6, 0x35, (byte) 0xD8, (byte) 0xAA, 0x3A, (byte) 0x93, (byte) 0xE7,
        (byte) 0xB3, (byte) 0xEB, (byte) 0xBD, 0x55, 0x76, (byte) 0x98, (byte) 0x86, (byte) 0xBC,
        0x65, 0x1D, 0x06, (byte) 0xB0, (byte) 0xCC, 0x53, (byte) 0xB0, (byte) 0xF6,
        0x3B, (byte) 0xCE, 0x3C, 0x3E, 0x27, (byte) 0xD2, 0x60, 0x4B };
    private static final byte[] EC_G = {
        0x04,
        0x6B, 0x17, (byte) 0xD1, (byte) 0xF2, (byte) 0xE1, 0x2C, 0x42, 0x47,
        (byte) 0xF8, (byte) 0xBC, (byte) 0xE6, (byte) 0xE5, 0x63, (byte) 0xA4, 0x40, (byte) 0xF2,
        0x77, 0x03, 0x7D, (byte) 0x81, 0x2D, (byte) 0xEB, 0x33, (byte) 0xA0,
        (byte) 0xF4, (byte) 0xA1, 0x39, 0x45, (byte) 0xD8, (byte) 0x98, (byte) 0xC2, (byte) 0x96,
        0x4F, (byte) 0xE3, 0x42, (byte) 0xE2, (byte) 0xFE, 0x1A, 0x7F, (byte) 0x9B,
        (byte) 0x8E, (byte) 0xE7, (byte) 0xEB, 0x4A, 0x7C, 0x0F, (byte) 0x9E, 0x16,
        0x2B, (byte) 0xCE, 0x33, 0x57, 0x6B, 0x31, 0x5E, (byte) 0xCE,
        (byte) 0xCB, (byte) 0xB6, 0x40, 0x68, 0x37, (byte) 0xBF, 0x51, (byte) 0xF5 };
    private static final byte[] EC_N = {
        (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, 0, 0, 0, 0,
        (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF,
        (byte) 0xBC, (byte) 0xE6, (byte) 0xFA, (byte) 0xAD, (byte) 0xA7, 0x17, (byte) 0x9E, (byte) 0x84,
        (byte) 0xF3, (byte) 0xB9, (byte) 0xCA, (byte) 0xC2, (byte) 0xFC, 0x63, 0x25, 0x51 };

    // Penyimpanan tetap
    private boolean locked;
    private boolean bacReady;
    private boolean aaReady;
    private final short[] fileIds;
    private final Object[] fileData;
    private byte fileCount;
    private final DESKey bacEnc;
    private final DESKey bacMac;
    private KeyPair aaKey;

    // RAM, terhapus saat applet ditinggalkan
    private final boolean[] flags;
    private final short[] cursor;
    private final byte[] ssc;
    private final byte[] rndIc;
    private final byte[] tmp;
    private final byte[] resp;
    private final DESKey smEnc;
    private final DESKey smMac;

    private final Cipher des;
    private final Signature mac;
    private final MessageDigest sha1;
    private final RandomData random;
    private final Signature ecdsa;

    private EmrtdApplet() {
        fileIds = new short[MAX_FILES];
        fileData = new Object[MAX_FILES];
        bacEnc = (DESKey) KeyBuilder.buildKey(KeyBuilder.TYPE_DES, KeyBuilder.LENGTH_DES3_2KEY, false);
        bacMac = (DESKey) KeyBuilder.buildKey(KeyBuilder.TYPE_DES, KeyBuilder.LENGTH_DES3_2KEY, false);
        smEnc = (DESKey) KeyBuilder.buildKey(KeyBuilder.TYPE_DES_TRANSIENT_DESELECT, KeyBuilder.LENGTH_DES3_2KEY, false);
        smMac = (DESKey) KeyBuilder.buildKey(KeyBuilder.TYPE_DES_TRANSIENT_DESELECT, KeyBuilder.LENGTH_DES3_2KEY, false);

        flags = JCSystem.makeTransientBooleanArray((short) 2, JCSystem.CLEAR_ON_DESELECT);
        cursor = JCSystem.makeTransientShortArray((short) 1, JCSystem.CLEAR_ON_DESELECT);
        ssc = JCSystem.makeTransientByteArray((short) 8, JCSystem.CLEAR_ON_DESELECT);
        rndIc = JCSystem.makeTransientByteArray((short) 8, JCSystem.CLEAR_ON_DESELECT);
        tmp = JCSystem.makeTransientByteArray((short) 80, JCSystem.CLEAR_ON_DESELECT);
        resp = JCSystem.makeTransientByteArray((short) 232, JCSystem.CLEAR_ON_DESELECT);

        des = Cipher.getInstance(Cipher.ALG_DES_CBC_NOPAD, false);
        mac = Signature.getInstance(Signature.ALG_DES_MAC8_ISO9797_1_M2_ALG3, false);
        sha1 = MessageDigest.getInstance(MessageDigest.ALG_SHA, false);
        random = RandomData.getInstance(RandomData.ALG_SECURE_RANDOM);
        ecdsa = Signature.getInstance(Signature.ALG_ECDSA_SHA_256, false);
    }

    public static void install(byte[] bArray, short bOffset, byte bLength) {
        new EmrtdApplet().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
    }

    public void process(APDU apdu) {
        if (selectingApplet()) {
            endSession();
            return;
        }
        if (locked) {
            processOperational(apdu);
        } else {
            processPerso(apdu);
        }
    }

    // ------------------------------------------------------------------ PERSO

    private void processPerso(APDU apdu) {
        byte[] b = apdu.getBuffer();
        SecureChannel sc = GPSystem.getSecureChannel();
        byte ins = b[ISO7816.OFFSET_INS];

        if (ins == INS_INIT_UPDATE || ins == INS_EXTERNAL_AUTH) {
            short n = sc.processSecurity(apdu);
            if (n > 0) {
                apdu.setOutgoingAndSend(ISO7816.OFFSET_CDATA, n);
            }
            return;
        }

        byte need = (byte) (SecureChannel.AUTHENTICATED | SecureChannel.C_DECRYPTION | SecureChannel.C_MAC);
        if ((byte) (sc.getSecurityLevel() & need) != need) {
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
        }
        short total = (short) (receive(apdu) + ISO7816.OFFSET_CDATA);
        short len = (short) (sc.unwrap(b, (short) 0, total) - ISO7816.OFFSET_CDATA);
        if (len < 0) {
            len = 0;
        }

        switch (ins) {
        case INS_CREATE_FILE:
            createFile(b, len);
            break;
        case INS_WRITE:
            writeFile(b, len);
            break;
        case INS_GEN_AA_KEY:
            generateAaKey(apdu);
            break;
        case INS_PUT_DATA:
            if (b[ISO7816.OFFSET_P2] == P2_MRZ_INFO) {
                if (len != MRZ_INFO_LEN) {
                    ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
                }
                sha1.reset();
                sha1.doFinal(b, ISO7816.OFFSET_CDATA, len, tmp, (short) 0);
                deriveKeys(bacEnc, bacMac);
                bacReady = true;
            } else if (b[ISO7816.OFFSET_P2] == P2_LOCK) {
                if (!bacReady || findFile(FID_COM) < 0 || findFile(FID_SOD) < 0
                        || findFile(FID_DG1) < 0 || findFile(FID_DG2) < 0) {
                    ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
                }
                sc.resetSecurity();
                locked = true;
            } else {
                ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
            }
            break;
        default:
            ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }

    /** Data: FID (2) | ukuran (2). File langsung terpilih untuk WRITE. */
    private void createFile(byte[] b, short len) {
        if (len != 4) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        short fid = Util.getShort(b, ISO7816.OFFSET_CDATA);
        short size = Util.getShort(b, (short) (ISO7816.OFFSET_CDATA + 2));
        if (size <= 0) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        if (findFile(fid) >= 0) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        if (fileCount == MAX_FILES) {
            ISOException.throwIt(ISO7816.SW_FILE_FULL);
        }
        byte[] data = new byte[size];
        JCSystem.beginTransaction();
        fileIds[fileCount] = fid;
        fileData[fileCount] = data;
        fileCount++;
        JCSystem.commitTransaction();
        cursor[C_FILE] = fileCount;
    }

    private void writeFile(byte[] b, short len) {
        byte[] data = currentFile();
        short off = Util.getShort(b, ISO7816.OFFSET_P1);
        if (off < 0 || off > data.length || len > (short) (data.length - off)) {
            ISOException.throwIt(ISO7816.SW_WRONG_P1P2);
        }
        Util.arrayCopyNonAtomic(b, ISO7816.OFFSET_CDATA, data, off, len);
    }

    /** Kunci privat dibuat di chip dan tidak pernah keluar; hanya titik publik (65 byte) yang dikirim. */
    private void generateAaKey(APDU apdu) {
        if (aaKey == null) {
            // Bukan new KeyPair(ALG_EC_FP, 256): simulator Infineon menolaknya (NO_SUCH_ALGORITHM).
            PublicKey pub = (PublicKey) KeyBuilder.buildKey(KeyBuilder.TYPE_EC_FP_PUBLIC,
                    KeyBuilder.LENGTH_EC_FP_256, false);
            PrivateKey priv = (PrivateKey) KeyBuilder.buildKey(KeyBuilder.TYPE_EC_FP_PRIVATE,
                    KeyBuilder.LENGTH_EC_FP_256, false);
            setCurve((ECKey) pub);
            setCurve((ECKey) priv);
            aaKey = new KeyPair(pub, priv);
        }
        aaKey.genKeyPair();
        aaReady = true;
        byte[] b = apdu.getBuffer();
        short n = ((ECPublicKey) aaKey.getPublic()).getW(b, (short) 0);
        apdu.setOutgoingAndSend((short) 0, n);
    }

    private static void setCurve(ECKey k) {
        k.setFieldFP(EC_P, (short) 0, (short) EC_P.length);
        k.setA(EC_A, (short) 0, (short) EC_A.length);
        k.setB(EC_B, (short) 0, (short) EC_B.length);
        k.setG(EC_G, (short) 0, (short) EC_G.length);
        k.setR(EC_N, (short) 0, (short) EC_N.length);
        k.setK((short) 1);
    }

    // ---------------------------------------------------------------- OPERASI

    private void processOperational(APDU apdu) {
        byte[] b = apdu.getBuffer();
        if ((byte) (b[ISO7816.OFFSET_CLA] & 0x0C) == 0x0C) {
            processSecureMessaging(apdu);
            return;
        }
        // Perintah polos mengakhiri sesi aman.
        if (flags[F_SESSION]) {
            endSession();
        }
        switch (b[ISO7816.OFFSET_INS]) {
        case INS_GET_CHALLENGE:
            random.generateData(rndIc, (short) 0, (short) 8);
            flags[F_CHALLENGE] = true;
            Util.arrayCopyNonAtomic(rndIc, (short) 0, b, (short) 0, (short) 8);
            apdu.setOutgoingAndSend((short) 0, (short) 8);
            break;
        case INS_EXTERNAL_AUTH:
            mutualAuthenticate(apdu);
            break;
        case INS_SELECT:
        case INS_READ_BINARY:
        case INS_INTERNAL_AUTH:
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
            break;
        default:
            ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }

    /** BAC, Doc 9303-11 bagian 4.3. */
    private void mutualAuthenticate(APDU apdu) {
        byte[] b = apdu.getBuffer();
        if (receive(apdu) != 40) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        if (!flags[F_CHALLENGE]) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        flags[F_CHALLENGE] = false; // tantangan hanya berlaku sekali

        short d = ISO7816.OFFSET_CDATA;
        mac.init(bacMac, Signature.MODE_VERIFY);
        if (!mac.verify(b, d, (short) 32, b, (short) (d + 32), (short) 8)) {
            ISOException.throwIt(SW_AUTH_FAILED);
        }
        des.init(bacEnc, Cipher.MODE_DECRYPT);
        des.doFinal(b, d, (short) 32, tmp, (short) 0); // RND.IFD | RND.IC | K.IFD
        if (Util.arrayCompare(tmp, (short) 8, rndIc, (short) 0, (short) 8) != 0) {
            ISOException.throwIt(SW_AUTH_FAILED);
        }
        random.generateData(tmp, (short) 32, (short) 16); // K.IC

        // Balasan: E(RND.IC | RND.IFD | K.IC) | MAC
        Util.arrayCopyNonAtomic(rndIc, (short) 0, b, (short) 0, (short) 8);
        Util.arrayCopyNonAtomic(tmp, (short) 0, b, (short) 8, (short) 8);
        Util.arrayCopyNonAtomic(tmp, (short) 32, b, (short) 16, (short) 16);
        des.init(bacEnc, Cipher.MODE_ENCRYPT);
        des.doFinal(b, (short) 0, (short) 32, b, (short) 0);
        mac.init(bacMac, Signature.MODE_SIGN);
        mac.sign(b, (short) 0, (short) 32, b, (short) 32);

        // SSC = 4 byte akhir RND.IC | 4 byte akhir RND.IFD; benih kunci sesi = K.IFD xor K.IC
        Util.arrayCopyNonAtomic(rndIc, (short) 4, ssc, (short) 0, (short) 4);
        Util.arrayCopyNonAtomic(tmp, (short) 4, ssc, (short) 4, (short) 4);
        for (short i = 0; i < 16; i++) {
            tmp[i] = (byte) (tmp[(short) (16 + i)] ^ tmp[(short) (32 + i)]);
        }
        deriveKeys(smEnc, smMac);
        cursor[C_FILE] = 0;
        flags[F_SESSION] = true;
        apdu.setOutgoingAndSend((short) 0, (short) 40);
    }

    private void processSecureMessaging(APDU apdu) {
        byte[] b = apdu.getBuffer();
        if (!flags[F_SESSION]) {
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
        }
        short end = (short) (ISO7816.OFFSET_CDATA + receive(apdu));
        short p = ISO7816.OFFSET_CDATA;
        short encOff = 0;
        short encLen = 0;
        short le = -1;
        short macOff = 0;
        short macInput = 0;

        while (p < end) {
            byte tag = b[p++];
            if (p >= end) {
                smError(SW_SM_DO_INCORRECT);
            }
            short l = (short) (b[p++] & 0xFF);
            if (l == 0x81 && p < end) {
                l = (short) (b[p++] & 0xFF);
            } else if (l >= 0x80) {
                smError(SW_SM_DO_INCORRECT);
            }
            if (l > (short) (end - p)) {
                smError(SW_SM_DO_INCORRECT);
            }
            if (tag == (byte) 0x87) {
                // 01 | kriptogram kelipatan 8
                if (l < 9 || b[p] != 0x01 || (short) ((l - 1) & 7) != 0) {
                    smError(SW_SM_DO_INCORRECT);
                }
                encOff = (short) (p + 1);
                encLen = (short) (l - 1);
            } else if (tag == (byte) 0x97 && l == 1) {
                le = (short) (b[p] & 0xFF);
                if (le == 0) {
                    le = 256;
                }
            } else if (tag == (byte) 0x8E && l == 8) {
                macOff = p;
                macInput = (short) (p - 2 - ISO7816.OFFSET_CDATA);
                if ((short) (p + l) != end) {
                    smError(SW_SM_DO_INCORRECT);
                }
            } else {
                smError(SW_SM_DO_INCORRECT);
            }
            p += l;
        }
        if (macOff == 0) {
            smError(SW_SM_DO_MISSING);
        }

        incrementSsc();
        mac.init(smMac, Signature.MODE_VERIFY);
        mac.update(ssc, (short) 0, (short) 8);
        boolean ok;
        if (macInput > 0) {
            Util.arrayFillNonAtomic(tmp, (short) 0, (short) 8, (byte) 0);
            Util.arrayCopyNonAtomic(b, (short) 0, tmp, (short) 0, (short) 4);
            tmp[4] = (byte) 0x80;
            mac.update(tmp, (short) 0, (short) 8);
            ok = mac.verify(b, ISO7816.OFFSET_CDATA, macInput, b, macOff, (short) 8);
        } else {
            ok = mac.verify(b, (short) 0, (short) 4, b, macOff, (short) 8);
        }
        if (!ok) {
            smError(SW_SM_DO_INCORRECT);
        }

        short len = 0;
        if (encLen > 0) {
            des.init(smEnc, Cipher.MODE_DECRYPT);
            des.doFinal(b, encOff, encLen, b, encOff);
            len = encLen;
            do {
                len--;
            } while (len > 0 && b[(short) (encOff + len)] == 0);
            if (b[(short) (encOff + len)] != (byte) 0x80) {
                smError(SW_SM_DO_INCORRECT);
            }
        }

        short sw = ISO7816.SW_NO_ERROR;
        short out = 0;
        try {
            out = dispatch(b, encOff, len, le);
        } catch (ISOException e) {
            sw = e.getReason();
        }
        sendProtected(apdu, out, sw);
    }

    /** Menjalankan perintah yang sudah dibuka; hasil ditulis ke resp. */
    private short dispatch(byte[] b, short off, short len, short le) {
        switch (b[ISO7816.OFFSET_INS]) {
        case INS_SELECT:
            if (b[ISO7816.OFFSET_P1] != 0x02 || b[ISO7816.OFFSET_P2] != 0x0C) {
                ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
            }
            if (len != 2) {
                ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            }
            cursor[C_FILE] = 0;
            cursor[C_FILE] = (short) (requireFile(Util.getShort(b, off)) + 1);
            return 0;
        case INS_READ_BINARY:
            return readBinary(b, le);
        case INS_INTERNAL_AUTH:
            if (!aaReady) {
                ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
            }
            if (len != 8) {
                ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            }
            ecdsa.init(aaKey.getPrivate(), Signature.MODE_SIGN);
            ecdsa.sign(b, off, len, tmp, (short) 0);
            // Doc 9303-11 meminta format polos r | s, bukan DER.
            short next = copyDerInteger(tmp, (short) 2, resp, (short) 0);
            copyDerInteger(tmp, next, resp, (short) 32);
            return 64;
        default:
            ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
            return 0;
        }
    }

    private short readBinary(byte[] b, short le) {
        if (le < 0) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        short off;
        byte p1 = b[ISO7816.OFFSET_P1];
        if (p1 < 0) { // bit 8 = pilih file lewat SFI
            cursor[C_FILE] = (short) (requireFile((short) (0x0100 | (p1 & 0x1F))) + 1);
            off = (short) (b[ISO7816.OFFSET_P2] & 0xFF);
        } else {
            off = Util.getShort(b, ISO7816.OFFSET_P1);
        }
        byte[] data = currentFile();
        if (off >= data.length) {
            ISOException.throwIt(ISO7816.SW_WRONG_P1P2);
        }
        short n = (short) (data.length - off);
        if (n > le) {
            n = le;
        }
        if (n > MAX_READ) {
            n = MAX_READ;
        }
        Util.arrayCopyNonAtomic(data, off, resp, (short) 0, n);
        return n;
    }

    /** Balasan: [87 data terenkripsi] | 99 SW | 8E MAC. */
    private void sendProtected(APDU apdu, short len, short sw) {
        byte[] b = apdu.getBuffer();
        short p = 0;
        if (len > 0) {
            resp[len++] = (byte) 0x80;
            while ((short) (len & 7) != 0) {
                resp[len++] = 0;
            }
            b[p++] = (byte) 0x87;
            if ((short) (len + 1) > 0x7F) {
                b[p++] = (byte) 0x81;
            }
            b[p++] = (byte) (len + 1);
            b[p++] = 0x01;
            des.init(smEnc, Cipher.MODE_ENCRYPT);
            p += des.doFinal(resp, (short) 0, len, b, p);
        }
        b[p++] = (byte) 0x99;
        b[p++] = 0x02;
        p = Util.setShort(b, p, sw);

        incrementSsc();
        mac.init(smMac, Signature.MODE_SIGN);
        mac.update(ssc, (short) 0, (short) 8);
        mac.sign(b, (short) 0, p, b, (short) (p + 2));
        b[p++] = (byte) 0x8E;
        b[p++] = 0x08;
        p += 8;
        apdu.setOutgoingAndSend((short) 0, p);
        if (sw != ISO7816.SW_NO_ERROR) {
            ISOException.throwIt(sw);
        }
    }

    // ----------------------------------------------------------------- UMUM

    private static short receive(APDU apdu) {
        byte[] b = apdu.getBuffer();
        short got = apdu.setIncomingAndReceive();
        short want = apdu.getIncomingLength();
        if ((short) (ISO7816.OFFSET_CDATA + want) > b.length || want > 255) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        while (got < want) {
            got += apdu.receiveBytes((short) (ISO7816.OFFSET_CDATA + got));
        }
        return want;
    }

    private void smError(short sw) {
        endSession();
        ISOException.throwIt(sw);
    }

    private void endSession() {
        flags[F_SESSION] = false;
        flags[F_CHALLENGE] = false;
        cursor[C_FILE] = 0;
        smEnc.clearKey();
        smMac.clearKey();
        Util.arrayFillNonAtomic(ssc, (short) 0, (short) 8, (byte) 0);
    }

    private void incrementSsc() {
        for (short i = 7; i >= 0; i--) {
            if (++ssc[i] != 0) {
                return;
            }
        }
    }

    /** Doc 9303-11 bagian 9.7.1: benih di tmp[0..15], hasil dua kunci 3DES. */
    private void deriveKeys(DESKey enc, DESKey macKey) {
        deriveKey((byte) 1, enc);
        deriveKey((byte) 2, macKey);
        Util.arrayFillNonAtomic(tmp, (short) 0, (short) tmp.length, (byte) 0);
    }

    private void deriveKey(byte counter, DESKey key) {
        tmp[16] = 0;
        tmp[17] = 0;
        tmp[18] = 0;
        tmp[19] = counter;
        sha1.reset();
        sha1.doFinal(tmp, (short) 0, (short) 20, tmp, (short) 20);
        for (short i = 20; i < 36; i++) { // paritas ganjil
            byte v = (byte) (tmp[i] & 0xFE);
            byte x = v;
            x ^= (byte) ((x & 0xFF) >> 4);
            x ^= (byte) ((x & 0xFF) >> 2);
            x ^= (byte) ((x & 0xFF) >> 1);
            tmp[i] = (byte) (v | ((x & 1) ^ 1));
        }
        key.setKey(tmp, (short) 20);
    }

    /** Menyalin INTEGER DER menjadi 32 byte rata kanan; mengembalikan posisi setelahnya. */
    private static short copyDerInteger(byte[] src, short off, byte[] dst, short dstOff) {
        short l = src[(short) (off + 1)];
        short from = (short) (off + 2);
        short next = (short) (from + l);
        while (l > 32) { // nol di depan
            from++;
            l--;
        }
        Util.arrayFillNonAtomic(dst, dstOff, (short) 32, (byte) 0);
        Util.arrayCopyNonAtomic(src, from, dst, (short) (dstOff + 32 - l), l);
        return next;
    }

    private short findFile(short fid) {
        for (short i = 0; i < fileCount; i++) {
            if (fileIds[i] == fid) {
                return i;
            }
        }
        return -1;
    }

    private short requireFile(short fid) {
        short i = findFile(fid);
        if (i < 0) {
            ISOException.throwIt(ISO7816.SW_FILE_NOT_FOUND);
        }
        return i;
    }

    private byte[] currentFile() {
        if (cursor[C_FILE] == 0) {
            ISOException.throwIt(ISO7816.SW_COMMAND_NOT_ALLOWED);
        }
        return (byte[]) fileData[(short) (cursor[C_FILE] - 1)];
    }
}
