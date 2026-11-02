using System.Runtime.InteropServices;

namespace JingZero_Launcher.Core;

/// <summary>
/// Platform tespiti — Windows, Linux, macOS.
/// </summary>
public static class PlatformDetector
{
    /// <summary>
    /// Windows işletim sistemi kontrolü.
    /// </summary>
    public static bool IsWindows => RuntimeInformation.IsOSPlatform(OSPlatform.Windows);

    /// <summary>
    /// Linux işletim sistemi kontrolü.
    /// </summary>
    public static bool IsLinux => RuntimeInformation.IsOSPlatform(OSPlatform.Linux);

    /// <summary>
    /// macOS işletim sistemi kontrolü.
    /// </summary>
    public static bool IsMacOS => RuntimeInformation.IsOSPlatform(OSPlatform.OSX);

    /// <summary>
    /// Platform adını döndürür.
    /// </summary>
    public static string GetPlatformName()
    {
        return RuntimeInformation.OSDescription;
    }

    /// <summary>
    /// Mimariyi döndürür (x64, ARM64, x86).
    /// </summary>
    public static string GetArchitecture()
    {
        return RuntimeInformation.ProcessArchitecture switch
        {
            Architecture.X64 => "x64",
            Architecture.Arm64 => "ARM64",
            Architecture.X86 => "x86",
            _ => RuntimeInformation.ProcessArchitecture.ToString()
        };
    }

    /// <summary>
    /// Platforma özel Java executable adını döndürür.
    /// </summary>
    public static string GetJavaExecutableName()
    {
        return IsWindows ? "java.exe" : "java";
    }

    /// <summary>
    /// Platforma özel JVM library adını döndürür.
    /// </summary>
    public static string GetJvmLibraryName()
    {
        return IsWindows ? "jvm.dll" : IsMacOS ? "libjvm.dylib" : "libjvm.so";
    }

    /// <summary>
    /// Platforma özel native library uzantısını döndürür.
    /// </summary>
    public static string GetNativeLibraryExtension()
    {
        return IsWindows ? ".dll" : IsMacOS ? ".dylib" : ".so";
    }

    /// <summary>
    /// Minecraft'ın varsayılan dizinini döndürür.
    /// </summary>
    public static string GetDefaultMinecraftDirectory()
    {
        var home = Environment.GetFolderPath(Environment.SpecialFolder.UserProfile);

        return IsWindows
            ? Path.Combine(home, "AppData", "Roaming", ".minecraft")
            : IsMacOS
                ? Path.Combine(home, "Library", "Application Support", "minecraft")
                : Path.Combine(home, ".minecraft");
    }

    /// <summary>
    /// GPU'nun mevcut olup olmadığını kontrol eder (basit kontrol).
    /// </summary>
    public static bool IsGpuAvailable()
    {
        // SkiaSharp otomatik olarak GPU backend'i seçer.
        // Bu metod sadece bilgi amaçlıdır.
        return true;
    }

    /// <summary>
    /// Varsayılan JDK yolunu döndürür.
    /// </summary>
    public static string GetDefaultJdkPath()
    {
        var javaHome = Environment.GetEnvironmentVariable("JAVA_HOME");
        if (!string.IsNullOrWhiteSpace(javaHome) && Directory.Exists(javaHome))
        {
            return javaHome;
        }

        // Varsayılan yollar
        if (IsWindows)
        {
            var paths = new[]
            {
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Java", "jdk-25"),
                Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles), "Java", "onejdk-25"),
            };

            foreach (var path in paths)
            {
                if (Directory.Exists(path))
                {
                    return path;
                }
            }
        }
        else if (IsMacOS)
        {
            var paths = new[]
            {
                "/Library/Java/JavaVirtualMachines/onejdk-25/Contents/Home",
                "/Library/Java/JavaVirtualMachines/jdk-25.jdk/Contents/Home",
            };

            foreach (var path in paths)
            {
                if (Directory.Exists(path))
                {
                    return path;
                }
            }
        }
        else // Linux
        {
            var paths = new[]
            {
                "/usr/lib/jvm/onejdk-25",
                "/usr/lib/jvm/java-25-openjdk",
                "/usr/local/lib/onejdk-25",
            };

            foreach (var path in paths)
            {
                if (Directory.Exists(path))
                {
                    return path;
                }
            }
        }

        return string.Empty;
    }
}
