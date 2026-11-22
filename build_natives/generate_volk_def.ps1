$volkH = Get-Content 'C:\VulkanSDK\1.4.357.0\Include\Volk\volk.h'
$defLines = [System.Collections.Generic.List[string]]::new()
$defLines.Add("EXPORTS")

# Core Volk functions
$volkFuncs = @(
    "volkInitialize",
    "volkInitializeCustom",
    "volkFinalize",
    "volkGetInstanceVersion",
    "volkLoadInstance",
    "volkLoadInstanceOnly",
    "volkLoadDevice",
    "volkGetLoadedInstance",
    "volkGetLoadedDevice",
    "volkLoadInstanceTable",
    "volkLoadDeviceTable"
)

foreach ($f in $volkFuncs) {
    $defLines.Add("    $f")
}

# All function pointer variables
$added = [System.Collections.Generic.HashSet[string]]::new()
foreach ($line in $volkH) {
    if ($line -match '^extern\s+PFN_(\w+)\s+(\w+);') {
        $name = $Matches[2]
        if ($added.Add($name)) {
            $defLines.Add("    $name DATA")
        }
    }
}

[System.IO.File]::WriteAllLines("C:\Users\aziml\my_projects\JingZero\build_natives\volk.def", $defLines)
Write-Host "Clean volk.def generated with lines: $($defLines.Count)"
