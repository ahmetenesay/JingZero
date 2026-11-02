using System.Diagnostics;
using System.Text;
using JingZero_Launcher.Config;

namespace JingZero_Launcher.Core;

/// <summary>
/// Manages LonelJDK installation validation, JVM argument building, and process launching.
/// </summary>
public class JdkManager
{
    private readonly JdkConfig _config;

    /// <summary>
    /// Resolved path to the LonelJDK installation.
    /// </summary>
    public string JdkPath { get; private set; } = string.Empty;

    /// <summary>
    /// Path to the java executable (cross-platform).
    /// </summary>
    public string JavaExecutable => Path.Combine(JdkPath, "bin", PlatformDetector.GetJavaExecutableName());

    /// <summary>
    /// Detected JDK version string.
    /// </summary>
    public string? DetectedVersion { get; private set; }

    public JdkManager(JdkConfig config)
    {
        _config = config;
        JdkPath = ResolveJdkPath(config.InstallationPath);
    }

    /// <summary>
    /// Resolves the JDK path, supporting both absolute and relative paths.
    /// </summary>
    private string ResolveJdkPath(string? installationPath)
    {
        if (string.IsNullOrWhiteSpace(installationPath))
        {
            return Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "jdk", "loneljdk");
        }

        if (Path.IsPathRooted(installationPath))
        {
            return installationPath;
        }

        return Path.Combine(AppDomain.CurrentDomain.BaseDirectory, installationPath);
    }

    /// <summary>
    /// Validates that the LonelJDK installation exists and is functional.
    /// </summary>
    public bool ValidateJdkInstallation()
    {
        Console.WriteLine($"[DEBUG] Validating JDK installation at: {JdkPath}");

        // Check if JDK directory exists
        if (!Directory.Exists(JdkPath))
        {
            Console.WriteLine($"[ERROR] JDK directory not found: {JdkPath}");
            return false;
        }

        // Check if java.exe exists
        if (!File.Exists(JavaExecutable))
        {
            Console.WriteLine($"[ERROR] Java executable not found: {JavaExecutable}");
            return false;
        }

        // Check if server JVM library exists (cross-platform)
        var jvmLibName = PlatformDetector.GetJvmLibraryName();
        var jvmLibPath = Path.Combine(JdkPath, "bin", "server", jvmLibName);
        if (!File.Exists(jvmLibPath))
        {
            Console.WriteLine($"[WARN] Server JVM library not found: {jvmLibPath}");
            // Not fatal - client JVM might work
        }

        // Try to get version
        if (!TryGetJdkVersion())
        {
            Console.WriteLine("[ERROR] Failed to retrieve JDK version");
            return false;
        }

        Console.WriteLine($"[INFO] JDK validation successful. Version: {DetectedVersion}");
        return true;
    }

    /// <summary>
    /// Attempts to retrieve the JDK version by running java -version.
    /// </summary>
    private bool TryGetJdkVersion()
    {
        try
        {
            using var process = new Process
            {
                StartInfo = new ProcessStartInfo
                {
                    FileName = JavaExecutable,
                    Arguments = "-version",
                    UseShellExecute = false,
                    RedirectStandardError = true,
                    RedirectStandardOutput = true,
                    CreateNoWindow = true
                }
            };

            process.Start();
            process.WaitForExit(5000);

            // Version output goes to stderr
            var versionOutput = process.StandardError.ReadToEnd();
            
            // Parse version from output like "java version "25.0.1" 2025-10-15"
            var versionLine = versionOutput.Split('\n').FirstOrDefault(line => 
                line.Contains("java version"));
            
            if (versionLine != null)
            {
                var versionMatch = System.Text.RegularExpressions.Regex.Match(
                    versionLine, @"java version ""(\d+)");
                
                if (versionMatch.Success)
                {
                    DetectedVersion = versionMatch.Groups[1].Value;
                    return true;
                }
            }

            return false;
        }
        catch (Exception ex)
        {
            Console.WriteLine($"[ERROR] Error retrieving JDK version: {ex.Message}");
            return false;
        }
    }

    /// <summary>
    /// Builds the complete JVM argument list for launching Minecraft with JingZero.
    /// </summary>
    public string BuildJvmArguments(string mainClass, string gameDirectory)
    {
        var args = new StringBuilder();
        
        // Memory settings
        args.Append($"-Xmx{_config.MaxHeapMb}M ");
        args.Append($"-Xms{_config.InitialHeapMb}M ");

        // Default JVM args
        foreach (var arg in _config.DefaultJvmArgs)
        {
            args.Append($"{arg} ");
        }

        // JingZero-specific JVM args
        foreach (var arg in _config.JingZeroJvmArgs)
        {
            args.Append($"{arg} ");
        }

        // Game-specific properties
        args.Append($"-Dgame.dir={gameDirectory} ");
        args.Append($"-Duser.dir={gameDirectory} ");
        args.Append($"-Djava.io.tmpdir={Path.Combine(gameDirectory, "tmp")} ");

        // JingZero native library path
        var nativePath = Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "native");
        if (Directory.Exists(nativePath))
        {
            args.Append($"-Djava.library.path={nativePath} ");
        }

        // Main class
        args.Append(mainClass);

        Console.WriteLine($"[DEBUG] Built JVM arguments: {args}");
        return args.ToString().Trim();
    }

    /// <summary>
    /// Launches Minecraft with JingZero using the LonelJDK.
    /// </summary>
    public Process? LaunchMinecraft(string mainClass, string gameDirectory, 
        List<string>? additionalArgs = null)
    {
        if (!ValidateJdkInstallation())
        {
            Console.WriteLine("[ERROR] Cannot launch: JDK validation failed");
            return null;
        }

        var jvmArgs = BuildJvmArguments(mainClass, gameDirectory);

        // Add any additional arguments
        if (additionalArgs != null)
        {
            jvmArgs += " " + string.Join(" ", additionalArgs);
        }

        Console.WriteLine("[INFO] Launching Minecraft with LonelJDK");
        Console.WriteLine($"[INFO] Java: {JavaExecutable}");
        Console.WriteLine($"[INFO] Arguments: {jvmArgs}");

        try
        {
            var process = new Process
            {
                StartInfo = new ProcessStartInfo
                {
                    FileName = JavaExecutable,
                    Arguments = jvmArgs,
                    WorkingDirectory = gameDirectory,
                    UseShellExecute = false,
                    RedirectStandardOutput = true,
                    RedirectStandardError = true,
                    CreateNoWindow = false,
                    WindowStyle = ProcessWindowStyle.Normal
                }
            };

            process.OutputDataReceived += (sender, e) =>
            {
                if (!string.IsNullOrEmpty(e.Data))
                {
                    Console.WriteLine($"[JVM] {e.Data}");
                }
            };
            process.ErrorDataReceived += (sender, e) =>
            {
                if (!string.IsNullOrEmpty(e.Data))
                {
                    Console.WriteLine($"[JVM ERROR] {e.Data}");
                }
            };

            process.Start();
            process.BeginOutputReadLine();
            process.BeginErrorReadLine();

            Console.WriteLine($"[INFO] Minecraft process started with PID: {process.Id}");
            return process;
        }
        catch (Exception ex)
        {
            Console.WriteLine($"[ERROR] Failed to launch Minecraft process: {ex.Message}");
            return null;
        }
    }

    /// <summary>
    /// Gets the list of available native libraries in the JDK (cross-platform).
    /// </summary>
    public List<string> GetAvailableNativeLibraries()
    {
        var libPath = Path.Combine(JdkPath, "bin");
        if (!Directory.Exists(libPath))
        {
            return new List<string>();
        }

        // Cross-platform native library extensions
        var extensions = PlatformDetector.IsWindows 
            ? new[] { "*.dll" }
            : PlatformDetector.IsMacOS 
                ? new[] { "*.dylib" }
                : new[] { "*.so", "*.so.*" };

        var libraries = new List<string>();
        foreach (var ext in extensions)
        {
            libraries.AddRange(Directory.GetFiles(libPath, ext)
                .Select(f => Path.GetFileNameWithoutExtension(f))
                .Where(n => !n.Contains(".so."))); // Remove .so.X suffix
        }

        return libraries.Distinct().OrderBy(n => n).ToList();
    }

    /// <summary>
    /// Checks if a specific JVM option is supported.
    /// </summary>
    public bool IsJvmOptionSupported(string option)
    {
        try
        {
            using var process = new Process
            {
                StartInfo = new ProcessStartInfo
                {
                    FileName = JavaExecutable,
                    Arguments = $"{option} -version",
                    UseShellExecute = false,
                    RedirectStandardError = true,
                    RedirectStandardOutput = true,
                    CreateNoWindow = true
                }
            };

            process.Start();
            process.WaitForExit(3000);
            return process.ExitCode == 0;
        }
        catch
        {
            return false;
        }
    }
}
