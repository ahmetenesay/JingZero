param(
    [string]$LogDir = "C:\Users\aziml\my_projects\JingZero\run\logs",
    [string]$ReportOut = "C:\Users\aziml\my_projects\JingZero\build\reports\vk_validation_summary.md"
)

$ErrorActionPreference = "Stop"
$files = Get-ChildItem -Path $LogDir -Filter "vk_val_*.log" -ErrorAction SilentlyContinue | Sort-Object Name
$totalErrors = 0
$totalWarnings = 0
$lines = New-Object System.Collections.Generic.List[string]
$lines.Add("# Vulkan Validation Summary")
$lines.Add("")
$lines.Add("Generated: $(Get-Date -Format 'yyyy-MM-dd HH:mm:ss')")
$lines.Add("")

if (-not $files) {
    $lines.Add("No `vk_val_*.log` files found in `$LogDir`.")
} else {
    foreach ($f in $files) {
        $counts = @{}
        $errCount = 0
        $warnCount = 0
        foreach ($line in (Get-Content $f.FullName -ErrorAction SilentlyContinue)) {
            if ($line -match "^Validation (Error|Warning):\s*\[\s*([^\]]+)\s*\](?:\s*\|\s*MessageID\s*=\s*(0x[0-9a-fA-F]+))?") {
                $sev = $Matches[1]
                $id = $Matches[2].Trim()
                $mid = if ($Matches[3]) { $Matches[3] } else { "" }
                $key = "$sev|$id|$mid"
                if (-not $counts.ContainsKey($key)) { $counts[$key] = 0 }
                $counts[$key]++
                if ($sev -eq "Error") { $errCount++; $totalErrors++ } else { $warnCount++; $totalWarnings++ }
            }
        }
        $lines.Add("## $($f.Name) (Errors: $errCount | Warnings: $warnCount)")
        $lines.Add("")
        if ($counts.Count -eq 0) {
            $lines.Add("- Clean (0 validation errors, 0 warnings).")
        } else {
            $lines.Add("| Severity | Validation ID | MessageID | Count |")
            $lines.Add("|---|---|---|---|")
            foreach ($k in ($counts.Keys | Sort-Object)) {
                $parts = $k.Split('|')
                $lines.Add("| $($parts[0]) | ``$($parts[1])`` | ``$($parts[2])`` | $($counts[$k]) |")
            }
        }
        $lines.Add("")
    }
}

$outDir = Split-Path -Parent $ReportOut
if ($outDir -and -not (Test-Path $outDir)) { New-Item -ItemType Directory -Path $outDir -Force | Out-Null }
$lines | Set-Content -Path $ReportOut -Encoding UTF8
Write-Output "VK_VALIDATION_SUMMARY totalErrors=$totalErrors totalWarnings=$totalWarnings report=$ReportOut"
if ($totalErrors -gt 0) { exit 1 } else { exit 0 }
