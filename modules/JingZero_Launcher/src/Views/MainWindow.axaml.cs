using Avalonia.Controls;
using Avalonia.Markup.Xaml;
using Avalonia.Media.Imaging;
using JingZero_Launcher.ViewModels;
using System;
using System.Threading.Tasks;

namespace JingZero_Launcher.Views;

/// <summary>
/// Ana launcher penceresi — GIF vitrini + glassmorphism + neon tasarım.
/// </summary>
public partial class MainWindow : Window
{
    private LauncherViewModel? ViewModel => DataContext as LauncherViewModel;

    private readonly string[] _gifPaths = new[]
    {
        "avares://JingZero_Launcher/Assets/jzl_teaser_1.gif",
        "avares://JingZero_Launcher/Assets/jzl_teaser_2.gif",
        "avares://JingZero_Launcher/Assets/jzl_teaser_3.gif"
    };

    private int _currentGifIndex;
    private bool _isTransitioning;
    private const int CrossfadeDurationMs = 800;

    private Bitmap[]? _loadedGifs;

    /// <inheritdoc />
    public MainWindow()
    {
        InitializeComponent();
        Loaded += OnLoaded;
        Closed += (s, e) => ViewModel?.StopCarousel();
    }

    private void OnLoaded(object? sender, System.EventArgs e)
    {
        try
        {
            // GIF'leri Avalonia Bitmap olarak yükle (ilk frame gösterilir)
            _loadedGifs = new Bitmap[_gifPaths.Length];
            int loadedCount = 0;
            for (int i = 0; i < _gifPaths.Length; i++)
            {
                try
                {
                    var uri = new Uri(_gifPaths[i]);
                    var stream = Avalonia.Platform.AssetLoader.Open(uri);
                    if (stream == null)
                    {
                        ViewModel?.AddLog($"⚠️ GIF bulunamadı: {_gifPaths[i]}");
                        continue;
                    }
                    _loadedGifs[i] = new Bitmap(stream);
                    loadedCount++;
                }
                catch (Exception ex)
                {
                    ViewModel?.AddLog($"⚠️ GIF yükleme hatası ({_gifPaths[i]}): {ex.Message}");
                }
            }

            if (loadedCount == 0)
            {
                ViewModel?.AddLog("❌ Hiçbir GIF yüklenemedi — carousel devre dışı");
                return;
            }

            // İlk GIF'leri göster
            if (loadedCount >= 2)
            {
                GifImage1.Source = _loadedGifs[0];
                GifImage2.Source = _loadedGifs[1];
            }
            else if (loadedCount == 1)
            {
                GifImage1.Source = _loadedGifs[0];
            }

            ViewModel?.AddLog($"🎞️ {loadedCount}/3 GIF başarıyla yüklendi");
        }
        catch (Exception ex)
        {
            ViewModel?.AddLog($"⚠️ GIF yükleme hatası: {ex.Message}");
            return;
        }

        var vm = ViewModel;
        if (vm != null)
        {
            vm.StartCarousel();
            vm.CarouselTick += OnCarouselTick;
        }
    }

    private async void OnCarouselTick(int nextIndex)
    {
        if (_isTransitioning || _loadedGifs == null) return;
        _isTransitioning = true;

        try
        {
            // GifImage2'ye yeni GIF'i yükle
            GifImage2.Source = _loadedGifs[nextIndex];

            // Crossfade animasyonu
            var steps = 20;
            var stepMs = CrossfadeDurationMs / steps;

            for (int i = 1; i <= steps; i++)
            {
                double progress = (double)i / steps;
                double eased = progress < 0.5
                    ? 2 * progress * progress
                    : 1 - Math.Pow(-2 * progress + 2, 2) / 2;

                GifImage1.Opacity = 1.0 - eased;
                GifImage2.Opacity = eased;

                await Task.Delay(stepMs);
            }

            // Geçiş tamamlandı
            GifImage1.Source = _loadedGifs[nextIndex];
            GifImage1.Opacity = 1.0;
            GifImage2.Opacity = 0.0;
            _currentGifIndex = nextIndex;

            ViewModel?.UpdateGifIndex(nextIndex);
        }
        catch (Exception ex)
        {
            ViewModel?.AddLog($"⚠️ GIF değiştirme hatası: {ex.Message}");
        }
        finally
        {
            _isTransitioning = false;
        }
    }

    private void InitializeComponent()
    {
        AvaloniaXamlLoader.Load(this);
    }

    public void OpenSettingsWindow()
    {
        var settingsWindow = new SettingsWindow
        {
            DataContext = ViewModel?.SettingsViewModel ?? new SettingsViewModel(),
        };
        settingsWindow.ShowDialog(this);
    }
}
