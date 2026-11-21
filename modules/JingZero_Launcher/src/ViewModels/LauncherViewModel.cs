using CommunityToolkit.Mvvm.ComponentModel;
using CommunityToolkit.Mvvm.Input;
using Avalonia;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Media;
using Avalonia.Threading;
using JingZero_Launcher.Config;
using JingZero_Launcher.Views;
using System;
using System.Collections.ObjectModel;
using System.ComponentModel;
using System.Threading;
using System.Threading.Tasks;
using System.Timers;

namespace JingZero_Launcher.ViewModels;

/// <summary>
/// Launcher durumları
/// </summary>
public enum LauncherStatus
{
    Idle,
    CheckingJdk,
    Starting,
    Running,
    Stopping,
    Error
}

/// <summary>
/// Tema türleri
/// </summary>
public enum LauncherTheme
{
    AuroraNight,
    Cyberpunk,
    Emerald,
    DeepSpace,
    Sunset
}

/// <summary>
/// Ana launcher ViewModel — tüm UI durumu ve komutları yönetir.
/// </summary>
public partial class LauncherViewModel : ObservableObject, INotifyPropertyChanged
{
    /// <summary>
    /// Varsayılan constructor — config'i harici dosyadan yükler, yoksa embedded fallback kullanır.
    /// </summary>
    public LauncherViewModel()
    {
        LoadConfig();
    }

    /// <summary>
    /// Config'i harici JSON dosyasından yükler; dosya yoksa embedded resource fallback kullanır.
    /// UI değerlerini günceller.
    /// </summary>
    private void LoadConfig()
    {
        try
        {
            var config = LauncherConfig.Load();

            // UI değerlerini config'den yükle
            MinecraftVersion = config.Game.MinecraftVersion;
            MinMemory = config.Jdk.InitialHeapMb;
            MaxMemory = config.Jdk.MaxHeapMb;
            MemorySliderValue = config.Jdk.MaxHeapMb;
            WindowWidth = config.Ui.WindowWidth;
            WindowHeight = config.Ui.WindowHeight;

            AddLog("✅ Config yüklendi");
            AddLog($"🎮 Minecraft {config.Game.MinecraftVersion} | Forge {config.Game.ForgeVersion}");
            AddLog($"💾 Hafıza: {config.Jdk.InitialHeapMb}MB - {config.Jdk.MaxHeapMb}MB");
            AddLog($"🖥️  Çözünürlük: {config.Game.GameWidth}x{config.Game.GameHeight}");
        }
        catch (Exception ex)
        {
            AddLog($"⚠️ Config yükleme hatası, varsayılan değerler kullanılıyor: {ex.Message}");
        }
    }

    // ============================================
    // Uygulama Bilgileri
    // ============================================

    [ObservableProperty]
    private string _applicationTitle = "JingZero Launcher";

    [ObservableProperty]
    private string _applicationVersion = "1.0.0";

    [ObservableProperty]
    private string _minecraftVersion = "1.21.4";

    // ============================================
    // Durum Yönetimi
    // ============================================

    [ObservableProperty]
    private LauncherStatus _status = LauncherStatus.Idle;

    [ObservableProperty]
    private string _statusText = "Hazır";

    [ObservableProperty]
    private double _progressValue;

    [ObservableProperty]
    private bool _progressIndeterminate;

    [ObservableProperty]
    private bool _isLaunchButtonEnabled = true;

    // ============================================
    // JDK Bilgileri
    // ============================================

    [ObservableProperty]
    private string _jdkPath = "LonelJDK yolu ayarlanmadı";

    [ObservableProperty]
    private bool _jdkValid;

    [ObservableProperty]
    private string _jdkStatus = "JDK bulunamadı";

    // ============================================
    // Hafıza Ayarları
    // ============================================

    [ObservableProperty]
    private int _minMemory = 2048;

    [ObservableProperty]
    private int _maxMemory = 4096;

    [ObservableProperty]
    private int _memorySliderValue = 4096;

    partial void OnMemorySliderValueChanged(int value)
    {
        MaxMemory = value;
    }

    // ============================================
    // Tema Ayarları
    // ============================================

    [ObservableProperty]
    private LauncherTheme _currentTheme = LauncherTheme.AuroraNight;

    partial void OnCurrentThemeChanged(LauncherTheme value)
    {
        AddLog($"🎨 Tema değiştirildi: {value}");
    }

    // ============================================
    // Çözünürlük Ayarları
    // ============================================

    [ObservableProperty]
    private int _windowWidth = 1920;

    [ObservableProperty]
    private int _windowHeight = 1080;

    // ============================================
    // Log Mesajları
    // ============================================

    [ObservableProperty]
    private ObservableCollection<string> _logMessages = new();

    // ============================================
    // GIF Carousel (Hero Showcase) — Smooth Crossfade
    // ============================================

    [ObservableProperty]
    private int _currentGifIndex;

    [ObservableProperty]
    private Uri? _gifImage1Uri;

    [ObservableProperty]
    private Uri? _gifImage2Uri;

    [ObservableProperty]
    private double _gifImage1Opacity = 1.0;

    [ObservableProperty]
    private double _gifImage2Opacity = 0.0;

    [ObservableProperty]
    private IBrush _carouselDot1Color = new SolidColorBrush(Color.Parse("#6C63FF"));

    [ObservableProperty]
    private IBrush _carouselDot2Color = new SolidColorBrush(Color.Parse("#6C63FF40"));

    [ObservableProperty]
    private IBrush _carouselDot3Color = new SolidColorBrush(Color.Parse("#6C63FF40"));

    private System.Timers.Timer? _carouselTimer;
    private bool _isTransitioning;

    private const int CarouselIntervalMs = 5000;    // 5 saniyede bir GIF değiştir
    private const int CrossfadeDurationMs = 800;     // 800ms smooth crossfade

    private readonly string[] _gifPaths = new[]
    {
        "Assets/jzl_teaser_1.gif",
        "Assets/jzl_teaser_2.gif",
        "Assets/jzl_teaser_3.gif"
    };

    public event Action<int>? CarouselTick;

    /// <summary>
    /// GIF carousel'ı başlatır.
    /// </summary>
    public void StartCarousel()
    {
        _carouselTimer = new System.Timers.Timer(CarouselIntervalMs);
        _carouselTimer.Elapsed += OnCarouselTick;
        _carouselTimer.Start();
        AddLog("🎞️ GIF carousel başlatıldı");
    }

    /// <summary>
    /// GIF carousel'ı durdurur.
    /// </summary>
    public void StopCarousel()
    {
        _carouselTimer?.Stop();
        _carouselTimer?.Dispose();
        _carouselTimer = null;
        AddLog("🎞️ GIF carousel durduruldu");
    }

    private void OnCarouselTick(object? sender, ElapsedEventArgs e)
    {
        if (_isTransitioning) return;

        int nextIndex = (CurrentGifIndex + 1) % _gifPaths.Length;
        
        // UI thread'e geç
        Dispatcher.UIThread.Post(() =>
        {
            CarouselTick?.Invoke(nextIndex);
        });
    }

    /// <summary>
    /// GIF index'ini günceller (code-behind'dan çağrılır).
    /// </summary>
    public void UpdateGifIndex(int index)
    {
        CurrentGifIndex = index;
    }

    // ============================================
    // Ayarlar Penceresi
    // ============================================

    [ObservableProperty]
    private SettingsViewModel _settingsViewModel = new();

    // ============================================
    // Komutlar
    // ============================================

    /// <summary>
    /// Minecraft'ı başlatır.
    /// </summary>
    [RelayCommand]
    private async Task LaunchGame()
    {
        if (!JdkValid)
        {
            AddLog("❌ LonelJDK bulunamadı! Lütfen ayarlardan JDK yolunu kontrol edin.");
            return;
        }

        IsLaunchButtonEnabled = false;
        Status = LauncherStatus.CheckingJdk;
        StatusText = "JDK kontrol ediliyor...";
        ProgressIndeterminate = true;

        AddLog("🔍 LonelJDK doğrulanıyor...");

        try
        {
            // JDK doğrulama simülasyonu
            await Task.Delay(500);
            
            if (JdkValid)
            {
                AddLog("✅ LonelJDK doğrulandı!");
                Status = LauncherStatus.Starting;
                StatusText = "Minecraft başlatılıyor...";
                ProgressIndeterminate = false;

                // İlerleme simülasyonu
                for (int i = 0; i <= 100; i += 10)
                {
                    ProgressValue = i;
                    StatusText = $"Başlatılıyor... {i}%";
                    await Task.Delay(100);
                }

                Status = LauncherStatus.Running;
                StatusText = "Minecraft çalışıyor";
                AddLog("🎮 Minecraft başarıyla başlatıldı!");
            }
            else
            {
                Status = LauncherStatus.Error;
                StatusText = "JDK hatası";
                AddLog("❌ JDK doğrulama başarısız!");
            }
        }
        catch (Exception ex)
        {
            Status = LauncherStatus.Error;
            StatusText = "Başlatma hatası";
            AddLog($"💥 Hata: {ex.Message}");
        }
        finally
        {
            IsLaunchButtonEnabled = true;
            ProgressIndeterminate = false;
        }
    }

    /// <summary>
    /// Ayarlar penceresini açar.
    /// </summary>
    [RelayCommand]
    private void OpenSettings()
    {
        AddLog("⚙️ Ayarlar açılıyor...");
        
        // MainWindow'dan ayarlar penceresini aç
        if (Application.Current?.ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop)
        {
            if (desktop.MainWindow is MainWindow mainWindow)
            {
                mainWindow.OpenSettingsWindow();
            }
        }
    }

    /// <summary>
    /// Temayı değiştirir.
    /// </summary>
    [RelayCommand]
    private void ChangeTheme(LauncherTheme theme)
    {
        CurrentTheme = theme;
    }

    /// <summary>
    //  JDK durumunu günceller.
    /// </summary>
    public void UpdateJdkStatus(bool isValid, string path, string status)
    {
        JdkValid = isValid;
        JdkPath = path;
        JdkStatus = status;
    }

    // ============================================
    // Yardımcı Metodlar
    // ============================================

    /// <summary>
    /// Log mesajı ekler.
    /// </summary>
    public void AddLog(string message)
    {
        var timestamp = DateTime.Now.ToString("HH:mm:ss");
        LogMessages.Add($"[{timestamp}] {message}");

        // Son 100 mesajı tut
        while (LogMessages.Count > 100)
        {
            LogMessages.RemoveAt(0);
        }
    }

    /// <summary>
    /// Durum metnini otomatik oluşturur.
    /// </summary>
    public string GetStatusDisplayText()
    {
        return Status switch
        {
            LauncherStatus.Idle => "Hazır",
            LauncherStatus.CheckingJdk => "JDK kontrol ediliyor...",
            LauncherStatus.Starting => "Minecraft başlatılıyor...",
            LauncherStatus.Running => "Minecraft çalışıyor",
            LauncherStatus.Stopping => "Minecraft durduruluyor...",
            LauncherStatus.Error => "Hata oluştu",
            _ => "Bilinmeyen durum"
        };
    }
}
