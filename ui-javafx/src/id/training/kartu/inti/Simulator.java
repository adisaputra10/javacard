package id.training.kartu.inti;

import java.io.IOException;
import java.net.ServerSocket;
import java.nio.file.FileSystems;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.PathMatcher;
import java.util.List;
import java.util.stream.Stream;

/** Menyalakan simulator yang sudah ada di PC ini. Kartunya selalu kosong setiap kali dinyalakan. */
public enum Simulator {
    INFINEON("Infineon"), ORACLE("Oracle");

    private static final Path IDE = Path.of("C:\\Program Files\\Infineon Technologies");

    private final String nama;
    private Process proses;

    static {
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            for (Simulator s : values()) {
                s.matikan();
            }
        }));
    }

    Simulator(String nama) {
        this.nama = nama;
    }

    public String nama() {
        return nama;
    }

    /** Benar kalau aplikasi ini yang menyalakannya dan masih jalan. */
    public synchronized boolean nyala() {
        return proses != null && proses.isAlive();
    }

    /** Simulator Oracle dan kuncinya ada di repo; simulator Infineon ada di Java Card IDE. */
    public boolean perluRepo() {
        return this == ORACLE && Repo.berkas("cli-test/simulator/jcsw.exe") == null;
    }

    public synchronized void nyalakan() throws Exception {
        if (nyala()) {
            return;
        }
        if (this == INFINEON) {
            // Dua simulator di reader virtual yang sama saling mengganggu; yang dari Java Card IDE langsung dipakai saja.
            if (ProcessHandle.allProcesses().anyMatch(p -> p.info().command().orElse("").endsWith("WinSimulatorRelease.exe"))) {
                return;
            }
            // Argumen sama dengan yang dipakai Java Card IDE untuk SLJ38Gxymm1aX.
            jalankan(cariInfineon(), "-readerNumber=0", "-isdScpConfig=0x03:0x10", "-nvmSize=236544", "-ramSize=7868", "-stckPreScal=13");
            return;
        }
        Path exe = Repo.berkas("cli-test/simulator/jcsw.exe");
        Path jar = Repo.berkas("jcdk-simulator-26.0/client/COMService/socketprovider.jar");
        if (exe == null || jar == null) {
            throw new IOException("Simulator Oracle tidak ditemukan. Perlu cli-test\\simulator\\jcsw.exe dan jcdk-simulator-26.0 di sebelah folder emrtd.");
        }
        int port;
        try (ServerSocket s = new ServerSocket(0)) {
            port = s.getLocalPort();
        }
        jalankan(exe, "-p=" + port);
        Thread.sleep(2000); // jcsw tidak memberi tanda kapan soketnya siap
        Pembaca.pakaiOracle("localhost", port, jar);
    }

    private void jalankan(Path exe, String... argumen) throws Exception {
        List<String> p = new java.util.ArrayList<>(List.of(exe.toString()));
        p.addAll(List.of(argumen));
        proses = new ProcessBuilder(p).directory(exe.getParent().toFile()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
        proses.getOutputStream().close();
        Thread.sleep(500);
        if (!proses.isAlive()) {
            throw new IOException("Simulator " + nama + " langsung berhenti (kode " + proses.exitValue() + ")");
        }
    }

    private static Path cariInfineon() throws IOException {
        PathMatcher m = FileSystems.getDefault().getPathMatcher(
                "glob:**/com.infineon.jcide.target.secora.*/JC_Platform/Simulator/*/WinSimulatorRelease.exe");
        if (Files.isDirectory(IDE)) {
            try (Stream<Path> ide = Files.list(IDE)) {
                for (Path d : ide.filter(x -> x.getFileName().toString().startsWith("Java Card IDE")).sorted(java.util.Comparator.reverseOrder()).toList()) {
                    Path plugin = d.resolve("eclipse").resolve("plugins");
                    if (!Files.isDirectory(plugin)) {
                        continue;
                    }
                    try (Stream<Path> s = Files.find(plugin, 5, (f, a) -> a.isRegularFile() && m.matches(f))) {
                        Path f = s.findFirst().orElse(null);
                        if (f != null) {
                            return f;
                        }
                    }
                }
            }
        }
        throw new IOException("Simulator Infineon tidak ditemukan. Pasang Infineon Java Card IDE beserta driver Virtual JC CAD-nya.");
    }

    public synchronized void matikan() {
        if (proses == null) {
            return;
        }
        if (this == ORACLE) {
            Pembaca.lepasOracle();
        }
        proses.destroy();
        proses = null;
    }
}
