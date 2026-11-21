using Avalonia.Controls;
using Avalonia.Markup.Xaml;
using JingZero_Launcher.ViewModels;

namespace JingZero_Launcher.Views;

/// <summary>
/// Ayarlar penceresi — tab'lı yapı ile JDK, oyun, JVM, görünüm ve config JSON ayarları.
/// </summary>
public partial class SettingsWindow : Window
{
    /// <inheritdoc />
    public SettingsWindow()
    {
        InitializeComponent();
    }

    /// <summary>
    /// XAML'i yükler.
    /// </summary>
    private void InitializeComponent()
    {
        AvaloniaXamlLoader.Load(this);
        Loaded += OnLoaded;
    }

    /// <summary>
    /// Pencere yüklendiğinde config JSON içeriğini otomatik yükler.
    /// </summary>
    private void OnLoaded(object? sender, Avalonia.Interactivity.RoutedEventArgs e)
    {
        if (DataContext is SettingsViewModel vm)
        {
            vm.ReloadConfigJson();
        }
    }
}
