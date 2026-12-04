$T='C:\Users\aziml\my_projects\JingZero\temp\glfw-jextract'
$out='C:\Users\aziml\my_projects\JingZero\src\main\java'
& 'C:\Program Files\Java\jextract-25\bin\jextract.bat' --output $out --target-package net.chiretallyn.glfw --header-class-name GLFW -I "$T\glfw-3.5.1\include" -I "$T\stub" -I "$T\sysinc" "$T\glfw_wrapper.h" > "$T\jx.log" 2>&1
"exit=$LASTEXITCODE"
Select-String -Path "$T\jx.log" -Pattern 'error|Exception|fatal' | Select-Object -First 10 | ForEach-Object { $_.Line }
(Get-ChildItem "$out\net\chiretallyn\glfw" -Recurse -File | Measure-Object).Count

