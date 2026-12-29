package id.training.kartu.inti;

import java.net.InetSocketAddress;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Path;
import java.security.Provider;
import java.security.Security;
import java.util.ArrayList;
import java.util.List;
import java.util.ServiceLoader;
import java.util.function.Consumer;

import javax.smartcardio.Card;
import javax.smartcardio.CardException;
import javax.smartcardio.CardTerminal;
import javax.smartcardio.TerminalFactory;

/** Pembaca kartu: reader PC/SC (fisik atau simulator Infineon) dan simulator Oracle lewat soket. */
public final class Pembaca {
    private static volatile Pembaca oracle;
    private static Provider penyedia;

    private final CardTerminal terminal;
    private final String nama;
    private final boolean simulator;

    private Pembaca(CardTerminal terminal, String nama, boolean simulator) {
        this.terminal = terminal;
        this.nama = nama;
        this.simulator = simulator;
    }

    /** Pekerjaan yang memakai kartu. */
    public interface Kerja<T> {
        T jalan(Sambungan kartu) throws Exception;
    }

    public static List<Pembaca> semua() {
        List<Pembaca> out = new ArrayList<>();
        Pembaca o = oracle;
        if (o != null) {
            out.add(o);
        }
        try {
            for (CardTerminal t : TerminalFactory.getInstance("PC/SC", null).terminals().list()) {
                out.add(new Pembaca(t, t.getName(), t.getName().startsWith("Infineon Virtual")));
            }
        } catch (Exception e) {
            // Windows tanpa reader melempar galat, bukan daftar kosong.
        }
        return out;
    }

    /** Mendaftarkan simulator Oracle. socketprovider.jar milik Oracle dimuat dari jar, atau dari module path kalau jar null. */
    public static synchronized void pakaiOracle(String host, int port, Path jar) throws Exception {
        if (penyedia == null) {
            ClassLoader l = jar == null ? Pembaca.class.getClassLoader()
                    : new URLClassLoader(new URL[] {jar.toUri().toURL()}, Pembaca.class.getClassLoader());
            penyedia = (Provider) Class.forName("com.oracle.smartcardio.socket.SocketCardTerminalProvider", true, l)
                    .getDeclaredConstructor().newInstance();
        }
        CardTerminal t = TerminalFactory.getInstance("SocketCardTerminalFactoryType",
                List.of(new InetSocketAddress(host, port)), penyedia).terminals().list().get(0);
        // Pustaka soket Oracle memuat semua penyedia kripto sehingga SunEC kadang gugur. Muat langsung kalau hilang.
        if (Security.getProvider("SunEC") == null) {
            Security.addProvider(ServiceLoader.load(Provider.class).stream()
                    .filter(x -> x.type().getName().equals("sun.security.ec.SunEC")).findFirst().orElseThrow().get());
        }
        oracle = new Pembaca(t, "Simulator Oracle (" + host + ":" + port + ")", true);
    }

    public static synchronized void lepasOracle() {
        oracle = null;
    }

    public String nama() {
        return nama;
    }

    public boolean simulator() {
        return simulator;
    }

    public boolean adaKartu() {
        if (this == oracle) {
            return true; // soketnya tidak diganggu pemeriksaan berkala; galat muncul saat dipakai
        }
        try {
            return terminal.isCardPresent();
        } catch (CardException e) {
            return false;
        }
    }

    /** Menyambung ke kartu, menjalankan pekerjaan, lalu selalu memutus dan me-reset kartu. */
    public <T> T pakai(Consumer<String> log, Kerja<T> kerja) throws Exception {
        if (!terminal.waitForCardPresent(3000)) {
            throw new CardException("Tidak ada kartu di pembaca " + nama);
        }
        Card kartu = terminal.connect("*");
        try {
            return kerja.jalan(new Sambungan(kartu, log));
        } finally {
            try {
                kartu.disconnect(true);
            } catch (CardException e) {
                log.accept("Reset kartu gagal: " + e.getMessage()); // galat dari kerja, kalau ada, lebih penting
            }
        }
    }

    @Override
    public String toString() {
        return nama;
    }
}
