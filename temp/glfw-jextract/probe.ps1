Get-ChildItem -Recurse C:\Users\aziml\my_projects\JingZero\src\main\resources\natives\glfw | Where-Object { -not $_.PSIsContainer } | ForEach-Object { $_.FullName + ' ' + $_.Length }
Get-ChildItem -Recurse C:\Users\aziml\my_projects\JingZero\src\main\resources\natives\zstd | Where-Object { -not $_.PSIsContainer } | ForEach-Object { $_.FullName + ' ' + $_.Length }
Get-ChildItem C:\Users\aziml\my_projects\JingZero\temp -Directory | ForEach-Object { $_.Name }
Get-ChildItem 'C:\Users\aziml\my_projects\JingZero\temp\glfw-jextract\glfw-3.5.1\deps\wayland' -Name
Get-ChildItem 'C:\Users\aziml\my_projects\JingZero\temp\glfw-jextract\glfw-3.5.1\include\GLFW' -Name
Get-ChildItem 'C:\Program Files (x86)\Windows Kits\10\Lib' -ErrorAction SilentlyContinue | ForEach-Object { $_.Name }
Get-ChildItem 'C:\Program Files\Microsoft Visual Studio','C:\Program Files (x86)\Microsoft Visual Studio' -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName }
Get-ChildItem C:\Users\aziml\my_projects\JingZero\temp -Recurse -Filter *arm64*.cmake -ErrorAction SilentlyContinue | ForEach-Object { $_.FullName }
