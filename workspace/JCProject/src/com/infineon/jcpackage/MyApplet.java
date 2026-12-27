package com.infineon.jcpackage;

import javacard.framework.APDU;
import javacard.framework.Applet;
import javacard.framework.ISO7816;
import javacard.framework.ISOException;
import javacard.framework.Util;

/** Contoh: 80 10 = tambah, 80 20 = kurang, data = dua bilangan 16-bit. */
public class MyApplet extends Applet {

	private static final byte CLA_CALC = (byte) 0x80;
	private static final byte INS_ADD = (byte) 0x10;
	private static final byte INS_SUB = (byte) 0x20;

	private MyApplet() {
	}

	public static void install(byte[] bArray, short bOffset, byte bLength) {
		new MyApplet().register(bArray, (short) (bOffset + 1), bArray[bOffset]);
	}

	public void process(APDU apdu) {
		if (selectingApplet()) {
			return;
		}

		byte[] buffer = apdu.getBuffer();
		if (buffer[ISO7816.OFFSET_CLA] != CLA_CALC) {
			ISOException.throwIt(ISO7816.SW_CLA_NOT_SUPPORTED);
		}
		byte ins = buffer[ISO7816.OFFSET_INS];
		if (ins != INS_ADD && ins != INS_SUB) {
			ISOException.throwIt(ISO7816.SW_INS_NOT_SUPPORTED);
		}
		if (apdu.setIncomingAndReceive() != (short) 4) {
			ISOException.throwIt(ISO7816.SW_WRONG_LENGTH);
		}

		short a = Util.getShort(buffer, ISO7816.OFFSET_CDATA);
		short b = Util.getShort(buffer, (short) (ISO7816.OFFSET_CDATA + 2));
		Util.setShort(buffer, (short) 0, ins == INS_ADD ? (short) (a + b) : (short) (a - b));
		apdu.setOutgoingAndSend((short) 0, (short) 2);
	}
}
