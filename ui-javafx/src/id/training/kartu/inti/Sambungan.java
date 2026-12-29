package id.training.kartu.inti;

import java.nio.ByteBuffer;
import java.util.function.Consumer;

import javax.smartcardio.Card;
import javax.smartcardio.CardChannel;
import javax.smartcardio.CardException;
import javax.smartcardio.CommandAPDU;
import javax.smartcardio.ResponseAPDU;

/** Kanal kartu yang mencatat setiap APDU. */
public final class Sambungan extends CardChannel {
    private final Card kartu;
    private final CardChannel ch;
    private final Consumer<String> log;

    Sambungan(Card kartu, Consumer<String> log) {
        this.kartu = kartu;
        this.ch = kartu.getBasicChannel();
        this.log = log;
        log.accept("ATR " + Kripto.hex(kartu.getATR().getBytes()));
    }

    @Override
    public ResponseAPDU transmit(CommandAPDU c) throws CardException {
        log.accept("> " + Kripto.hex(c.getBytes()));
        long t = System.nanoTime();
        ResponseAPDU r;
        try {
            r = ch.transmit(c);
        } catch (CardException | RuntimeException e) {
            // Pustaka simulator Oracle melempar NegativeArraySizeException kalau sambungannya diputus.
            log.accept("< (tidak ada balasan: " + e + ")");
            throw new CardException("Kartu memutus sambungan tanpa membalas. Lepas lalu pasang lagi kartunya.", e);
        }
        log.accept("< " + Kripto.hex(r.getBytes()) + "  (" + (System.nanoTime() - t) / 1_000_000 + " ms)");
        return r;
    }

    @Override
    public int transmit(ByteBuffer c, ByteBuffer r) throws CardException {
        return ch.transmit(c, r);
    }

    @Override
    public Card getCard() {
        return kartu;
    }

    @Override
    public int getChannelNumber() {
        return ch.getChannelNumber();
    }

    @Override
    public void close() throws CardException {
        ch.close();
    }
}
