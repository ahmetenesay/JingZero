# Build-Installer.ps1
# JingZeroBAFunctions.dll (native C++) derler, sonra Bootstrapper.exe (WiX) uretir ve dist\windows\jzl-1.0.0.exe olarak kopyalar.
# Kullanim: powershell -ExecutionPolicy Bypass -File Build-Installer.ps1
$ErrorActionPreference = 'Stop'
$here = Split-Path -Parent $MyInvocation.MyCommand.Path
$root = Split-Path -Parent $here
$wixVer = '5.0.2'
$cache = Join-Path $env:LOCALAPPDATA 'JingZeroBuild'
New-Item -ItemType Directory -Force -Path $cache | Out-Null

function Get-NuPkg($id) {
    $dir = Join-Path $cache "$id.$wixVer"
    if (-not (Test-Path $dir)) {
        $zip = "$dir.zip"
        $url = "https://api.nuget.org/v3-flatcontainer/$($id.ToLower())/$wixVer/$($id.ToLower()).$wixVer.nupkg"
        Invoke-WebRequest $url -OutFile $zip
        Expand-Archive $zip -DestinationPath $dir -Force
        Remove-Item $zip
    }
    return $dir
}

$fn  = Get-NuPkg 'WixToolset.WixStandardBootstrapperApplicationFunctionApi'
$ba  = Get-NuPkg 'WixToolset.BootstrapperApplicationApi'
$du  = Get-NuPkg 'WixToolset.DUtil'

$vcvars = & "${env:ProgramFiles(x86)}\Microsoft Visual Studio\Installer\vswhere.exe" -latest -products * -requires Microsoft.VisualStudio.Component.VC.Tools.x86.x64 -property installationPath
$vcvars = Join-Path $vcvars 'VC\Auxiliary\Build\vcvars64.bat'

$cl = "call `"$vcvars`" >nul && cd /d `"$here`" && cl /nologo /LD /O2 /MT /EHsc /utf-8 " +
      "/I`"$fn\lib\native\include`" /I`"$ba\build\native\include`" /I`"$du\build\native\include`" " +
      "JingZeroBAFunctions.cpp /link /OUT:JingZeroBAFunctions.dll " +
      "`"$fn\lib\native\v14\x64\wixstdfn.lib`" `"$ba\build\native\v14\x64\balutil.lib`" `"$du\build\native\v14\x64\dutil.lib`" " +
      "user32.lib gdi32.lib comctl32.lib uxtheme.lib gdiplus.lib ole32.lib oleaut32.lib advapi32.lib shell32.lib version.lib msi.lib"
cmd /c $cl
if ($LASTEXITCODE -ne 0) { throw 'JingZeroBAFunctions.dll derlenemedi' }

# MSI (bootstrapper icine gomulur)
dotnet build (Join-Path $root 'JingZero_Launcher.wixproj') -c Release
if ($LASTEXITCODE -ne 0) { throw 'MSI derlenemedi' }

dotnet build (Join-Path $here 'Bootstrapper.wixproj') -c Release
if ($LASTEXITCODE -ne 0) { throw 'Bootstrapper derlenemedi' }

$out = Join-Path $root 'dist\windows'
New-Item -ItemType Directory -Force -Path $out | Out-Null
Copy-Item (Join-Path $root 'bin\Release\bootstrapper\Bootstrapper.exe') (Join-Path $out 'jzl-1.0.0.exe') -Force
Copy-Item (Join-Path $root 'bin\Release\JingZero_Launcher.msi') (Join-Path $out 'jzl-1.0.0.msi') -Force
Write-Host "Tamam: $out"
