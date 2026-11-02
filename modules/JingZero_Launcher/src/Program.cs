using Avalonia;
using System;

namespace JingZero_Launcher;

/// <summary>
/// JingZero Launcher — Avalonia giriş noktası.
/// Skia GPU backend ile cross-platform (Windows/Linux/macOS) Minecraft launcher.
/// </summary>
public static class Program
{
    /// <summary>
    /// Avalonia uygulamasını başlatır.
    /// </summary>
    [STAThread]
    public static void Main(string[] args)
    {
        BuildApp().StartWithClassicDesktopLifetime(args);
    }

    /// <summary>
    /// Avalonia uygulama instance'ını yapılandırır.
    /// GPU rendering otomatik olarak seçilir:
    /// Windows: D3D11/OpenGL, Linux: Vulkan/OpenGL, macOS: Metal
    /// </summary>
    public static AppBuilder BuildApp()
    {
        return AppBuilder.Configure<App>()
            .UsePlatformDetect()
            .WithInterFont()
            .LogToTrace();
    }
}
