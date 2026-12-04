@echo off
call "C:\Program Files\Microsoft Visual Studio\18\Community\VC\Auxiliary\Build\vcvarsall.bat" x64_arm64 || exit /b 1
set SRC=C:\Users\aziml\my_projects\JingZero\temp\glfw-jextract\glfw-3.5.1
set B=C:\Users\aziml\my_projects\JingZero\temp\glfw-jextract\build-winarm64
rmdir /s /q %B% 2>nul
where cmake ninja
cmake -S %SRC% -B %B% -G Ninja -DCMAKE_BUILD_TYPE=Release -DBUILD_SHARED_LIBS=ON -DCMAKE_SYSTEM_NAME=Windows -DCMAKE_SYSTEM_PROCESSOR=ARM64 -DCMAKE_C_COMPILER=cl -DGLFW_BUILD_EXAMPLES=OFF -DGLFW_BUILD_TESTS=OFF -DGLFW_BUILD_DOCS=OFF -DUSE_MSVC_RUNTIME_LIBRARY_DLL=ON || exit /b 1
cmake --build %B% || exit /b 1
dir %B%\src\*.dll
