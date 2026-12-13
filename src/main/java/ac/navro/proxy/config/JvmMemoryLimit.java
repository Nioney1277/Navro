package ac.navro.proxy.config;

import java.lang.management.ManagementFactory;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;


public final class JvmMemoryLimit {
    private static final long MIB = 1024L * 1024;
    private static final String APPLIED = "navro.max-memory.applied";

    private JvmMemoryLimit() { }

    static long parse(Object value) {
        String text = String.valueOf(value).trim().toUpperCase(Locale.ROOT);
        if (text.equals("0")) return 0;
        if (!text.matches("[1-9][0-9]*[MG]?")) throw invalid();
        long multiplier = text.endsWith("G") ? 1024 * MIB : MIB;
        String digits = text.endsWith("M") || text.endsWith("G") ? text.substring(0, text.length() - 1) : text;
        try {
            long bytes = Math.multiplyExact(Long.parseLong(digits), multiplier);
            if (bytes < 16 * MIB) throw invalid();
            return bytes;
        } catch (ArithmeticException | NumberFormatException error) {
            throw invalid();
        }
    }

    private static IllegalArgumentException invalid() {
        return new IllegalArgumentException("max-memory must be 0 (JVM default), or at least 16M, e.g. 512M or 2G; numbers are MiB");
    }

    public static List<String> jvmArguments(long bytes, List<String> inherited) {
        var result = new ArrayList<String>();
        for (String argument : inherited) {
            if (bytes != 0 && (argument.startsWith("-Xmx") || argument.startsWith("-Xms")
                    || argument.startsWith("-XX:MaxHeapSize=") || argument.startsWith("-XX:InitialHeapSize=")
                    || argument.startsWith("-XX:SoftMaxHeapSize=") || argument.startsWith("-D" + APPLIED + "="))) continue;
            result.add(argument);
        }
        if (bytes != 0) {

            result.add("-Xms" + Math.min(64 * MIB, bytes));
            result.add("-Xmx" + bytes);
            result.add("-D" + APPLIED + "=" + bytes);
        }
        return result;
    }





    public static List<String> adapterTieredCompilationArguments(List<String> inherited) {
        return inherited.stream()
                .filter(argument -> argument.matches("-XX:TieredStopAtLevel=[1-4]"))
                .toList();
    }

    public static void apply(String mainClass, String[] args) throws Exception {

        String launcher = System.getProperty("navro.launcher.pid");
        if (launcher != null) {
            long launcherPid = Long.parseLong(launcher);
            ProcessHandle parent = ProcessHandle.current().parent()
                    .filter(process -> process.pid() == launcherPid)
                    .orElseThrow(() -> new IllegalStateException("Navro launcher has exited"));
            parent.onExit().thenRun(() -> System.exit(0));
        }
        long bytes = NetworkConfig.loadMaxMemory();
        if (bytes == 0 || Long.toString(bytes).equals(System.getProperty(APPLIED))) return;



        String executable = System.getProperty("os.name").toLowerCase(Locale.ROOT).contains("windows") ? "java.exe" : "java";
        var command = new ArrayList<String>();
        command.add(Path.of(System.getProperty("java.home"), "bin", executable).toString());
        command.addAll(jvmArguments(bytes, ManagementFactory.getRuntimeMXBean().getInputArguments()));
        command.add("-Dnavro.launcher.pid=" + ProcessHandle.current().pid());
        command.addAll(List.of("-cp", System.getProperty("java.class.path"), mainClass));
        command.addAll(List.of(args));
        System.out.println("[Navro] Java maximum heap: " + bytes / MIB + " MiB (max-memory; restart required to change)");
        var builder = new ProcessBuilder(command).inheritIO();


        for (String name : List.of("JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS", "JDK_JAVA_OPTIONS")) {
            builder.environment().remove(name);
        }
        Process child = builder.start();
        Thread shutdown = new Thread(() -> stop(child), "navro-memory-launcher-shutdown");
        Runtime.getRuntime().addShutdownHook(shutdown);
        int exit;
        try {
            exit = child.waitFor();
        } finally {
            stop(child);
            try { Runtime.getRuntime().removeShutdownHook(shutdown); } catch (IllegalStateException ignored) { }
        }
        System.exit(exit);
    }

    private static void stop(Process child) {
        if (!child.isAlive()) return;
        child.destroy();
        try {
            if (!child.waitFor(15, TimeUnit.SECONDS)) child.destroyForcibly();
        } catch (InterruptedException error) {
            Thread.currentThread().interrupt();
            child.destroyForcibly();
        }
    }
}
