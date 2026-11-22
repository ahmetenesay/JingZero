$nm = "C:\Program Files\LLVM\clang+llvm-22.1.5-x86_64-pc-windows-msvc\bin\llvm-nm.exe"
$lib = "C:\VulkanSDK\1.4.357.0\Lib\volk.lib"
$symbols = & $nm -g --defined-only $lib
$defLines = [System.Collections.Generic.List[string]]::new()
$defLines.Add("EXPORTS")

foreach ($s in $symbols) {
    if ($s -match '^\s*[0-9a-fA-F]+\s+([TC])\s+([a-zA-Z0-9_]+)') {
        $type = $Matches[1]
        $name = $Matches[2]
        if ($type -eq 'C') {
            $defLines.Add("    $name DATA")
        } else {
            $defLines.Add("    $name")
        }
    }
}

[System.IO.File]::WriteAllLines("C:\Users\aziml\my_projects\JingZero\build_natives\volk.def", $defLines)
Write-Host "volk.def generated with lines: $($defLines.Count)"
