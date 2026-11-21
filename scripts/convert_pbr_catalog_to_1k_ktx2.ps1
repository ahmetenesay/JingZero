<#
.SYNOPSIS
    JingZero 1K (1024x1024) Gamma-Corrected UASTC + Zstd + BC7 Metadata KTX2 Auto-PBR Converter.
.DESCRIPTION
    Strictly READ-ONLY scan of:
        C:\Users\aziml\my_projects\Minecraft CS Edition\main\assets\textures\block
    Outputs 1024x1024 mipmapped UASTC KTX2 files with embedded JZ_TARGET_FORMAT (BC7_SRGB / BC7_UNORM)
    and JZ_TEXTURE_ROLE metadata into:
        C:\Users\aziml\my_projects\JingZero\temp
    Incremental by default: only processes new or updated blocks/files!
#>
param(
    [string]$SourceCatalogDir = 'C:\Users\aziml\my_projects\Minecraft CS Edition\main\assets\textures\block',
    [string]$OutputTempDir    = 'C:\Users\aziml\my_projects\JingZero\temp',
    [int]$TargetResolution    = 1024,
    [switch]$ForceRebuild
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

# -----------------------------------------------------------------------------
# 1. Locate toktx.exe & texconv.exe / ffmpeg.exe
# -----------------------------------------------------------------------------
function Find-ToolPath([string[]]$candidates, [string]$cmdName) {
    foreach ($c in $candidates) {
        if ($c -and (Test-Path -LiteralPath $c)) { return $c }
    }
    $cmd = Get-Command $cmdName -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    return $null
}

$ToktxExe = Find-ToolPath @(
    'C:\Program Files\KTX-Software\bin\toktx.exe',
    'C:\VulkanSDK\1.4.357.0\Bin\toktx.exe'
) 'toktx.exe'

if (-not $ToktxExe) {
    throw "toktx.exe bulunamadi! KTX-Software veya Vulkan SDK kurulu olmalidir."
}

$TexconvExe = Find-ToolPath @(
    'C:\Users\aziml\my_projects\JingZero\tools\texconv.exe',
    'C:\VulkanSDK\1.4.357.0\Bin\texconv.exe'
) 'texconv.exe'

$FfmpegExe = Find-ToolPath @() 'ffmpeg.exe'

New-Item -ItemType Directory -Path $OutputTempDir -Force | Out-Null
$ScratchDir = Join-Path $OutputTempDir '_staging_1k_png'
New-Item -ItemType Directory -Path $ScratchDir -Force | Out-Null

# -----------------------------------------------------------------------------
# 2. Helper: Slice 4K Mipmapped BC7 DDS directly at Mip 2 (1024x1024 -> 1x1)
#    or Resize 4K PNG / 1-Mip DDS to 1024x1024 PNG
# -----------------------------------------------------------------------------
# In a 4096x4096 BC7 DX10 DDS (16 bytes per 4x4 block):
#   Header (Magic + DDS_HEADER + DDS_HEADER_DXT10) = 148 bytes
#   Mip 0 (4096x4096) = 16,777,216 bytes
#   Mip 1 (2048x2048) =  4,194,304 bytes
#   Mip 2 (1024x1024) starts at exact byte offset 20,971,668 (size = 1,048,576 bytes)!
function Extract-Mip2DdsFrom4KDds([string]$srcDdsPath, [string]$dstMip2DdsPath) {
    $bytes = [System.IO.File]::ReadAllBytes($srcDdsPath)
    if ($bytes.Length -lt 22020244) { return $false } # Must contain Header(148) + Mip0 + Mip1 + Mip2(1MB)
    # Check 'DDS ' magic (0x20534444), dwHeight=4096 (offset 12), dwWidth=4096 (offset 16), dwMipMapCount >= 3 (offset 28)
    $magic = [System.BitConverter]::ToUInt32($bytes, 0)
    $h     = [System.BitConverter]::ToInt32($bytes, 12)
    $w     = [System.BitConverter]::ToInt32($bytes, 16)
    $mips  = [System.BitConverter]::ToInt32($bytes, 28)
    $fourCC = [System.BitConverter]::ToUInt32($bytes, 84) # 'DX10' = 0x30315844
    if ($magic -ne 0x20534444 -or $w -ne 4096 -or $h -ne 4096 -or $mips -lt 3 -or $fourCC -ne 0x30315844) {
        return $false
    }

    $mip2Offset = 148 + 16777216 + 4194304 # 20,971,668
    $remainingBytes = $bytes.Length - $mip2Offset
    $outBytes = New-Object byte[] (148 + $remainingBytes)

    # Copy 148-byte DX10 DDS header and patch dwHeight=1024, dwWidth=1024, dwPitchOrLinearSize=1048576, dwMipMapCount=(mips - 2)
    [System.Array]::Copy($bytes, 0, $outBytes, 0, 148)
    [System.Array]::Copy([System.BitConverter]::GetBytes([int]1024),    0, $outBytes, 12, 4)
    [System.Array]::Copy([System.BitConverter]::GetBytes([int]1024),    0, $outBytes, 16, 4)
    [System.Array]::Copy([System.BitConverter]::GetBytes([int]1048576), 0, $outBytes, 20, 4)
    [System.Array]::Copy([System.BitConverter]::GetBytes([int]($mips - 2)), 0, $outBytes, 28, 4)

    # Copy Mip 2 (1024x1024) through Mip 12 (1x1) directly without touching Mip 0 or Mip 1!
    [System.Array]::Copy($bytes, $mip2Offset, $outBytes, 148, $remainingBytes)
    [System.IO.File]::WriteAllBytes($dstMip2DdsPath, $outBytes)
    return $true
}

function Convert-SourceTo1KPng([string]$srcPath, [string]$dstPngPath, [int]$res) {
    $ext = [System.IO.Path]::GetExtension($srcPath).ToLowerInvariant()
    if ($ext -eq '.png') {
        $srcImg = [System.Drawing.Image]::FromFile($srcPath)
        try {
            $bmp = New-Object System.Drawing.Bitmap($res, $res, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
            try {
                $g = [System.Drawing.Graphics]::FromImage($bmp)
                try {
                    $g.InterpolationMode  = [System.Drawing.Drawing2D.InterpolationMode]::HighQualityBicubic
                    $g.SmoothingMode      = [System.Drawing.Drawing2D.SmoothingMode]::HighQuality
                    $g.PixelOffsetMode    = [System.Drawing.Drawing2D.PixelOffsetMode]::HighQuality
                    $g.CompositingQuality = [System.Drawing.Drawing2D.CompositingQuality]::HighQuality
                    $g.DrawImage($srcImg, 0, 0, $res, $res)
                } finally {
                    $g.Dispose()
                }
                $bmp.Save($dstPngPath, [System.Drawing.Imaging.ImageFormat]::Png)
            } finally {
                $bmp.Dispose()
            }
        } finally {
            $srcImg.Dispose()
        }
        return $true
    } elseif ($ext -eq '.dds') {
        # Fast-Path: If 4K DDS has pre-baked mip pyramid (22.3 MB, 13 mips), slice directly at Mip 2 (1024x1024)!
        $mip2Dds = Join-Path $ScratchDir ([System.IO.Path]::GetFileNameWithoutExtension($srcPath) + '_mip2.dds')
        $inputForDecode = $srcPath
        $needsResize = $true
        if ($res -eq 1024 -and (Extract-Mip2DdsFrom4KDds $srcPath $mip2Dds)) {
            $inputForDecode = $mip2Dds
            $needsResize = $false
        }
        try {
            if ($TexconvExe) {
                if ($needsResize) {
                    & $TexconvExe -w $res -h $res -ft png -f R8G8B8A8_UNORM -y -o $ScratchDir $inputForDecode | Out-Null
                } else {
                    # Decode Mip 2 (already 1024x1024) directly with zero resampling!
                    & $TexconvExe -ft png -f R8G8B8A8_UNORM -y -o $ScratchDir $inputForDecode | Out-Null
                }
                $generated = Join-Path $ScratchDir ([System.IO.Path]::GetFileNameWithoutExtension($inputForDecode) + '.png')
                if (Test-Path -LiteralPath $generated) {
                    if ($generated -ne $dstPngPath) {
                        Move-Item -LiteralPath $generated -Destination $dstPngPath -Force
                    }
                    return $true
                }
            }
            if ($FfmpegExe) {
                if ($needsResize) {
                    & $FfmpegExe -y -loglevel error -i $inputForDecode -vf "scale=${res}:${res}:flags=lanczos" $dstPngPath
                } else {
                    & $FfmpegExe -y -loglevel error -i $inputForDecode $dstPngPath
                }
                return (Test-Path -LiteralPath $dstPngPath)
            }
        } finally {
            if (Test-Path -LiteralPath $mip2Dds) {
                Remove-Item -LiteralPath $mip2Dds -Force -ErrorAction SilentlyContinue
            }
        }
    }
    return $false
}

# -----------------------------------------------------------------------------
# 3. Helper: Auto-Pack separate _height.png + _smoothness.png + _metallic.png -> 1K _rhgsbm.png
# -----------------------------------------------------------------------------
function Merge-SeparateChannelsTo1KRhgsbm([string]$heightPng, [string]$smoothPng, [string]$metalPng, [string]$dstPngPath, [int]$res) {
    $bmpOut = New-Object System.Drawing.Bitmap($res, $res, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
    $tmpH = Join-Path $ScratchDir '_tmp_h.png'
    $tmpS = Join-Path $ScratchDir '_tmp_s.png'
    $tmpM = Join-Path $ScratchDir '_tmp_m.png'

    $hasH = ($heightPng -and (Test-Path -LiteralPath $heightPng) -and (Convert-SourceTo1KPng $heightPng $tmpH $res))
    $hasS = ($smoothPng -and (Test-Path -LiteralPath $smoothPng) -and (Convert-SourceTo1KPng $smoothPng $tmpS $res))
    $hasM = ($metalPng  -and (Test-Path -LiteralPath $metalPng)  -and (Convert-SourceTo1KPng $metalPng  $tmpM $res))

    $imgH = if ($hasH) { [System.Drawing.Bitmap]::FromFile($tmpH) } else { $null }
    $imgS = if ($hasS) { [System.Drawing.Bitmap]::FromFile($tmpS) } else { $null }
    $imgM = if ($hasM) { [System.Drawing.Bitmap]::FromFile($tmpM) } else { $null }

    try {
        $rect = New-Object System.Drawing.Rectangle(0, 0, $res, $res)
        $dataOut = $bmpOut.LockBits($rect, [System.Drawing.Imaging.ImageLockMode]::WriteOnly, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb)
        $dataH = if ($imgH) { $imgH.LockBits($rect, [System.Drawing.Imaging.ImageLockMode]::ReadOnly, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb) } else { $null }
        $dataS = if ($imgS) { $imgS.LockBits($rect, [System.Drawing.Imaging.ImageLockMode]::ReadOnly, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb) } else { $null }
        $dataM = if ($imgM) { $imgM.LockBits($rect, [System.Drawing.Imaging.ImageLockMode]::ReadOnly, [System.Drawing.Imaging.PixelFormat]::Format32bppArgb) } else { $null }

        $numBytes = $res * $res * 4
        $bufOut = New-Object byte[] $numBytes
        $bufH   = if ($dataH) { New-Object byte[] $numBytes } else { $null }
        $bufS   = if ($dataS) { New-Object byte[] $numBytes } else { $null }
        $bufM   = if ($dataM) { New-Object byte[] $numBytes } else { $null }

        if ($dataH) { [System.Runtime.InteropServices.Marshal]::Copy($dataH.Scan0, $bufH, 0, $numBytes) }
        if ($dataS) { [System.Runtime.InteropServices.Marshal]::Copy($dataS.Scan0, $bufS, 0, $numBytes) }
        if ($dataM) { [System.Runtime.InteropServices.Marshal]::Copy($dataM.Scan0, $bufM, 0, $numBytes) }

        # Format32bppArgb in little-endian memory is [B, G, R, A]
        for ($i = 0; $i -lt $numBytes; $i += 4) {
            $rHeight = if ($bufH) { $bufH[$i + 2] } else { [byte]128 }
            $gSmooth = if ($bufS) { $bufS[$i + 2] } else { [byte]77  }
            $bMetal  = if ($bufM) { $bufM[$i + 2] } else { [byte]0   }

            $bufOut[$i + 0] = $bMetal   # Blue  = Metalness
            $bufOut[$i + 1] = $gSmooth  # Green = Smoothness
            $bufOut[$i + 2] = $rHeight  # Red   = Heightness
            $bufOut[$i + 3] = [byte]255 # Alpha = 1.0
        }

        [System.Runtime.InteropServices.Marshal]::Copy($bufOut, 0, $dataOut.Scan0, $numBytes)
        if ($dataH) { $imgH.UnlockBits($dataH) }
        if ($dataS) { $imgS.UnlockBits($dataS) }
        if ($dataM) { $imgM.UnlockBits($dataM) }
        $bmpOut.UnlockBits($dataOut)
        $bmpOut.Save($dstPngPath, [System.Drawing.Imaging.ImageFormat]::Png)
    } finally {
        if ($imgH) { $imgH.Dispose() }
        if ($imgS) { $imgS.Dispose() }
        if ($imgM) { $imgM.Dispose() }
        $bmpOut.Dispose()
    }
}

# -----------------------------------------------------------------------------
# 4. Helper: Encode 1K PNG -> UASTC + Zstd KTX2 with Gamma & BC7 KVD Metadata
# -----------------------------------------------------------------------------
function Invoke-Toktx1K([string]$inputPng, [string]$outputKtx2, [string]$channelRole) {
    $isSrgb       = ($channelRole -eq 'DIFFUSE')
    $oetf         = if ($isSrgb) { 'srgb' } else { 'linear' }
    $targetFormat = if ($isSrgb) { 'VK_FORMAT_BC7_SRGB_BLOCK' } else { 'VK_FORMAT_BC7_UNORM_BLOCK' }
    $colorSpace   = if ($isSrgb) { 'SRGB' } else { 'LINEAR' }
    $uastcQual    = if ($channelRole -eq 'NORMAL') { '3' } else { '2' }

    $argsList = @(
        '--t2',
        '--encode', 'uastc',
        '--uastc_quality', $uastcQual,
        '--uastc_rdo_l', '1.0',
        '--zcmp', '19',
        '--genmipmap',
        '--assign_oetf', $oetf,
        '--add_key_value', "JZ_TEXTURE_ROLE=$channelRole",
        '--add_key_value', "JZ_TARGET_FORMAT=$targetFormat",
        '--add_key_value', "JZ_COLOR_SPACE=$colorSpace",
        $outputKtx2,
        $inputPng
    )
    & $ToktxExe @argsList | Out-Null
}

# -----------------------------------------------------------------------------
# 5. Resolve Canonical Role & Output BaseName (Auto-fixing catalog typos in temp\)
# -----------------------------------------------------------------------------
function Resolve-ChannelAndNormalizedBase([string]$baseName) {
    # Fix double .png.png or typo suffixes without touching original files
    if ($baseName.EndsWith('.png')) {
        $baseName = $baseName.Substring(0, $baseName.Length - 4)
    }
    $baseName = $baseName -replace '_stanied_glass_pane', '_stained_glass_pane'
    $baseName = $baseName -replace '^sculk_catalyst_hside_rhgsbm_', 'sculk_catalyst_hside_'

    if ($baseName -match '^(.*)_diffuseOriginal$') {
        return @{ Prefix = $Matches[1]; Role = 'DIFFUSE'; Suffix = '_diffuseOriginal' }
    } elseif ($baseName -match '^(.*)_normal$') {
        return @{ Prefix = $Matches[1]; Role = 'NORMAL';  Suffix = '_normal' }
    } elseif ($baseName -match '^(.*)_ao$') {
        return @{ Prefix = $Matches[1]; Role = 'AO';      Suffix = '_ao' }
    } elseif ($baseName -match '^(.*)_edge$') {
        return @{ Prefix = $Matches[1]; Role = 'EDGE';    Suffix = '_edge' }
    } elseif ($baseName -match '^(.*)_rhgsbmt?$') {
        return @{ Prefix = $Matches[1]; Role = 'RHGSBM';  Suffix = '_rhgsbm' }
    } elseif ($baseName -match '^(.*)_(height|smoothness|metallic)$') {
        return @{ Prefix = $Matches[1]; Role = 'SEPARATE_RHG'; SubChannel = $Matches[2] }
    } else {
        # Suffix-less diffuse texture (e.g. purple_wool, red_sandstone_side, red_sandstone_top)
        return @{ Prefix = $baseName; Role = 'DIFFUSE'; Suffix = '_diffuseOriginal' }
    }
}

# -----------------------------------------------------------------------------
# 6. Main Incremental Conversion Loop (100% Read-Only on $SourceCatalogDir)
# -----------------------------------------------------------------------------
Write-Host "================================================================================" -ForegroundColor Cyan
Write-Host " JingZero 1K UASTC/BC7 KTX2 Incremental Catalog Converter" -ForegroundColor Cyan
Write-Host " Source (READ-ONLY) : $SourceCatalogDir"
Write-Host " Target (1K KTX2)   : $OutputTempDir"
Write-Host "================================================================================" -ForegroundColor Cyan

$convertedCount = 0
$skippedCount   = 0

$subFolders = Get-ChildItem -LiteralPath $SourceCatalogDir -Directory
foreach ($folder in $subFolders) {
    $allFiles = Get-ChildItem -LiteralPath $folder.FullName -File | Where-Object { $_.Extension -in '.png', '.dds' }
    if ($allFiles.Count -eq 0) { continue }

    $targetBlockFolder = Join-Path $OutputTempDir $folder.Name
    New-Item -ItemType Directory -Path $targetBlockFolder -Force | Out-Null

    # Group files by (Prefix + Role), preferring .png over .dds when both exist
    $roleJobs = @{}
    $separateRhgGroups = @{}

    foreach ($file in $allFiles) {
        $info = Resolve-ChannelAndNormalizedBase $file.BaseName
        if ($info.Role -eq 'SEPARATE_RHG') {
            $p = $info.Prefix
            if (-not $separateRhgGroups.ContainsKey($p)) { $separateRhgGroups[$p] = @{} }
            $separateRhgGroups[$p][$info.SubChannel] = $file.FullName
            continue
        }
        $jobKey = "$($info.Prefix)|$($info.Role)"
        if (-not $roleJobs.ContainsKey($jobKey) -or $file.Extension -eq '.png') {
            $roleJobs[$jobKey] = @{
                File   = $file
                Prefix = $info.Prefix
                Role   = $info.Role
                Suffix = $info.Suffix
            }
        }
    }

    foreach ($job in $roleJobs.Values) {
        $srcFile = $job.File
        $outKtx2 = Join-Path $targetBlockFolder "$($job.Prefix)$($job.Suffix).ktx2"

        if ((-not $ForceRebuild) -and (Test-Path -LiteralPath $outKtx2)) {
            $outItem = Get-Item -LiteralPath $outKtx2
            if ($outItem.LastWriteTimeUtc -ge $srcFile.LastWriteTimeUtc) {
                $skippedCount++
                continue
            }
        }

        $stagingPng = Join-Path $ScratchDir "$($job.Prefix)$($job.Suffix)_1k.png"
        if (Convert-SourceTo1KPng $srcFile.FullName $stagingPng $TargetResolution) {
            Invoke-Toktx1K $stagingPng $outKtx2 $job.Role
            Remove-Item -LiteralPath $stagingPng -Force -ErrorAction SilentlyContinue
            $convertedCount++
            Write-Host "[OK] $($folder.Name)/$($job.Prefix)$($job.Suffix).ktx2 ($($job.Role))" -ForegroundColor Green
        }
    }

    # If a prefix has separate _height/_smoothness/_metallic PNGs but no combined _rhgsbm yet, synthesize 1K _rhgsbm.ktx2
    foreach ($p in $separateRhgGroups.Keys) {
        $outRhgKtx2 = Join-Path $targetBlockFolder "${p}_rhgsbm.ktx2"
        if ((-not $ForceRebuild) -and (Test-Path -LiteralPath $outRhgKtx2)) {
            continue
        }
        $chMap = $separateRhgGroups[$p]
        $stagingRhgPng = Join-Path $ScratchDir "${p}_rhgsbm_1k.png"
        Merge-SeparateChannelsTo1KRhgsbm $chMap['height'] $chMap['smoothness'] $chMap['metallic'] $stagingRhgPng $TargetResolution
        if (Test-Path -LiteralPath $stagingRhgPng) {
            Invoke-Toktx1K $stagingRhgPng $outRhgKtx2 'RHGSBM'
            Remove-Item -LiteralPath $stagingRhgPng -Force -ErrorAction SilentlyContinue
            $convertedCount++
            Write-Host "[MERGED-RHGSBM] $($folder.Name)/${p}_rhgsbm.ktx2 (R=Height, G=Smoothness, B=Metallic)" -ForegroundColor Yellow
        }
    }
}

Write-Host "================================================================================" -ForegroundColor Cyan
Write-Host " Tamamlandi! Yeni/Guncellenen: $convertedCount | Atlanan (Zaten Guncel): $skippedCount" -ForegroundColor Cyan
Write-Host "================================================================================" -ForegroundColor Cyan
