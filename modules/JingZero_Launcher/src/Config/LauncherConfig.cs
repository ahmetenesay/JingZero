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
    /// Minimum log level (0=Trace, 1=Debug, 2=Information, 3=Warning, 4=Error, 5=Critical).
    /// </summary>
    public int Level { get; set; } = 2;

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
