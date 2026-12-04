$ErrorActionPreference='Continue'
$T='C:\Users\aziml\my_projects\JingZero\temp\glfw-jextract'
$N='C:\Users\aziml\my_projects\JingZero\src\main\resources\natives\glfw'
New-Item -ItemType Directory -Force "$N\windows-arm64" | Out-Null
Copy-Item "$T\build-winarm64\src\glfw3.dll" "$N\windows-arm64\glfw3.dll" -Force
# sysroot headers from WSL
if (Test-Path "$T\sysinc") { Remove-Item -Recurse -Force "$T\sysinc" }
Copy-Item '\\wsl$\Ubuntu\home\chiretallyn\glfwbuild\sysroot\usr\include' "$T\sysinc" -Recurse
@'
#define GLFW_EXPOSE_NATIVE_WIN32
#define GLFW_EXPOSE_NATIVE_WGL
#define GLFW_EXPOSE_NATIVE_COCOA
#define GLFW_EXPOSE_NATIVE_NSGL
#define GLFW_EXPOSE_NATIVE_X11
#define GLFW_EXPOSE_NATIVE_GLX
#define GLFW_EXPOSE_NATIVE_WAYLAND
#include <GLFW/glfw3.h>
#include <GLFW/glfw3native.h>
'@ | Set-Content "$T\glfw_wrapper.h" -Encoding ascii
$out='C:\Users\aziml\my_projects\JingZero\src\main\java'
& 'C:\Program Files\Java\jextract-25\bin\jextract.bat' --output $out --target-package net.chiretallyn.glfw --header-class-name GLFW -I "$T\glfw-3.5.1\include" -I "$T\sysinc" "$T\glfw_wrapper.h" 2>&1 | Select-Object -Last 20
Get-ChildItem 'C:\Users\aziml\my_projects\JingZero\src\main\java\net\chiretallyn\glfw' | Measure-Object | ForEach-Object { $_.Count }
