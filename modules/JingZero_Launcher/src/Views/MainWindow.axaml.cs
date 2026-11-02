using Avalonia.Controls;
using Avalonia.Markup.Xaml;
using JingZero_Launcher.ViewModels;

namespace JingZero_Launcher.Views;

/// <summary>
/// Ana launcher penceresi — vibrant, modern tasarım.
/// </summary>
public partial class MainWindow : Window
{
    /// <inheritdoc />
    public MainWindow()
    {
        InitializeComponent();
    }

    /// <summary>
    /// XAML'i yükler.
    /// </summary>
    private void InitializeComponent()
    {
        AvaloniaXamlLoader.Load(this);
    }

    /// <summary>
    /// Ayarlar penceresini açar.
    /// </summary>
    public void OpenSettingsWindow()
    {
        var settingsWindow = new SettingsWindow
        {
            Owner = this,
            DataContext = new SettingsViewModel(),
        };

        settingsWindow.ShowDialog(this);
    }
}
