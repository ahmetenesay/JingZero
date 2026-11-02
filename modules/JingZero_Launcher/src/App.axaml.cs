using Avalonia;
using Avalonia.Controls.ApplicationLifetimes;
using Avalonia.Markup.Xaml;
using JingZero_Launcher.ViewModels;
using JingZero_Launcher.Views;

namespace JingZero_Launcher;

/// <summary>
/// Avalonia uygulama sınıfı — başlatma ve tema yapılandırması.
/// </summary>
public partial class App : Application
{
    /// <inheritdoc />
    public override void Initialize()
    {
        AvaloniaXamlLoader.Load(this);
    }

    /// <inheritdoc />
    public override void OnFrameworkInitializationCompleted()
    {
        // Desktop lifetime — ana pencereyi oluştur
        if (ApplicationLifetime is IClassicDesktopStyleApplicationLifetime desktop)
        {
            desktop.MainWindow = new MainWindow
            {
                DataContext = new LauncherViewModel(),
            };
        }

        base.OnFrameworkInitializationCompleted();
    }
}
