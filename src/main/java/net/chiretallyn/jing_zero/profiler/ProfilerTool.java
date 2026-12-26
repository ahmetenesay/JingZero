package net.chiretallyn.jing_zero.profiler;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.stream.Stream;

/**
 * Supported external &amp; in-process native profiling suites integrated under
 * {@code net.chiretallyn.jing_zero.profiler} and controlled via
 * {@code /jz profiler <vtune|advisor|nvtx> <start|stop>}.
 */
public enum ProfilerTool {

    VTUNE("vtune", "Intel VTune Profiler"),
    ADVISOR("advisor", "Intel Advisor"),
    NVTX("nvtx", "NVIDIA NVTX / Nsight Systems");

    private final String cliName;
    private final String displayName;

    ProfilerTool(String cliName, String displayName) {
        this.cliName = cliName;
        this.displayName = displayName;
    }

    public static ProfilerTool fromCliName(String raw) {
        if (raw == null) return null;
        return switch (raw.trim().toLowerCase(Locale.ROOT)) {
            case "vtune" -> VTUNE;
            case "advisor" -> ADVISOR;
            case "nvtx", "nsys", "nsight" -> NVTX;
            default -> null;
        };
    }

    /**
     * Locates Intel VTune CLI executable ({@code vtune.exe} / {@code vtune}).
     */
    public static Optional<Path> resolveVtuneCli() {
        boolean win = isWindows();
        String exe = win ? "vtune.exe" : "vtune";
        List<Path> candidates = new ArrayList<>();
        addPropPath(candidates, "jz.profiler.vtune", exe);
        addEnvSubpath(candidates, "VTUNE_PROFILER_DIR", "bin64", exe);
        addEnvSubpath(candidates, "VTUNE_PROFILER_2025_DIR", "bin64", exe);
        addEnvSubpath(candidates, "ONEAPI_ROOT", "vtune", "latest", "bin64", exe);
        if (win) {
            candidates.add(Path.of("C:\\Program Files (x86)\\Intel\\oneAPI\\vtune\\latest\\bin64\\vtune.exe"));
            candidates.add(Path.of("C:\\Program Files\\Intel\\oneAPI\\vtune\\latest\\bin64\\vtune.exe"));
        } else {
            candidates.add(Path.of("/opt/intel/oneapi/vtune/latest/bin64/vtune"));
            candidates.add(Path.of("/usr/local/bin/vtune"));
        }
        return firstExistingOrOnPath(candidates, exe);
    }

    /**
     * Locates Intel Advisor CLI executable ({@code advisor.exe} / {@code advisor}).
     */
    public static Optional<Path> resolveAdvisorCli() {
        boolean win = isWindows();
        String exe = win ? "advisor.exe" : "advisor";
        List<Path> candidates = new ArrayList<>();
        addPropPath(candidates, "jz.profiler.advisor", exe);
        addEnvSubpath(candidates, "ADVISOR_DIR", "bin64", exe);
        addEnvSubpath(candidates, "ADVISOR_2025_DIR", "bin64", exe);
        addEnvSubpath(candidates, "ONEAPI_ROOT", "advisor", "latest", "bin64", exe);
        if (win) {
            candidates.add(Path.of("C:\\Program Files (x86)\\Intel\\oneAPI\\advisor\\latest\\bin64\\advisor.exe"));
            candidates.add(Path.of("C:\\Program Files\\Intel\\oneAPI\\advisor\\latest\\bin64\\advisor.exe"));
        } else {
            candidates.add(Path.of("/opt/intel/oneapi/advisor/latest/bin64/advisor"));
            candidates.add(Path.of("/usr/local/bin/advisor"));
        }
        return firstExistingOrOnPath(candidates, exe);
    }

    /**
     * Locates NVIDIA Nsight Systems CLI executable ({@code nsys.exe} / {@code nsys}).
     */
    public static Optional<Path> resolveNsysCli() {
        boolean win = isWindows();
        String exe = win ? "nsys.exe" : "nsys";
        List<Path> candidates = new ArrayList<>();
        addPropPath(candidates, "jz.profiler.nsys", exe);
        addEnvSubpath(candidates, "NSYS_HOME", "target-windows-x64", exe);
        addEnvSubpath(candidates, "NSYS_HOME", "host-windows-x64", exe);
        if (win) {
            candidates.add(Path.of("C:\\Program Files\\NVIDIA Corporation\\Nsight Systems 2025.5.2\\target-windows-x64\\nsys.exe"));
            candidates.add(Path.of("C:\\Program Files\\NVIDIA Corporation\\Nsight Systems 2025.5.2\\host-windows-x64\\nsys.exe"));
            addNvidiaProgramFilesMatches(candidates, "Nsight Systems", "target-windows-x64", exe);
            addNvidiaProgramFilesMatches(candidates, "Nsight Systems", "host-windows-x64", exe);
        } else {
            candidates.add(Path.of("/opt/nvidia/nsight-systems/bin/nsys"));
            candidates.add(Path.of("/usr/local/bin/nsys"));
        }
        return firstExistingOrOnPath(candidates, exe);
    }

    /**
     * Locates NVIDIA Nsight Compute CLI executable ({@code ncu.exe} / {@code ncu}).
     */
    public static Optional<Path> resolveNcuCli() {
        boolean win = isWindows();
        String exe = win ? "ncu.exe" : "ncu";
        List<Path> candidates = new ArrayList<>();
        addPropPath(candidates, "jz.profiler.ncu", exe);
        addEnvSubpath(candidates, "NCU_HOME", "host", "target-windows-x64", exe);
        if (win) {
            candidates.add(Path.of("C:\\Program Files\\NVIDIA Corporation\\Nsight Compute 2025.4.1\\host\\target-windows-x64\\ncu.exe"));
            candidates.add(Path.of("C:\\Program Files\\NVIDIA Corporation\\Nsight Compute 2025.4.1\\target\\windows-desktop-win7-x64\\ncu.exe"));
            addNvidiaProgramFilesMatches(candidates, "Nsight Compute", "host\\target-windows-x64", exe);
            addNvidiaProgramFilesMatches(candidates, "Nsight Compute", "target\\windows-desktop-win7-x64", exe);
        } else {
            candidates.add(Path.of("/usr/local/cuda/bin/ncu"));
        }
        return firstExistingOrOnPath(candidates, exe);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static void addPropPath(List<Path> out, String prop, String exeName) {
        String val = System.getProperty(prop);
        if (val == null || val.isBlank()) return;
        Path p = Path.of(val.trim());
        out.add(p);
        out.add(p.resolve(exeName));
    }

    private static void addEnvSubpath(List<Path> out, String envKey, String... parts) {
        String root = System.getenv(envKey);
        if (root == null || root.isBlank()) return;
        Path p = Path.of(root.trim());
        for (String part : parts) {
            p = p.resolve(part);
        }
        out.add(p);
    }

    private static void addNvidiaProgramFilesMatches(List<Path> out, String prefix, String subRel, String exeName) {
        Path base = Path.of("C:\\Program Files\\NVIDIA Corporation");
        if (!Files.isDirectory(base)) return;
        try (Stream<Path> dirs = Files.list(base)) {
            List<Path> matching = dirs
                    .filter(Files::isDirectory)
                    .filter(p -> p.getFileName().toString().startsWith(prefix))
                    .sorted(Comparator.comparing((Path p) -> p.getFileName().toString()).reversed())
                    .toList();
            for (Path dir : matching) {
                out.add(dir.resolve(subRel).resolve(exeName));
            }
        } catch (Throwable ignored) {
        }
    }

    private static Optional<Path> firstExistingOrOnPath(List<Path> candidates, String exeName) {
        for (Path p : candidates) {
            try {
                if (p != null && Files.isRegularFile(p)) {
                    return Optional.of(p.toAbsolutePath().normalize());
                }
            } catch (Throwable ignored) {
            }
        }
        String pathEnv = System.getenv("PATH");
        if (pathEnv != null && !pathEnv.isBlank()) {
            String sep = isWindows() ? ";" : ":";
            for (String entry : pathEnv.split(sep)) {
                if (entry == null || entry.isBlank()) continue;
                try {
                    Path candidate = Path.of(entry.trim()).resolve(exeName);
                    if (Files.isRegularFile(candidate)) {
                        return Optional.of(candidate.toAbsolutePath().normalize());
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return Optional.empty();
    }

    public String cliName() {
        return cliName;
    }

    public String displayName() {
        return displayName;
    }

    public Optional<Path> resolveCliExecutable() {
        return switch (this) {
            case VTUNE -> resolveVtuneCli();
            case ADVISOR -> resolveAdvisorCli();
            case NVTX -> resolveNsysCli();
        };
    }
}
