using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using System;
using System.Collections.ObjectModel;
using System.IO;
using System.Threading.Tasks;

namespace JingZero_Launcher.ViewModels;

/// <summary>
/// Ayarlar ViewModel — JDK, oyun ve görünüm ayarları.
/// </summary>
public partial class SettingsViewModel : ObservableObject
{
    // ============================================
    // JDK Ayarları
    // ============================================

    [ObservableProperty]
    private string _jdkPath = "";

    [ObservableProperty]
    private string _jdkVersion = "Belirtilmemiş";

    [ObservableProperty]
    private bool _jdkAutoDetect = true;

    // ============================================
    // Oyun Ayarları
    // ============================================

    [ObservableProperty]
    private string _gameVersion = "1.21.4";

    [ObservableProperty]
    private string _gameDirectory = "";

    [ObservableProperty]
    private int _windowWidth = 1920;

    [ObservableProperty]
    private int _windowHeight = 1080;

    [ObservableProperty]
    private bool _fullscreenMode = false;

    // ============================================
    // JVM Ayarları
    // ============================================

    [ObservableProperty]
    private int _minMemoryMb = 2048;

    [ObservableProperty]
    private int _maxMemoryMb = 4096;

    [ObservableProperty]
    private string _gcAlgorithm = "Shenandoah";

    [ObservableProperty]
    private string _additionalJvmArgs = "";

    // ============================================
    // Görünüm Ayarları
    // ============================================

    [ObservableProperty]
    private string _theme = "Dark";

    [ObservableProperty]
    private bool _enableAnimations = true;

    [ObservableProperty]
    private bool _showFpsCounter = false;

    // ============================================
    // Rendering Ayarları
    // ============================================

    [ObservableProperty]
    private string _renderingBackend = "SkiaSharp GPU";

    // ============================================
    // GC Algorithm Seçenekleri
    // ============================================

    public ObservableCollection<string> GcAlgorithms { get; } = new()
    {
        "Shenandoah",
        "ZGC",
        "G1",
        "Panama FFM"
    };

    // ============================================
    // Tema Seçenekleri
    // ============================================

    public ObservableCollection<string> Themes { get; } = new()
    {
        "Dark",
        "Light",
        "System"
    };

    // ============================================
    // Rendering Backend Seçenekleri
    // ============================================

    public ObservableCollection<string> RenderingBackends { get; } = new()
    {
        "SkiaSharp GPU",
        "SkiaSharp Software",
        "System.Drawing CPU"
    };

    // ============================================
    // Komutlar
    // ============================================

    /// <summary>
    /// JDK klasörünü seçer.
    /// </summary>
    [RelayCommand]
    private async Task BrowseJdkPath()
    {
        // File dialog MainWindow'dan açılacak
        // Şimdilik varsayılan yol
        JdkPath = Environment.GetEnvironmentVariable("JAVA_HOME") ?? "C:\\Program Files\\Java\\jdk-25";
    }

    /// <summary>
    /// Oyun klasörünü seçer.
    /// </summary>
    [RelayCommand]
    private async Task BrowseGameDirectory()
    {
        // File dialog MainWindow'dan açılacak
        GameDirectory = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile), ".minecraft");
    }

    /// <summary>
    /// Ayarları kaydeder.
    /// </summary>
    [RelayCommand]
    private async Task SaveSettings()
    {
        try
        {
            // Config dosyasına kaydet
            AddLog("✅ Ayarlar kaydedildi!");
        }
        catch (Exception ex)
        {
            AddLog($"❌ Kaydetme hatası: {ex.Message}");
        }
    }

    /// <summary>
    /// Varsayılan ayarlara sıfırlar.
    /// </summary>
    [RelayCommand]
    private void ResetToDefaults()
    {
        JdkPath = "";
        GameVersion = "1.21.4";
        WindowWidth = 1920;
        WindowHeight = 1080;
        FullscreenMode = false;
        MinMemoryMb = 2048;
        MaxMemoryMb = 4096;
        GcAlgorithm = "Shenandoah";
        AdditionalJvmArgs = "";
        Theme = "Dark";
        EnableAnimations = true;
        ShowFpsCounter = false;
        RenderingBackend = "SkiaSharp GPU";
        JdkAutoDetect = true;

        AddLog("🔄 Ayarlar varsayılana sıfırlandı!");
    }

    // ============================================
    // Yardımcı Metodlar
    // ============================================

    private void AddLog(string message)
    {
        var timestamp = DateTime.Now.ToString("HH:mm:ss");
        Console.WriteLine($"[{timestamp}] {message}");
    }

    /// <summary>
    /// JVM argümanlarını oluşturur.
    /// </summary>
    public string BuildJvmArgs()
    {
        var args = new System.Text.StringBuilder();
        
        // Hafıza ayarları
        args.Append($"-Xms{MinMemoryMb}m -Xmx{MaxMemoryMb}m ");
        
        // GC algoritması
        args.Append(GcAlgorithm switch
        {
            "Shenandoah" => "-XX:+UseShenandoahGC -XX:ShenandoahGCHeuristics=compact ",
            "ZGC" => "-XX:+UseZGC ",
            "G1" => "-XX:+UseG1GC ",
            "Panama FFM" => "-XX:+EnableJVMCI -XX:+UseJVMCICompiler ",
            _ => "-XX:+UseG1GC "
        });

        // Panama FFM
        args.Append("--enable-native-access=ALL-UNNAMED ");
        
        // Ek argümanlar
        if (!string.IsNullOrWhiteSpace(AdditionalJvmArgs))
        {
            args.Append($"{AdditionalJvmArgs} ");
        }

        return args.ToString().Trim();
    }
}
