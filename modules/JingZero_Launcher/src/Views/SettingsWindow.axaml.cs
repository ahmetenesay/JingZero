using Avalonia.Controls;
using Avalonia.Markup.Xaml;

namespace JingZero_Launcher.Views;

/// <summary>
/// Ayarlar penceresi — tab'lı yapı ile JDK, oyun, JVM ve görünüm ayarları.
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
    }
}
