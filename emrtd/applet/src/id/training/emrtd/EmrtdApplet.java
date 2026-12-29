package id.training.emrtd;

import javacard.framework.APDU;
import javacard.framework.Applet;
import javacard.framework.ISO7816;
import javacard.framework.ISOException;
import javacard.framework.JCSystem;
import javacard.framework.Util;
import javacard.security.AESKey;
import javacard.security.CryptoException;
import javacard.security.ECKey;
import javacard.security.ECPrivateKey;
import javacard.security.ECPublicKey;
import javacard.security.KeyAgreement;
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
 * Tahap OPERASI: PACE (ECDH-GM P-256, AES-128), secure messaging AES, READ BINARY, Active Authentication,
 *                 dan EAC versi 1 (Chip dan Terminal Authentication) untuk membuka sidik jari DG3.
 *                 BAC dan 3DES sengaja tidak ada.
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
    private static final byte P2_CAN = (byte) 0x02;
    private static final byte P2_CVCA = (byte) 0x03;
    private static final byte P2_LOCK = (byte) 0xFF;

    // Perintah operasi
    private static final byte INS_EXTERNAL_AUTH = (byte) 0x82;
    private static final byte INS_MSE = (byte) 0x22;
    private static final byte INS_PSO = (byte) 0x2A;
    private static final byte INS_GET_CHALLENGE = (byte) 0x84;
    private static final byte INS_GENERAL_AUTH = (byte) 0x86;
    private static final byte INS_INTERNAL_AUTH = (byte) 0x88;
    private static final byte INS_SELECT = (byte) 0xA4;
    private static final byte INS_READ_BINARY = (byte) 0xB0;

    private static final short SW_SM_DO_MISSING = (short) 0x6987;
    private static final short SW_SM_DO_INCORRECT = (short) 0x6988;
    private static final short SW_AUTH_FAILED = (short) 0x6300;

    private static final short FID_CARD_ACCESS = (short) 0x011C;
    private static final short FID_COM = (short) 0x011E;
    private static final short FID_SOD = (short) 0x011D;
    private static final short FID_DG1 = (short) 0x0101;
    private static final short FID_DG2 = (short) 0x0102;
    private static final short FID_DG3 = (short) 0x0103;
    /** Nomor internal EF.CVCA: di luar chip FID-nya 011C juga, tetapi di dalam aplikasi eMRTD. */
    private static final short FID_CVCA = (short) 0x1C01;

    private static final byte MAX_FILES = 10;
    private static final short MRZ_INFO_LEN = 24;
    /** Data terbesar per READ BINARY supaya balasan SM muat dalam 256 byte. */
    private static final short MAX_READ = 223;

    private static final byte CAN_LEN = 6;
    /** Setelah gagal sebanyak ini berturut-turut, CAN ditangguhkan sampai PACE dengan MRZ berhasil. */
    private static final byte CAN_MAX_FAIL = 10;

    // Isi flags (RAM)
    private static final byte F_SESSION = 0;
    // Isi cursor (RAM)
    private static final byte C_FILE = 0;
    private static final byte C_PACE = 1; // langkah PACE yang ditunggu, 0 = belum mulai
    private static final byte C_PWD = 2;
    private static final byte C_APP = 3;    // 1 = aplikasi eMRTD terpilih di dalam kanal
    private static final byte C_CA = 4;     // 1 = CA dipilih, 2 = CA selesai
    private static final byte C_DST = 5;    // pemverifikasi sertifikat: 1 = CVCA slot 0, 2 = sertifikat terakhir, 3 = CVCA slot 1
    private static final byte C_CHAIN = 6;  // sertifikat terakhir: 1 = DV, 2 = alat pembaca (IS)
    private static final byte C_RIGHTS = 7; // hak akses hasil irisan rantai sertifikat
    private static final byte C_TA = 8;     // 1 = kunci IS dipilih, 2 = tantangan sudah dikirim
    private static final byte C_GRANT = 9;  // hak akses yang sudah dibuktikan
    private static final byte C_SWAP = 10;  // 1 = ganti kunci sesi setelah balasan ini
    private static final byte C_NAME = 11;  // panjang nama pemegang sertifikat terakhir
    private static final byte C_DOMESTIC = 12; // 1 = DV terakhir domestik, jadi tanggal sertifikat IS-nya dipercaya
    private static final short CURSOR_LEN = 13;

    private static final byte RIGHT_DG3 = 1;
    private static final byte NAME_MAX = 16;
    private static final byte SLOT_NAME = NAME_MAX + 1;

    private static final byte PWD_MRZ = 1;
    private static final byte PWD_CAN = 2;
    private static final byte PARAM_P256 = 12;

    private static final byte[] AID_LDS = { (byte) 0xA0, 0, 0, 0x02, 0x47, 0x10, 0x01 };
    /** Awal data token PACE: 7F49 { OID id-PACE-ECDH-GM-AES-CBC-CMAC-128, 86 41 ... }. */
    private static final byte[] TOKEN_HEAD = { 0x7F, 0x49, 0x4F,
        0x06, 0x0A, 0x04, 0x00, 0x7F, 0x00, 0x07, 0x02, 0x02, 0x04, 0x02, 0x02, (byte) 0x86, 0x41 };
    /** id-CA-ECDH-AES-CBC-CMAC-128. */
    private static final byte[] OID_CA = { 0x04, 0x00, 0x7F, 0x00, 0x07, 0x02, 0x02, 0x03, 0x02, 0x02 };
    /** Bagian tetap sertifikat CV: 7F49 { OID id-TA-ECDSA-SHA-256, 86 41 ... } dan 7F4C { OID id-IS, 53 01 }. */
    private static final byte[] CV_KEY = { 0x7F, 0x49, 0x4F,
        0x06, 0x0A, 0x04, 0x00, 0x7F, 0x00, 0x07, 0x02, 0x02, 0x02, 0x02, 0x03, (byte) 0x86, 0x41 };
    private static final byte[] CV_ROLE = { 0x7F, 0x4C, 0x0E,
        0x06, 0x09, 0x04, 0x00, 0x7F, 0x00, 0x07, 0x03, 0x01, 0x02, 0x01, 0x53, 0x01 };
    private static final byte[] CV_VERSION = { 0x5F, 0x29, 0x01, 0x00 };
    private static final short OID_OFF = 5;
    private static final short OID_LEN = 10;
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
    private boolean mrzReady;
    private boolean canReady;
    private byte canFails;
    private boolean aaReady;
    private final short[] fileIds;
    private final Object[] fileData;
    private byte fileCount;
    private final AESKey pwMrz;
    private final AESKey pwCan;
    private KeyPair aaKey;
    private KeyPair caKey;
    /**
     * Dua titik kepercayaan CVCA: yang berlaku (cvcaSlot) dan yang sebelumnya. Slot kosong berpanjang nama 0.
     * Per slot, cvcaName berisi panjang | nama, dan cvcaExpiry berisi tanggal akhir.
     */
    private final ECPublicKey[] cvcaKey;
    private final byte[] cvcaName;
    private final byte[] cvcaExpiry;
    private byte cvcaSlot;
    private final byte[] today;    // tanggal terakhir yang diketahui chip, YYMMDD satu angka per byte
    private final ECPublicKey certKey;

    // RAM, terhapus saat applet ditinggalkan
    private final boolean[] flags;
    private final short[] cursor;
    private final byte[] ssc;
    private final byte[] nonce;
    private final byte[] certName;
    /** X kunci PACE chip (32) | tantangan TA (8) | X kunci CA alat pembaca (32): data yang ditandatangani di TA. */
    private final byte[] taData;
    private final byte[] pending;
    private final byte[] tmp;
    private final byte[] resp;
    private final AESKey smEnc;
    private final AESKey smMac;
    private final ECPublicKey ephPub;
    private final ECPrivateKey ephPriv;
    private final KeyPair eph;

    private final Cipher ecb;
    private final Cipher cbc;
    private final Signature cmac;
    private final KeyAgreement dhPoint;
    private final KeyAgreement dhX;
    private final KeyAgreement mapping;
    private final MessageDigest sha1;
    private final RandomData random;
    private final Signature ecdsa;

    private EmrtdApplet() {
        fileIds = new short[MAX_FILES];
        fileData = new Object[MAX_FILES];
        pwMrz = aes(KeyBuilder.TYPE_AES);
        pwCan = aes(KeyBuilder.TYPE_AES);
        smEnc = aes(KeyBuilder.TYPE_AES_TRANSIENT_DESELECT);
        smMac = aes(KeyBuilder.TYPE_AES_TRANSIENT_DESELECT);
        ephPub = (ECPublicKey) KeyBuilder.buildKey(KeyBuilder.TYPE_EC_FP_PUBLIC,
                KeyBuilder.LENGTH_EC_FP_256, false);
        ephPriv = (ECPrivateKey) KeyBuilder.buildKey(KeyBuilder.TYPE_EC_FP_PRIVATE_TRANSIENT_DESELECT,
                KeyBuilder.LENGTH_EC_FP_256, false);
        eph = new KeyPair(ephPub, ephPriv);
        cvcaKey = new ECPublicKey[2];
        for (short i = 0; i < 2; i++) {
            cvcaKey[i] = (ECPublicKey) KeyBuilder.buildKey(KeyBuilder.TYPE_EC_FP_PUBLIC, KeyBuilder.LENGTH_EC_FP_256, false);
            setCurve(cvcaKey[i]);
        }
        certKey = (ECPublicKey) KeyBuilder.buildKey(KeyBuilder.TYPE_EC_FP_PUBLIC, KeyBuilder.LENGTH_EC_FP_256, false);
        setCurve(certKey);
        cvcaName = new byte[(short) (2 * SLOT_NAME)];
        cvcaExpiry = new byte[12];
        today = new byte[6];
        certName = JCSystem.makeTransientByteArray(NAME_MAX, JCSystem.CLEAR_ON_DESELECT);
        taData = JCSystem.makeTransientByteArray((short) 72, JCSystem.CLEAR_ON_DESELECT);
        pending = JCSystem.makeTransientByteArray((short) 32, JCSystem.CLEAR_ON_DESELECT);
        flags = JCSystem.makeTransientBooleanArray((short) 1, JCSystem.CLEAR_ON_DESELECT);
        cursor = JCSystem.makeTransientShortArray(CURSOR_LEN, JCSystem.CLEAR_ON_DESELECT);
        ssc = JCSystem.makeTransientByteArray((short) 16, JCSystem.CLEAR_ON_DESELECT);
        nonce = JCSystem.makeTransientByteArray((short) 32, JCSystem.CLEAR_ON_DESELECT);
        tmp = JCSystem.makeTransientByteArray((short) 80, JCSystem.CLEAR_ON_DESELECT);
        resp = JCSystem.makeTransientByteArray((short) 232, JCSystem.CLEAR_ON_DESELECT);

        ecb = Cipher.getInstance(Cipher.ALG_AES_BLOCK_128_ECB_NOPAD, false);
        cbc = Cipher.getInstance(Cipher.ALG_AES_BLOCK_128_CBC_NOPAD, false);
        cmac = Signature.getInstance(Signature.ALG_AES_CMAC_128, false);
        dhPoint = KeyAgreement.getInstance(KeyAgreement.ALG_EC_SVDP_DH_PLAIN_XY, false);
        dhX = KeyAgreement.getInstance(KeyAgreement.ALG_EC_SVDP_DH_PLAIN, false);
        mapping = KeyAgreement.getInstance(KeyAgreement.ALG_EC_PACE_GM, false);
        sha1 = MessageDigest.getInstance(MessageDigest.ALG_SHA, false);
        random = RandomData.getInstance(RandomData.ALG_SECURE_RANDOM);
        ecdsa = Signature.getInstance(Signature.ALG_ECDSA_SHA_256, false);
    }

    private static AESKey aes(byte type) {
        return (AESKey) KeyBuilder.buildKey(type, KeyBuilder.LENGTH_AES_128, false);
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
            generateKey(apdu, b[ISO7816.OFFSET_P1]);
            break;
        case INS_PUT_DATA:
            if (b[ISO7816.OFFSET_P2] == P2_MRZ_INFO) {
                if (len != MRZ_INFO_LEN) {
                    ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
                }
                // PACE memakai SHA-1(MRZ) utuh 20 byte sebagai bahan kunci.
                sha1.reset();
                sha1.doFinal(b, ISO7816.OFFSET_CDATA, len, tmp, (short) 0);
                deriveKey((short) 20, (byte) 3, pwMrz);
                wipeTmp();
                mrzReady = true;
            } else if (b[ISO7816.OFFSET_P2] == P2_CAN) {
                if (len != CAN_LEN) {
                    ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
                }
                Util.arrayCopyNonAtomic(b, ISO7816.OFFSET_CDATA, tmp, (short) 0, len);
                deriveKey(len, (byte) 3, pwCan);
                wipeTmp();
                canReady = true;
            } else if (b[ISO7816.OFFSET_P2] == P2_CVCA) {
                putCvca(b, len);
            } else if (b[ISO7816.OFFSET_P2] == P2_LOCK) {
                if (!mrzReady || findFile(FID_CARD_ACCESS) < 0 || findFile(FID_COM) < 0 || findFile(FID_SOD) < 0
                        || findFile(FID_DG1) < 0 || findFile(FID_DG2) < 0
                        || (findFile(FID_DG3) >= 0 && (caKey == null || cvcaName[0] == 0))) {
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

    /**
     * Data: panjang nama | nama CVCA | titik publik (65) | tanggal sekarang YYMMDD (6 byte) | tanggal akhir CVCA (6 byte, opsional).
     * Tanpa tanggal akhir, CVCA ini berlaku terus.
     */
    private void putCvca(byte[] b, short len) {
        short p = ISO7816.OFFSET_CDATA;
        byte n = b[p];
        short sisa = (short) (len - n - 1 - 65);
        if (n <= 0 || n > NAME_MAX || sisa != 6 && sisa != 12) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        short key = (short) (p + n + 1);
        short date = (short) (key + 65);
        checkDate(b, date);
        if (sisa == 12) {
            checkDate(b, (short) (date + 6));
            Util.arrayCopy(b, (short) (date + 6), cvcaExpiry, (short) 0, (short) 6);
        } else {
            Util.arrayFillNonAtomic(cvcaExpiry, (short) 0, (short) 6, (byte) 9);
        }
        cvcaKey[0].setW(b, key, (short) 65);
        Util.arrayCopy(b, p, cvcaName, (short) 0, (short) (n + 1));
        cvcaName[SLOT_NAME] = 0;
        cvcaSlot = 0;
        Util.arrayCopy(b, date, today, (short) 0, (short) 6);
    }

    /** Tanggal YYMMDD, satu angka per byte. */
    private static void checkDate(byte[] b, short p) {
        for (short i = 0; i < 6; i++) {
            byte v = b[(short) (p + i)];
            if (v < 0 || v > 9) {
                ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            }
        }
        short m = (short) (b[(short) (p + 2)] * 10 + b[(short) (p + 3)]);
        short d = (short) (b[(short) (p + 4)] * 10 + b[(short) (p + 5)]);
        short max = m == 2 ? (short) 29 : m == 4 || m == 6 || m == 9 || m == 11 ? (short) 30 : (short) 31;
        if (m < 1 || m > 12 || d < 1 || d > max) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
    }

    /** P1 0 = Active Authentication, 1 = Chip Authentication. Kunci privat tidak pernah keluar dari chip. */
    private void generateKey(APDU apdu, byte which) {
        if (which != 0 && which != 1) {
            ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
        }
        KeyPair kp = which == 0 ? aaKey : caKey;
        if (kp == null) {
            // Bukan new KeyPair(ALG_EC_FP, 256): simulator Infineon menolaknya (NO_SUCH_ALGORITHM).
            PublicKey pub = (PublicKey) KeyBuilder.buildKey(KeyBuilder.TYPE_EC_FP_PUBLIC,
                    KeyBuilder.LENGTH_EC_FP_256, false);
            PrivateKey priv = (PrivateKey) KeyBuilder.buildKey(KeyBuilder.TYPE_EC_FP_PRIVATE,
                    KeyBuilder.LENGTH_EC_FP_256, false);
            setCurve((ECKey) pub);
            setCurve((ECKey) priv);
            kp = new KeyPair(pub, priv);
        }
        kp.genKeyPair();
        if (which == 0) {
            aaKey = kp;
            aaReady = true;
        } else {
            caKey = kp;
        }
        byte[] b = apdu.getBuffer();
        short n = ((ECPublicKey) kp.getPublic()).getW(b, (short) 0);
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
        byte ins = b[ISO7816.OFFSET_INS];
        if (ins != INS_GENERAL_AUTH) {
            cursor[C_PACE] = 0;
        }
        switch (ins) {
        case INS_MSE:
            setAuthTemplate(b, receive(apdu));
            break;
        case INS_GENERAL_AUTH:
            generalAuthenticate(apdu);
            break;
        case INS_SELECT:
            selectPlain(b, receive(apdu));
            break;
        case INS_READ_BINARY:
            short n = readBinary(b, apdu.setOutgoing(), false);
            apdu.setOutgoingLength(n);
            apdu.sendBytesLong(resp, (short) 0, n);
            break;
        case INS_INTERNAL_AUTH:
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
            break;
        default:
            ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
        }
    }

    /** Tanpa PACE hanya MF dan EF.CardAccess yang bisa dipilih. */
    private void selectPlain(byte[] b, short len) {
        cursor[C_FILE] = 0;
        short off = ISO7816.OFFSET_CDATA;
        if (b[ISO7816.OFFSET_P1] == 0x00 && (len == 0 || (len == 2 && Util.getShort(b, off) == (short) 0x3F00))) {
            return;
        }
        if (b[ISO7816.OFFSET_P1] != 0x02 || len != 2) {
            ISOException.throwIt(ISO7816.SW_FILE_NOT_FOUND);
        }
        short fid = Util.getShort(b, off);
        if (fid != FID_CARD_ACCESS) {
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
        }
        cursor[C_FILE] = (short) (requireFile(fid) + 1);
    }

    // ------------------------------------------------------------------ PACE

    /** MSE:Set AT. 80 OID | 83 jenis password (1 = MRZ, 2 = CAN) | 84 parameter domain (opsional). */
    private void setAuthTemplate(byte[] b, short len) {
        if (Util.getShort(b, ISO7816.OFFSET_P1) != (short) 0xC1A4) {
            ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
        }
        short p = ISO7816.OFFSET_CDATA;
        short end = (short) (p + len);
        boolean oid = false;
        byte pwd = 0;
        while ((short) (p + 2) <= end) {
            byte tag = b[p++];
            short l = (short) (b[p++] & 0xFF);
            if (l == 0 || l > (short) (end - p)) {
                ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            }
            if (tag == (byte) 0x80) {
                oid = l == OID_LEN && Util.arrayCompare(b, p, TOKEN_HEAD, OID_OFF, OID_LEN) == 0;
            } else if (tag == (byte) 0x83 && l == 1) {
                pwd = b[p];
            } else if (tag != (byte) 0x84 || l != 1 || b[p] != PARAM_P256) {
                ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            }
            p += l;
        }
        if (!oid || p != end) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        if (pwd != PWD_MRZ && !(pwd == PWD_CAN && canReady)) {
            ISOException.throwIt((short) 0x6A88);
        }
        if (pwd == PWD_CAN && canFails >= CAN_MAX_FAIL) {
            ISOException.throwIt((short) 0x6983);
        }
        cursor[C_PWD] = pwd;
        cursor[C_PACE] = 1;
    }

    /** Empat langkah GENERAL AUTHENTICATE, Doc 9303-11 bagian 4.4. Urutan wajib; salah berarti ulang dari MSE. */
    private void generalAuthenticate(APDU apdu) {
        byte[] b = apdu.getBuffer();
        short len = receive(apdu);
        short step = cursor[C_PACE];
        cursor[C_PACE] = 0;
        byte cla = (byte) (step == 4 ? 0x00 : 0x10);
        if (step == 0 || b[ISO7816.OFFSET_CLA] != cla) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        if (Util.getShort(b, ISO7816.OFFSET_P1) != 0) {
            ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
        }
        short d = ISO7816.OFFSET_CDATA;
        // Isi: 7C L [tag L data]
        short want = (short) (step == 1 ? 0 : step == 4 ? 8 : 65);
        short inner = (short) (step == 1 ? 0 : want + 2);
        if (len != (short) (inner + 2) || b[d] != 0x7C || b[(short) (d + 1)] != (byte) inner) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        if (step > 1 && (b[(short) (d + 2)] != (byte) (0x81 + (step - 2) * 2) || b[(short) (d + 3)] != (byte) want)) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        d += 4;

        short n = 0;
        try {
            if (step == 1) {
                n = paceNonce(b);
            } else if (step == 2) {
                n = paceMap(b, d);
            } else if (step == 3) {
                n = paceAgree(b, d);
            } else {
                n = paceToken(b, d);
            }
        } catch (CryptoException e) { // misalnya titik kurva tidak sah
            endSession();
            ISOException.throwIt(SW_AUTH_FAILED);
        }
        b[0] = 0x7C;
        b[1] = (byte) (n + 2);
        b[2] = (byte) (0x80 + (step - 1) * 2);
        b[3] = (byte) n;
        if (step < 4) {
            cursor[C_PACE] = (short) (step + 1);
        }
        apdu.setOutgoingAndSend((short) 0, (short) (n + 4));
    }

    /** Langkah 1: nonce acak, dikirim terenkripsi dengan kunci password. */
    private short paceNonce(byte[] b) {
        Util.arrayFillNonAtomic(nonce, (short) 0, (short) 32, (byte) 0);
        random.generateData(nonce, (short) 16, (short) 16); // rata kanan, siap jadi skalar 32 byte
        ecb.init(cursor[C_PWD] == PWD_CAN ? pwCan : pwMrz, Cipher.MODE_ENCRYPT);
        return ecb.doFinal(nonce, (short) 16, (short) 16, b, (short) 4); // satu blok: sama dengan CBC ber-IV nol
    }

    /** Langkah 2: titik basis baru G' = s*G + H. */
    private short paceMap(byte[] b, short pk) {
        setCurve(ephPub);
        setCurve(ephPriv);
        eph.genKeyPair();
        dhPoint.init(ephPriv);
        short h = dhPoint.generateSecret(b, pk, (short) 65, resp, (short) 0);
        short n = ephPub.getW(b, (short) 4);
        ephPriv.setS(nonce, (short) 0, (short) 32);
        mapping.init(ephPriv);
        if (mapping.generateSecret(resp, (short) 0, h, resp, (short) 65) != 65) {
            CryptoException.throwIt(CryptoException.ILLEGAL_VALUE);
        }
        Util.arrayFillNonAtomic(nonce, (short) 0, (short) 32, (byte) 0);
        return n;
    }

    /** Langkah 3: ECDH dengan titik basis baru, lalu kunci sesi. */
    private short paceAgree(byte[] b, short pk) {
        ephPub.setG(resp, (short) 65, (short) 65);
        ephPriv.setG(resp, (short) 65, (short) 65);
        eph.genKeyPair();
        Util.arrayCopyNonAtomic(b, pk, resp, (short) 0, (short) 65); // kunci publik alat pembaca
        short n = ephPub.getW(resp, (short) 65);
        Util.arrayCopyNonAtomic(resp, (short) 66, taData, (short) 0, (short) 32);
        if (Util.arrayCompare(resp, (short) 0, resp, (short) 65, (short) 65) == 0) {
            CryptoException.throwIt(CryptoException.ILLEGAL_VALUE);
        }
        dhX.init(ephPriv);
        short k = dhX.generateSecret(resp, (short) 0, (short) 65, tmp, (short) 0);
        deriveKey(k, (byte) 1, smEnc);
        deriveKey(k, (byte) 2, smMac);
        wipeTmp();
        ephPriv.clearKey();
        Util.arrayCopyNonAtomic(resp, (short) 65, b, (short) 4, n);
        return n;
    }

    /** Langkah 4: saling membuktikan kunci sesi; alat pembaca harus benar lebih dulu. */
    private short paceToken(byte[] b, short token) {
        boolean can = cursor[C_PWD] == PWD_CAN;
        if (can) {
            canFails++; // dicatat sebelum diperiksa supaya mencabut kartu tidak menghindari hitungan
        }
        tokenOver((short) 65);
        if (Util.arrayCompare(tmp, (short) 0, b, token, (short) 8) != 0) {
            endSession();
            ISOException.throwIt(SW_AUTH_FAILED);
        }
        if (canFails != 0) {
            canFails = 0;
        }
        tokenOver((short) 0);
        Util.arrayCopyNonAtomic(tmp, (short) 0, b, (short) 4, (short) 8);
        Util.arrayFillNonAtomic(ssc, (short) 0, (short) 16, (byte) 0);
        flags[F_SESSION] = true;
        return 8;
    }

    private void tokenOver(short pk) {
        cmac.init(smMac, Signature.MODE_SIGN);
        cmac.update(TOKEN_HEAD, (short) 0, (short) TOKEN_HEAD.length);
        cmac.sign(resp, pk, (short) 65, tmp, (short) 0);
    }

    // ------------------------------------------------------ SECURE MESSAGING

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
                // 01 | kriptogram kelipatan 16
                if (l < 17 || b[p] != 0x01 || (short) ((l - 1) & 15) != 0) {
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
        cmac.init(smMac, Signature.MODE_SIGN);
        cmac.update(ssc, (short) 0, (short) 16);
        if (macInput > 0) {
            Util.arrayFillNonAtomic(tmp, (short) 0, (short) 16, (byte) 0);
            Util.arrayCopyNonAtomic(b, (short) 0, tmp, (short) 0, (short) 4);
            tmp[4] = (byte) 0x80;
            cmac.update(tmp, (short) 0, (short) 16);
            signPadded(b, ISO7816.OFFSET_CDATA, macInput);
        } else {
            signPadded(b, (short) 0, (short) 4);
        }
        boolean ok = Util.arrayCompare(tmp, (short) 0, b, macOff, (short) 8) == 0;
        if (!ok) {
            smError(SW_SM_DO_INCORRECT);
        }

        short len = 0;
        if (encLen > 0) {
            initCbc(Cipher.MODE_DECRYPT);
            cbc.doFinal(b, encOff, encLen, b, encOff);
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
        } catch (CryptoException e) { // misalnya titik kurva tidak sah
            cursor[C_SWAP] = 0;
            sw = SW_AUTH_FAILED;
        }
        sendProtected(apdu, out, sw);
    }

    /** Menjalankan perintah yang sudah dibuka; hasil ditulis ke resp. */
    private short dispatch(byte[] b, short off, short len, short le) {
        switch (b[ISO7816.OFFSET_INS]) {
        case INS_SELECT:
            if (b[ISO7816.OFFSET_P1] == 0x04) { // pilih aplikasi eMRTD di dalam kanal PACE
                if (len != (short) AID_LDS.length || Util.arrayCompare(b, off, AID_LDS, (short) 0, len) != 0) {
                    ISOException.throwIt(ISO7816.SW_FILE_NOT_FOUND);
                }
                cursor[C_FILE] = 0;
                cursor[C_APP] = 1;
                // Memilih ulang aplikasi mencabut hak akses; Terminal Authentication harus diulang.
                cursor[C_DST] = 0;
                cursor[C_CHAIN] = 0;
                cursor[C_TA] = 0;
                cursor[C_GRANT] = 0;
                return 0;
            }
            if (b[ISO7816.OFFSET_P1] != 0x02 || b[ISO7816.OFFSET_P2] != 0x0C) {
                ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
            }
            if (len != 2) {
                ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
            }
            cursor[C_FILE] = 0;
            cursor[C_FILE] = (short) (requireFile(Util.getShort(b, off)) + 1);
            return 0;
        case INS_MSE:
            manageEac(b, off, len);
            return 0;
        case INS_GENERAL_AUTH:
            return chipAuthenticate(b, off, len);
        case INS_PSO:
            if (Util.getShort(b, ISO7816.OFFSET_P1) != (short) 0x00BE) {
                ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
            }
            verifyCertificate(b, off, (short) (off + len));
            return 0;
        case INS_GET_CHALLENGE:
            if (cursor[C_TA] == 0 || le != 8) {
                ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
            }
            random.generateData(taData, (short) 32, (short) 8);
            Util.arrayCopyNonAtomic(taData, (short) 32, resp, (short) 0, (short) 8);
            cursor[C_TA] = 2;
            return 8;
        case INS_EXTERNAL_AUTH:
            terminalAuthenticate(b, off, len);
            return 0;
        case INS_READ_BINARY:
            return readBinary(b, le, true);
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

    // ------------------------------------------------------------------- EAC

    /** MSE di dalam kanal: 41A4 = pilih CA, 81B6 = pilih pemverifikasi sertifikat, 81A4 = pilih kunci untuk TA. */
    private void manageEac(byte[] b, short off, short len) {
        short mode = Util.getShort(b, ISO7816.OFFSET_P1);
        short l = (short) (len - 2);
        if (l <= 0 || b[(short) (off + 1)] != (byte) l) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        short v = (short) (off + 2);
        if (mode == (short) 0x41A4) {
            if (caKey == null || b[off] != (byte) 0x80 || l != (short) OID_CA.length
                    || Util.arrayCompare(b, v, OID_CA, (short) 0, l) != 0) {
                ISOException.throwIt(ISO7816.SW_WRONG_DATA);
            }
            cursor[C_CA] = 1;
            return;
        }
        if (b[off] != (byte) 0x83) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        boolean last = cursor[C_CHAIN] != 0 && l == cursor[C_NAME]
                && Util.arrayCompare(b, v, certName, (short) 0, l) == 0;
        if (mode == (short) 0x81B6) {
            cursor[C_DST] = 0;
            if (isSlot((short) 0, b, v, l)) {
                cursor[C_DST] = 1;
            } else if (isSlot(SLOT_NAME, b, v, l)) {
                cursor[C_DST] = 3;
            } else if (last && cursor[C_CHAIN] == 1) {
                cursor[C_DST] = 2;
            } else {
                ISOException.throwIt((short) 0x6A88);
            }
        } else if (mode == (short) 0x81A4) {
            cursor[C_TA] = 0;
            if (!last || cursor[C_CHAIN] != 2) {
                ISOException.throwIt((short) 0x6A88);
            }
            cursor[C_TA] = 1;
        } else {
            ISOException.throwIt(ISO7816.SW_INCORRECT_P1P2);
        }
    }

    /** Chip Authentication: 7C { 80 kunci publik alat pembaca }. Kunci sesi baru berlaku setelah balasan ini. */
    private short chipAuthenticate(byte[] b, short off, short len) {
        boolean ready = cursor[C_CA] == 1;
        cursor[C_CA] = 0;
        cursor[C_FILE] = 0;
        cursor[C_GRANT] = 0;
        cursor[C_TA] = 0;
        if (!ready) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        if (len != 69 || Util.getShort(b, off) != (short) 0x7C43 || Util.getShort(b, (short) (off + 2)) != (short) 0x8041) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        dhX.init(caKey.getPrivate());
        short k = dhX.generateSecret(b, (short) (off + 4), (short) 65, tmp, (short) 0);
        derive(k, (byte) 1);
        Util.arrayCopyNonAtomic(tmp, (short) 40, pending, (short) 0, (short) 16);
        derive(k, (byte) 2);
        Util.arrayCopyNonAtomic(tmp, (short) 40, pending, (short) 16, (short) 16);
        wipeTmp();
        Util.arrayCopyNonAtomic(b, (short) (off + 5), taData, (short) 40, (short) 32);
        cursor[C_CA] = 2;
        cursor[C_SWAP] = 1;
        Util.setShort(resp, (short) 0, (short) 0x7C00);
        return 2;
    }

    /**
     * Memeriksa satu sertifikat CV (7F4E | 5F37) dengan kunci yang dipilih MSE 81B6.
     * CVCA hanya boleh mengesahkan DV atau CVCA penggantinya, dan DV hanya boleh mengesahkan alat pembaca (IS).
     */
    private void verifyCertificate(byte[] b, short off, short end) {
        short dst = cursor[C_DST];
        cursor[C_DST] = 0;
        cursor[C_TA] = 0;
        if (cursor[C_CA] != 2 || dst == 0) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        // Urutan field tetap; setiap langkah memeriksa batas sebelum membaca.
        short sig = (short) (end - 67);
        short p = (short) (off + 4);
        if (sig <= p || Util.getShort(b, off) != (short) 0x7F4E || b[(short) (off + 2)] != (byte) 0x81
                || (short) (b[(short) (off + 3)] & 0xFF) != (short) (sig - p)
                || Util.getShort(b, sig) != (short) 0x5F37 || b[(short) (sig + 2)] != 64) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        p = expect(b, p, sig, CV_VERSION);
        if ((short) (sig - p) < 2 || b[p] != 0x42) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        short carLen = b[(short) (p + 1)];
        short car = (short) (p + 2);
        if (carLen <= 0 || carLen > NAME_MAX || carLen > (short) (sig - car)) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        short key = expect(b, (short) (car + carLen), sig, CV_KEY);
        p = (short) (key + 65);
        if ((short) (sig - p) < 3 || Util.getShort(b, p) != (short) 0x5F20) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        short chrLen = b[(short) (p + 2)];
        short chr = (short) (p + 3);
        if (chrLen <= 0 || chrLen > NAME_MAX || chrLen > (short) (sig - chr)) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        p = expect(b, (short) (chr + chrLen), sig, CV_ROLE);
        short dates = (short) (p + 1);
        if ((short) (sig - dates) != 18 || Util.getShort(b, dates) != (short) 0x5F25 || b[(short) (dates + 2)] != 6
                || Util.getShort(b, (short) (dates + 9)) != (short) 0x5F24 || b[(short) (dates + 11)] != 6) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        byte role = b[p];
        short from = (short) (dates + 3);
        short to = (short) (dates + 12);
        checkDate(b, from);
        checkDate(b, to);

        boolean root = dst != 2;
        short slot = (short) (dst == 3 ? 1 : 0);
        boolean issuerOk = root ? isSlot((short) (slot * SLOT_NAME), b, car, carLen)
                : carLen == cursor[C_NAME] && Util.arrayCompare(b, car, certName, (short) 0, carLen) == 0;
        byte type = (byte) (role & 0xC0);
        boolean link = root && type == (byte) 0xC0;
        boolean roleOk = root ? type != 0 : type == 0;
        boolean valid = Util.arrayCompare(b, to, today, (short) 0, (short) 6) >= 0
                && Util.arrayCompare(b, to, b, from, (short) 6) >= 0;
        if (root && !link && Util.arrayCompare(cvcaExpiry, (short) (slot * 6), today, (short) 0, (short) 6) < 0) {
            valid = false; // CVCA yang kedaluwarsa hanya boleh mengesahkan penggantinya
        }
        short der = plainToDer(b, (short) (sig + 3));
        ecdsa.init(root ? cvcaKey[slot] : certKey, Signature.MODE_VERIFY);
        boolean signed = ecdsa.verify(b, off, (short) (sig - off), tmp, (short) 0, der);
        if (!issuerOk || !roleOk || !valid || !signed) {
            cursor[C_CHAIN] = 0;
            ISOException.throwIt(SW_AUTH_FAILED);
        }

        cursor[C_CHAIN] = 0; // tetap kosong kalau setW menolak titiknya
        if (link) {
            replaceCvca(b, slot, key, (short) (chr - 1), to);
        } else {
            certKey.setW(b, key, (short) 65);
            Util.arrayCopyNonAtomic(b, chr, certName, (short) 0, chrLen);
            cursor[C_NAME] = chrLen;
            cursor[C_RIGHTS] = (short) (role & 0x03 & (root ? 0x03 : cursor[C_RIGHTS]));
            cursor[C_CHAIN] = (short) (root ? 1 : 2);
        }
        // Tanggal chip maju mengikuti sertifikat CVCA, DV, dan IS dari DV domestik (TR-03110 bagian 3).
        if ((root || cursor[C_DOMESTIC] == 1) && Util.arrayCompare(b, from, today, (short) 0, (short) 6) > 0) {
            Util.arrayCopy(b, from, today, (short) 0, (short) 6);
        }
        if (root) {
            cursor[C_DOMESTIC] = (short) (type == (byte) 0x80 ? 1 : 0);
        }
    }

    /** Nama di cvcaName mulai dari at (panjang | nama) sama dengan b[off..]. */
    private boolean isSlot(short at, byte[] b, short off, short len) {
        return len > 0 && len == cvcaName[at] && Util.arrayCompare(b, off, cvcaName, (short) (at + 1), len) == 0;
    }

    /**
     * Pergantian CVCA lewat sertifikat link yang tanda tangannya sudah sah. name menunjuk panjang | nama.
     * Hanya CVCA yang sedang berlaku yang boleh menunjuk pengganti; yang lama tetap bisa mengesahkan DV sampai kedaluwarsa.
     */
    private void replaceCvca(byte[] b, short slot, short key, short name, short expiry) {
        short nameLen = b[name];
        if (isSlot((short) (cvcaSlot * SLOT_NAME), b, (short) (name + 1), nameLen)) {
            // Sertifikat link yang sama dikirim ulang: diterima tanpa mengubah apa pun, asalkan kuncinya juga sama.
            cvcaKey[cvcaSlot].getW(resp, (short) 0);
            if (Util.arrayCompare(b, key, resp, (short) 0, (short) 65) != 0) {
                ISOException.throwIt(SW_AUTH_FAILED);
            }
            return;
        }
        if (slot != cvcaSlot) {
            ISOException.throwIt(SW_AUTH_FAILED);
        }
        // Slot lain dikosongkan dulu. Kalau daya putus di tengah jalan, CVCA yang berlaku tidak tersentuh.
        short other = (short) (1 - slot);
        short at = (short) (other * SLOT_NAME);
        cvcaName[at] = 0;
        cvcaKey[other].setW(b, key, (short) 65);
        short file = findFile(FID_CVCA);
        JCSystem.beginTransaction();
        Util.arrayCopy(b, name, cvcaName, at, (short) (nameLen + 1));
        Util.arrayCopy(b, expiry, cvcaExpiry, (short) (other * 6), (short) 6);
        cvcaSlot = (byte) other;
        if (file >= 0) { // EF.CVCA: 42 nama baru | 42 nama lama | nol
            byte[] d = (byte[]) fileData[file];
            short p = putName(d, (short) 0, at);
            p = putName(d, p, (short) (slot * SLOT_NAME));
            while (p < (short) d.length) {
                d[p++] = 0;
            }
        }
        JCSystem.commitTransaction();
    }

    private short putName(byte[] d, short p, short at) {
        short n = (short) (cvcaName[at] + 1);
        if ((short) (p + 1 + n) > (short) d.length) {
            return p;
        }
        d[p] = 0x42;
        return Util.arrayCopy(cvcaName, at, d, (short) (p + 1), n);
    }

    /** Terminal Authentication: tanda tangan alat pembaca atas identitas chip, tantangan, dan kunci CA-nya. */
    private void terminalAuthenticate(byte[] b, short off, short len) {
        boolean ready = cursor[C_CA] == 2 && cursor[C_TA] == 2;
        cursor[C_TA] = 0; // tantangan hanya berlaku sekali
        cursor[C_GRANT] = 0;
        if (!ready) {
            ISOException.throwIt(ISO7816.SW_CONDITIONS_NOT_SATISFIED);
        }
        if (len != 64) {
            ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
        }
        short der = plainToDer(b, off);
        ecdsa.init(certKey, Signature.MODE_VERIFY);
        if (!ecdsa.verify(taData, (short) 0, (short) 72, tmp, (short) 0, der)) {
            ISOException.throwIt(SW_AUTH_FAILED);
        }
        cursor[C_GRANT] = cursor[C_RIGHTS];
    }

    private static short expect(byte[] b, short p, short end, byte[] want) {
        if ((short) (end - p) < (short) want.length
                || Util.arrayCompare(b, p, want, (short) 0, (short) want.length) != 0) {
            ISOException.throwIt(ISO7816.SW_WRONG_DATA);
        }
        return (short) (p + want.length);
    }

    /** Tanda tangan r | s (64 byte) menjadi DER di tmp; mengembalikan panjangnya. */
    private short plainToDer(byte[] b, short off) {
        short p = derInteger(b, off, (short) 2);
        p = derInteger(b, (short) (off + 32), p);
        tmp[0] = 0x30;
        tmp[1] = (byte) (p - 2);
        return p;
    }

    private short derInteger(byte[] b, short from, short p) {
        short l = 32;
        while (l > 1 && b[from] == 0) {
            from++;
            l--;
        }
        boolean sign = b[from] < 0;
        tmp[p++] = 0x02;
        tmp[p++] = (byte) (sign ? l + 1 : l);
        if (sign) {
            tmp[p++] = 0;
        }
        return Util.arrayCopyNonAtomic(b, from, tmp, p, l);
    }

    private short readBinary(byte[] b, short le, boolean secure) {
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
        if (!secure && fileIds[(short) (cursor[C_FILE] - 1)] != FID_CARD_ACCESS) {
            cursor[C_FILE] = 0;
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
        }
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
        incrementSsc();
        if (len > 0) {
            resp[len++] = (byte) 0x80;
            while ((short) (len & 15) != 0) {
                resp[len++] = 0;
            }
            b[p++] = (byte) 0x87;
            if ((short) (len + 1) > 0x7F) {
                b[p++] = (byte) 0x81;
            }
            b[p++] = (byte) (len + 1);
            b[p++] = 0x01;
            initCbc(Cipher.MODE_ENCRYPT);
            p += cbc.doFinal(resp, (short) 0, len, b, p);
        }
        b[p++] = (byte) 0x99;
        b[p++] = 0x02;
        p = Util.setShort(b, p, sw);

        cmac.init(smMac, Signature.MODE_SIGN);
        cmac.update(ssc, (short) 0, (short) 16);
        signPadded(b, (short) 0, p);
        Util.arrayCopyNonAtomic(tmp, (short) 0, b, (short) (p + 2), (short) 8);
        b[p++] = (byte) 0x8E;
        b[p++] = 0x08;
        p += 8;
        if (cursor[C_SWAP] != 0) { // Chip Authentication berhasil: pindah ke kunci sesi baru
            cursor[C_SWAP] = 0;
            smEnc.setKey(pending, (short) 0);
            smMac.setKey(pending, (short) 16);
            Util.arrayFillNonAtomic(pending, (short) 0, (short) 32, (byte) 0);
            Util.arrayFillNonAtomic(ssc, (short) 0, (short) 16, (byte) 0);
        }
        apdu.setOutgoingAndSend((short) 0, p);
        if (sw != ISO7816.SW_NO_ERROR) {
            ISOException.throwIt(sw);
        }
    }

    /** IV setiap pesan = SSC yang dienkripsi. */
    private void initCbc(byte mode) {
        ecb.init(smEnc, Cipher.MODE_ENCRYPT);
        ecb.doFinal(ssc, (short) 0, (short) 16, tmp, (short) 0);
        cbc.init(smEnc, mode, tmp, (short) 0, (short) 16);
    }

    /** Menutup MAC dengan data dan padding metode 2 (blok 16 byte); hasil di tmp. */
    private void signPadded(byte[] data, short off, short len) {
        cmac.update(data, off, len);
        Util.arrayFillNonAtomic(tmp, (short) 16, (short) 16, (byte) 0);
        tmp[16] = (byte) 0x80;
        cmac.sign(tmp, (short) 16, (short) (16 - (len & 15)), tmp, (short) 0);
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
        for (short i = 0; i < CURSOR_LEN; i++) {
            cursor[i] = 0;
        }
        smEnc.clearKey();
        smMac.clearKey();
        ephPriv.clearKey();
        Util.arrayFillNonAtomic(nonce, (short) 0, (short) 32, (byte) 0);
        Util.arrayFillNonAtomic(ssc, (short) 0, (short) 16, (byte) 0);
    }

    private void incrementSsc() {
        for (short i = 15; i >= 0; i--) {
            if (++ssc[i] != 0) {
                return;
            }
        }
    }

    /** KDF Doc 9303-11 bagian 9.7.1 untuk AES-128: SHA-1(tmp[0..len] | counter), 16 byte pertama. */
    private void deriveKey(short len, byte counter, AESKey key) {
        derive(len, counter);
        key.setKey(tmp, (short) 40);
    }

    private void derive(short len, byte counter) {
        tmp[len] = 0;
        tmp[(short) (len + 1)] = 0;
        tmp[(short) (len + 2)] = 0;
        tmp[(short) (len + 3)] = counter;
        sha1.reset();
        sha1.doFinal(tmp, (short) 0, (short) (len + 4), tmp, (short) 40);
    }

    private void wipeTmp() {
        Util.arrayFillNonAtomic(tmp, (short) 0, (short) tmp.length, (byte) 0);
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
        if (fid == FID_CVCA) { // nomor internal, tidak boleh dipilih dari luar
            ISOException.throwIt(ISO7816.SW_FILE_NOT_FOUND);
        }
        short i = findFile(fid == FID_CARD_ACCESS && cursor[C_APP] != 0 ? FID_CVCA : fid);
        if (i < 0) {
            ISOException.throwIt(ISO7816.SW_FILE_NOT_FOUND);
        }
        if (fid == FID_DG3 && (cursor[C_GRANT] & RIGHT_DG3) == 0) {
            ISOException.throwIt(ISO7816.SW_SECURITY_STATUS_NOT_SATISFIED);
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
