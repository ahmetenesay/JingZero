# JingZero Launcher

**LonelJDK için özel Minecraft launcher'ı — Avalonia UI + Skia GPU Rendering**

[JingZero](../README.md) projesi için geliştirilmiş, cross-platform (Windows/Linux/macOS) Minecraft launcher'ı.

## ✨ Özellikler

- **Avalonia UI** — JetBrains tarafından production'da kullanılan cross-platform UI framework
- **Skia GPU Rendering** — Donanımsal hızlandırmalı rendering (Windows: D3D11/OpenGL, Linux: Vulkan/OpenGL, macOS: Metal)
- **MVVM Pattern** — CommunityToolkit.Mvvm ile temiz mimari
- **Vibrant Tasarım** — Gradient arka planlar, yumuşak animasyonlar, modern koyu tema
- **Self-Contained CLR** — Kullanıcıya .NET kurulumu gerekmez
- **Cross-Platform** — Windows, Linux, macOS desteği

## 🏗️ Teknoloji Yığını

| Bileşen | Teknoloji | Açıklama |
|---------|-----------|----------|
| **UI Framework** | Avalonia 11.3 | Cross-platform XAML UI |
| **Rendering** | SkiaSharp 3.119 | GPU hızlandırmalı 2D rendering |
| **MVVM** | CommunityToolkit.Mvvm | Observable properties, relay commands |
| **Runtime** | .NET 11 | Self-contained embedded CLR |
| **Config** | System.Text.Json | JSON yapılandırma dosyaları |

## 📦 Kurulum

### Gereksinimler

- **.NET 11 SDK** (geliştirme için) — https://dotnet.microsoft.com/download/dotnet/11.0
- **LonelJDK 25** (Minecraft'ı başlatmak için)

### Derleme

```powershell
# Projeyi restore et
dotnet restore

# Projeyi derle
dotnet build

# Çalıştır
dotnet run
```

### Publish (Self-Contained)

```powershell
# Windows için publish
dotnet publish -c Release -r win-x64 --self-contained

# Linux için publish
dotnet publish -c Release -r linux-x64 --self-contained

# macOS için publish
dotnet publish -c Release -r osx-x64 --self-contained
```

## 📁 Proje Yapısı

```
JingZero_Launcher/
├── JingZero_Launcher.csproj      # .NET 11, Avalonia, SkiaSharp
├── config/
│   ├── launcher.json              # Ana yapılandırma
│   └── jvm-args-default.json      # JVM argüman referansı
├── Assets/
│   └── Styles.xaml               # Özel stiller ve renk paleti
└── src/
    ├── Program.cs                 # Avalonia giriş noktası
    ├── App.axaml                  # Uygulama tanımı ve tema
    ├── App.axaml.cs               # Başlatma kodu
    ├── Config/
    │   └── LauncherConfig.cs      # JdkConfig, UiConfig, GameConfig
    ├── Core/
    │   ├── JdkManager.cs          # LonelJDK doğrulama ve başlatma
    │   └── PlatformDetector.cs    # Windows/Linux/macOS tespiti
    ├── ViewModels/
    │   ├── LauncherViewModel.cs   # Ana launcher durumu ve komutları
    │   └── SettingsViewModel.cs   # Ayarlar durumu
    └── Views/
        ├── MainWindow.axaml       # Ana launcher penceresi
        ├── MainWindow.axaml.cs    # Code-behind
        ├── SettingsWindow.axaml   # Ayarlar penceresi
        └── SettingsWindow.axaml.cs # Code-behind
```

## 🎨 Tasarım

### Renk Paleti

| Renk | Kod | Kullanım |
|------|-----|----------|
| **Primary** | `#6C63FF` | Ana butonlar, vurgular |
| **Accent** | `#00D9FF` | İkincil vurgular, hover efektleri |
| **Background** | `#1A1A2E` → `#0F3460` | Gradient arka plan |
| **Surface** | `#16213E` | Kartlar, paneller |
| **Text Primary** | `#FFFFFF` | Ana metin |
| **Text Secondary** | `#B0B0C0` | Alt metin |

### Rendering Backend

Avalonia, **Skia**'yı varsayılan rendering backend olarak kullanır:

- **Windows**: Direct3D 11 veya OpenGL
- **Linux**: Vulkan veya OpenGL
- **macOS**: Metal

**OpenGL/Vulkan kurmaya gerek yok** — Skia kendi başına GPU kullanır.

## ⚙️ Yapılandırma

### `config/launcher.json`

```json
{
  "Jdk": {
    "InstallationPath": "./jdk/loneljdk",
    "ExpectedVersion": "25",
    "MaxHeapMb": 4096,
    "InitialHeapMb": 2048
  },
  "Game": {
    "MinecraftVersion": "1.21.4",
    "GameWidth": 1920,
    "GameHeight": 1080,
    "Fullscreen": false
  },
  "Ui": {
    "Theme": "Dark",
    "EnableGpuAcceleration": true
  }
}
```

## 🚀 Quick Start

```powershell
# Windows (PowerShell)
cd modules/JingZero_Launcher
dotnet run

# Linux/macOS
cd modules/JingZero_Launcher
dotnet run
```

## 🔄 .NET 10'dan .NET 11'e Geçiş

`.csproj` dosyasında tek satır değiştirin:

```xml
<!-- .NET 10 -->
<TargetFramework>net10.0</TargetFramework>

<!-- .NET 11 -->
<TargetFramework>net11.0</TargetFramework>
```

## 📝 Notlar

- **Avalonia**, JetBrains tarafından production'da kullanılır (Rider tooling desteği)
- **SkiaSharp**, GPU rendering için otomatik backend seçer — manuel OpenGL/Vulkan kurulumu gerekmez
- **Self-contained publish** ile kullanıcıya .NET kurulumu gerekmez
- **NativeAOT** şu an devre dışı — gelecekte eklenebilir

## 📜 Lisans

Bu proje, ana JingZero projesiyle aynı lisans altında dağıtılır.
