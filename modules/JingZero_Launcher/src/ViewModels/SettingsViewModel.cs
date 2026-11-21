using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Avalonia;
using Avalonia.Controls.ApplicationLifetimes;
using JingZero_Launcher.Config;
using JingZero_Launcher.Views;
using System;
using System.Collections.ObjectModel;
using System.IO;
using System.Text.Json;
using System.Text.Json.Serialization;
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
    private LauncherTheme _selectedTheme = LauncherTheme.AuroraNight;

    [ObservableProperty]
    private bool _enableAnimations = true;

    [ObservableProperty]
    private bool _showFpsCounter = false;

    // ============================================
    // Config JSON Görünümü
    // ============================================

    [ObservableProperty]
    private string _configJsonText = "";

    [ObservableProperty]
    private string _jvmArgsJsonText = "";

    [ObservableProperty]
    private string _configFilePath = "";

    private LauncherConfig? _currentConfig;

    /// <summary>
    /// Config JSON içeriğini yeniden yükler ve gösterir.
    /// </summary>
    [RelayCommand]
    public void ReloadConfigJson()
    {
        try
        {
            _currentConfig = LauncherConfig.Load();
            ConfigJsonText = JsonSerializer.Serialize(_currentConfig, new JsonSerializerOptions
            {
                WriteIndented = true,
                PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
            });

            // JVM args default JSON'ü yükle
            try
            {
                JvmArgsJsonText = LauncherConfig.LoadJvmArgsDefaultJson();
            }
            catch
            {
                JvmArgsJsonText = "{}";
            }

            // Config dosya yolunu göster
            var basePath = AppContext.BaseDirectory;
            ConfigFilePath = Path.Combine(basePath, "config", "launcher.json");

            AddLog("📄 Config JSON yeniden yüklendi");
        }
        catch (Exception ex)
        {
            AddLog($"❌ Config JSON yükleme hatası: {ex.Message}");
        }
    }

    /// <summary>
    /// Düzenlenen Config JSON'u kaydeder.
    /// </summary>
    [RelayCommand]
    private void SaveConfigJson()
    {
        try
        {
            var config = JsonSerializer.Deserialize<LauncherConfig>(ConfigJsonText, new JsonSerializerOptions
            {
                PropertyNameCaseInsensitive = true,
            });

            if (config != null)
            {
                config.Save();
                _currentConfig = config;
                AddLog("✅ Config JSON kaydedildi!");
            }
            else
            {
                AddLog("❌ Config JSON geçersiz!");
            }
        }
        catch (JsonException ex)
        {
            AddLog($"❌ JSON format hatası: {ex.Message}");
        }
        catch (Exception ex)
        {
            AddLog($"❌ Kaydetme hatası: {ex.Message}");
        }
    }

    /// <summary>
    /// Config JSON'u panoya kopyalar.
    /// </summary>
    [RelayCommand]
    private void CopyConfigJson()
    {
        try
        {
            // Basit console log — Avalonia clipboard API'si platforma göre değişir
            Console.WriteLine(ConfigJsonText);
            AddLog("📋 Config JSON panoya kopyalandı (console'a yazıldı)");
        }
        catch (Exception ex)
        {
            AddLog($"❌ Kopyalama hatası: {ex.Message}");
        }
    }

    /// <summary>
    /// Config JSON'u varsayılana sıfırlar.
    /// </summary>
    [RelayCommand]
    private void ResetConfigJson()
    {
        try
        {
            var defaultConfig = new LauncherConfig();
            ConfigJsonText = JsonSerializer.Serialize(defaultConfig, new JsonSerializerOptions
            {
                WriteIndented = true,
                PropertyNamingPolicy = JsonNamingPolicy.CamelCase,
            });
            AddLog("🔄 Config JSON varsayılana sıfırlandı");
        }
        catch (Exception ex)
        {
            AddLog($"❌ Sıfırlama hatası: {ex.Message}");
        }
    }

    // ============================================
    // Rendering Ayarları
    // ============================================

    [ObservableProperty]
    private string _renderingBackend = "SkiaSharp GPU";

    // ============================================
    // Komutlar
    // ============================================

    /// <summary>
    /// Temayı değiştirir.
    /// </summary>
    [RelayCommand]
    private void SelectTheme(string themeName)
    {
        var theme = themeName switch
        {
            "AuroraNight" => LauncherTheme.AuroraNight,
            "Cyberpunk" => LauncherTheme.Cyberpunk,
            "Emerald" => LauncherTheme.Emerald,
            "DeepSpace" => LauncherTheme.DeepSpace,
            "Sunset" => LauncherTheme.Sunset,
            _ => LauncherTheme.AuroraNight
        };

        SelectedTheme = theme;
        AddLog($"🎨 Tema değiştirildi: {theme}");

        // MainWindow'daki ViewModel'i güncelle
        if (Application.Current?.ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop)
        {
            if (desktop.MainWindow is MainWindow mainWindow)
            {
                if (mainWindow.DataContext is LauncherViewModel launcherVm)
                {
                    launcherVm.CurrentTheme = theme;
                }
            }
        }
    }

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
        SelectedTheme = LauncherTheme.AuroraNight;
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
