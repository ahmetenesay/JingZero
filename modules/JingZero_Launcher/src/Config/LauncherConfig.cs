using System;
using System.IO;
using System.Reflection;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace JingZero_Launcher.Config;

/// <summary>
/// Root configuration class for JingZero Launcher.
/// </summary>
public class LauncherConfig
{
    /// <summary>
    /// JDK-specific configuration.
    /// </summary>
    public JdkConfig Jdk { get; set; } = new JdkConfig();

    /// <summary>
    /// Logging configuration.
    /// </summary>
    public LoggingConfig Logging { get; set; } = new LoggingConfig();

    /// <summary>
    /// UI configuration.
    /// </summary>
    public UiConfig Ui { get; set; } = new UiConfig();

    /// <summary>
    /// Game-specific configuration.
    /// </summary>
    public GameConfig Game { get; set; } = new GameConfig();

    /// <summary>
    /// Harici launcher.json dosyasından yapılandırmayı yükler.
    /// Eğer dosya yoksa veya okunamazsa, embedded resource fallback kullanılır.
    /// Bu sayede kullanıcı config'i dışarıdan düzenleyebilir.
    /// </summary>
    public static LauncherConfig Load()
    {
        // 1. Önce harici dosyayı dene
        var configPath = GetConfigPath("launcher.json");
        if (File.Exists(configPath))
        {
            try
            {
                var json = File.ReadAllText(configPath);
                var config = JsonSerializer.Deserialize<LauncherConfig>(json, new JsonSerializerOptions
                {
                    PropertyNameCaseInsensitive = true,
                });
                Console.WriteLine($"✅ Config harici dosyadan yüklendi: {configPath}");
                return config ?? new LauncherConfig();
            }
            catch (Exception ex)
            {
                Console.WriteLine($"⚠️ Harici config okuma hatası, embedded fallback kullanılıyor: {ex.Message}");
            }
        }

        // 2. Harici dosya yoksa, embedded resource kullan
        Console.WriteLine("ℹ️ Harici config dosyası bulunamadı, embedded resource kullanılıyor");
        return LoadFromEmbedded();
    }

    /// <summary>
    /// DLL içine gömülü (embedded resource) launcher.json dosyasından yapılandırmayı yükler.
    /// Harici dosya yoksa fallback olarak kullanılır.
    /// </summary>
    public static LauncherConfig LoadFromEmbedded()
    {
        try
        {
            var assembly = Assembly.GetExecutingAssembly();
            var resourceName = "JingZero_Launcher.config.launcher.json";

            using var stream = assembly.GetManifestResourceStream(resourceName);
            if (stream == null)
            {
                Console.WriteLine($"⚠️ Embedded resource bulunamadı: {resourceName}");
                Console.WriteLine("Mevcut embedded resources:");
                foreach (var name in assembly.GetManifestResourceNames())
                {
                    Console.WriteLine($"  - {name}");
                }
                return new LauncherConfig(); // Default değerler döndür
            }

            using var reader = new StreamReader(stream);
            var json = reader.ReadToEnd();
            var config = JsonSerializer.Deserialize<LauncherConfig>(json, new JsonSerializerOptions
            {
                PropertyNameCaseInsensitive = true,
            });

            return config ?? new LauncherConfig();
        }
        catch (Exception ex)
        {
            Console.WriteLine($"⚠️ Config yükleme hatası: {ex.Message}");
            return new LauncherConfig(); // Default değerler döndür
        }
    }

    /// <summary>
    /// Config'i harici JSON dosyasına kaydeder.
    /// </summary>
    public void Save()
    {
        try
        {
            var configPath = GetConfigPath("launcher.json");
            var directory = Path.GetDirectoryName(configPath);
            if (!string.IsNullOrEmpty(directory) && !Directory.Exists(directory))
            {
                Directory.CreateDirectory(directory);
            }

            var json = JsonSerializer.Serialize(this, new JsonSerializerOptions
            {
                WriteIndented = true,
                PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
            });
            File.WriteAllText(configPath, json);
            Console.WriteLine($"✅ Config kaydedildi: {configPath}");
        }
        catch (Exception ex)
        {
            Console.WriteLine($"❌ Config kaydetme hatası: {ex.Message}");
        }
    }

    /// <summary>
    /// Config dizinindeki bir dosyanın tam yolunu döndürür.
    /// </summary>
    private static string GetConfigPath(string fileName)
    {
        // Çalıştırılabilir dosyanın yanındaki config klasörünü kullan
        var basePath = AppContext.BaseDirectory;
        var configPath = Path.Combine(basePath, "config", fileName);

        // Eğer bulamazsa, bir üst dizinde dene (publish sonrası için)
        if (!File.Exists(configPath))
        {
            var parentPath = Path.Combine(Path.GetDirectoryName(basePath) ?? basePath, "config", fileName);
            if (File.Exists(parentPath))
            {
                return parentPath;
            }
        }

        return configPath;
    }

    /// <summary>
    /// DLL içine gömülü jvm-args-default.json dosyasının ham JSON içeriğini döndürür.
    /// </summary>
    public static string LoadJvmArgsDefaultJson()
    {
        try
        {
            var assembly = Assembly.GetExecutingAssembly();
            var resourceName = "JingZero_Launcher.config.jvm-args-default.json";

            using var stream = assembly.GetManifestResourceStream(resourceName);
            if (stream == null)
            {
                return "{}";
            }

            using var reader = new StreamReader(stream);
            return reader.ReadToEnd();
        }
        catch
        {
            return "{}";
        }
    }
}

/// <summary>
/// JDK installation and runtime configuration.
/// </summary>
public class JdkConfig
{
    /// <summary>
    /// Path to the LonelJDK installation directory.
    /// Can be absolute or relative to the launcher executable.
    /// </summary>
    public string InstallationPath { get; set; } = "./jdk/loneljdk";

    /// <summary>
    /// Expected JDK version string for validation.
    /// </summary>
    public string ExpectedVersion { get; set; } = "25";

    /// <summary>
    /// Default JVM arguments for launching Minecraft.
    /// </summary>
    public List<string> DefaultJvmArgs { get; set; } = new()
    {
        "-Xmx4G",
        "-Xms2G",
        "-XX:+UseShenandoahGC",
        "-XX:ShenandoahGCHeuristics=aggressive",
        "-XX:+UnlockExperimentalVMOptions",
        "-XX:+EnableJVMCompilationPolicy",
        "-Dfml.ignoreInvalidMinecraftCertificates=true",
        "-Dfml.ignorePatchDiscrepancies=true"
    };

    /// <summary>
    /// Additional JVM arguments specific to JingZero.
    /// </summary>
    public List<string> JingZeroJvmArgs { get; set; } = new()
    {
        // Panama FFM settings
        "--enable-native-access=ALL-UNNAMED",
        "-Djdk.foreign.access=allowed",
        "-Djdk.foreign.memory=allowed",
        "-Djdk.foreign.linker=allowed",
        
        // GC tuning for low-latency
        "-XX:+UseStringDeduplication",
        "-XX:G1HeapRegionSize=4M",
        
        // Native library paths for JingZero modules
        "-Djava.library.path=./native"
    };

    /// <summary>
    /// Maximum heap size in MB.
    /// </summary>
    public int MaxHeapMb { get; set; } = 4096;

    /// <summary>
    /// Initial heap size in MB.
    /// </summary>
    public int InitialHeapMb { get; set; } = 2048;
}

/// <summary>
/// Logging configuration.
/// </summary>
public class LoggingConfig
{
    /// <summary>
    /// Minimum log level (Trace, Debug, Information, Warning, Error, Critical).
    /// </summary>
    public string Level { get; set; } = "Information";

    /// <summary>
    /// Enable file logging.
    /// </summary>
    public bool EnableFileLogging { get; set; } = true;

    /// <summary>
    /// Log file path.
    /// </summary>
    public string LogFilePath { get; set; } = "./logs/launcher.log";
}

/// <summary>
/// UI configuration.
/// </summary>
public class UiConfig
{
    /// <summary>
    /// Window title.
    /// </summary>
    public string WindowTitle { get; set; } = "JingZero Launcher - LonelJDK";

    /// <summary>
    /// Window width in pixels.
    /// </summary>
    public int WindowWidth { get; set; } = 900;

    /// <summary>
    /// Window height in pixels.
    /// </summary>
    public int WindowHeight { get; set; } = 600;

    /// <summary>
    /// Enable GPU acceleration for UI rendering.
    /// </summary>
    public bool EnableGpuAcceleration { get; set; } = true;

    /// <summary>
    /// UI theme (Light/Dark).
    /// </summary>
    public string Theme { get; set; } = "Dark";
}

/// <summary>
/// Game-specific configuration.
/// </summary>
public class GameConfig
{
    /// <summary>
    /// Minecraft version to launch.
    /// </summary>
    public string MinecraftVersion { get; set; } = "1.21.4";

    /// <summary>
    /// Forge version.
    /// </summary>
    public string ForgeVersion { get; set; } = "54.0.0";

    /// <summary>
    /// Game resolution width.
    /// </summary>
    public int GameWidth { get; set; } = 1920;

    /// <summary>
    /// Game resolution height.
    /// </summary>
    public int GameHeight { get; set; } = 1080;

    /// <summary>
    /// Enable fullscreen mode.
    /// </summary>
    public bool Fullscreen { get; set; } = false;
}
