<#
.SYNOPSIS
    JingZero 1K (1024x1024) Gamma-Corrected UASTC + Zstd + BC7 KVD Metadata Auto-PBR Converter.
.DESCRIPTION
    Strictly READ-ONLY scan of:
        C:\Users\aziml\my_projects\Minecraft CS Edition\main\assets\textures\block
    Outputs 1024x1024 mipmapped UASTC + Zstd19 KTX2 files with:
      - Automatic IEC 61966-2-1 sRGB->Linear pixel repair for DATA maps (Normal/AO/Edge/RHGSBM)
        whose source KTX2/DDS carried KHR_DF_TRANSFER_SRGB (dxgi=99).
      - Verified KTX2 Key-Value Data (JZ_TEXTURE_ROLE, JZ_TARGET_FORMAT, JZ_COLOR_SPACE)
        readable by Ktx2TextureLoader & VulkanPbrMaterialManager.
      - Default scope: all non-empty Vanilla Minecraft blocks (pass -IncludeElements to include CS Edition elements).
#>
param(
    [string]$SourceCatalogDir = 'C:\Users\aziml\my_projects\Minecraft CS Edition\main\assets\textures\block',
    [string]$OutputDir        = 'C:\Users\aziml\my_projects\JingZero\src\main\resources\assets\jing_zero\textures\block',
    [int]$TargetResolution    = 1024,
    [int]$Workers             = 8,
    [switch]$IncludeElements,
    [switch]$CompleteOnly,
    [switch]$ForceRebuild
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

# -----------------------------------------------------------------------------
# 1. C# 5 Compiled Helper: Fast LockBits Gamma Repair, RHGSBM Merge & KTX2 KVD Patcher
# -----------------------------------------------------------------------------
Add-Type -ReferencedAssemblies 'System.Drawing' -TypeDefinition @"
using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

public static class JingZeroPbrConverter {
    private static readonly byte[] SrgbToLinearLut = BuildSrgbToLinearLut();

    private static byte[] BuildSrgbToLinearLut() {
        byte[] lut = new byte[256];
        for (int i = 0; i < 256; i++) {
            double c = i / 255.0;
            double lin = (c <= 0.04045) ? (c / 12.92) : Math.Pow((c + 0.055) / 1.055, 2.4);
            int v = (int)Math.Round(lin * 255.0);
            if (v < 0) v = 0;
            if (v > 255) v = 255;
            lut[i] = (byte)v;
        }
        return lut;
    }

    public static int ReadDfdTransfer(string path) {
        using (var fs = File.OpenRead(path))
        using (var br = new BinaryReader(fs)) {
            byte[] hdr = br.ReadBytes(80);
            if (hdr.Length < 80) return -1;
            uint dfdOff = BitConverter.ToUInt32(hdr, 0x30);
            uint dfdLen = BitConverter.ToUInt32(hdr, 0x34);
            if (dfdLen < 16) return -1;
            fs.Position = dfdOff + 14;
            return fs.ReadByte(); // 1=LINEAR, 2=SRGB
        }
    }

    public static void ResizeAndOptionalLinearizePng(string srcPng, string dstPng, int targetRes, bool applySrgbToLinear) {
        using (var srcImg = Image.FromFile(srcPng)) {
            bool needResize = (srcImg.Width != targetRes || srcImg.Height != targetRes);
            Bitmap work;
            if (needResize) {
                work = new Bitmap(targetRes, targetRes, PixelFormat.Format32bppArgb);
                using (var g = Graphics.FromImage(work)) {
                    g.InterpolationMode = InterpolationMode.HighQualityBicubic;
                    g.SmoothingMode = SmoothingMode.HighQuality;
                    g.PixelOffsetMode = PixelOffsetMode.HighQuality;
                    g.CompositingQuality = CompositingQuality.HighQuality;
                    g.DrawImage(srcImg, 0, 0, targetRes, targetRes);
                }
            } else {
                work = new Bitmap(srcImg.Width, srcImg.Height, PixelFormat.Format32bppArgb);
                using (var g = Graphics.FromImage(work)) {
                    g.DrawImageUnscaled(srcImg, 0, 0);
                }
            }

            try {
                if (applySrgbToLinear) {
                    var rect = new Rectangle(0, 0, work.Width, work.Height);
                    var bd = work.LockBits(rect, ImageLockMode.ReadWrite, PixelFormat.Format32bppArgb);
                    try {
                        int totalBytes = Math.Abs(bd.Stride) * work.Height;
                        byte[] buf = new byte[totalBytes];
                        Marshal.Copy(bd.Scan0, buf, 0, totalBytes);
                        for (int i = 0; i < totalBytes; i += 4) {
                            buf[i]     = SrgbToLinearLut[buf[i]];     // B
                            buf[i + 1] = SrgbToLinearLut[buf[i + 1]]; // G
                            buf[i + 2] = SrgbToLinearLut[buf[i + 2]]; // R
                        }
                        Marshal.Copy(buf, 0, bd.Scan0, totalBytes);
                    } finally {
                        work.UnlockBits(bd);
                    }
                }
                work.Save(dstPng, ImageFormat.Png);
            } finally {
                work.Dispose();
            }
        }
    }

    public static void MergeRhgsbmTo1KPng(string hPng, string sPng, string mPng, string dstPng, int res) {
        byte[] bufH = LoadChannelBytes(hPng, res);
        byte[] bufS = LoadChannelBytes(sPng, res);
        byte[] bufM = LoadChannelBytes(mPng, res);

        using (var bmpOut = new Bitmap(res, res, PixelFormat.Format32bppArgb)) {
            var rect = new Rectangle(0, 0, res, res);
            var bd = bmpOut.LockBits(rect, ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
            try {
                int numBytes = res * res * 4;
                byte[] bufOut = new byte[numBytes];
                for (int i = 0; i < numBytes; i += 4) {
                    bufOut[i + 0] = (bufM != null) ? bufM[i + 2] : (byte)0;
                    bufOut[i + 1] = (bufS != null) ? bufS[i + 2] : (byte)77;
                    bufOut[i + 2] = (bufH != null) ? bufH[i + 2] : (byte)128;
                    bufOut[i + 3] = (byte)255;
                }
                Marshal.Copy(bufOut, 0, bd.Scan0, numBytes);
            } finally {
                bmpOut.UnlockBits(bd);
            }
            bmpOut.Save(dstPng, ImageFormat.Png);
        }
    }

    private static byte[] LoadChannelBytes(string pngPath, int res) {
        if (string.IsNullOrEmpty(pngPath) || !File.Exists(pngPath)) return null;
        using (var srcImg = Image.FromFile(pngPath))
        using (var bmp = new Bitmap(res, res, PixelFormat.Format32bppArgb)) {
            using (var g = Graphics.FromImage(bmp)) {
                g.InterpolationMode = InterpolationMode.HighQualityBicubic;
                g.DrawImage(srcImg, 0, 0, res, res);
            }
            var rect = new Rectangle(0, 0, res, res);
            var bd = bmp.LockBits(rect, ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
            try {
                int numBytes = res * res * 4;
                byte[] buf = new byte[numBytes];
                Marshal.Copy(bd.Scan0, buf, 0, numBytes);
                return buf;
            } finally {
                bmp.UnlockBits(bd);
            }
        }
    }

    public static void PatchKvd(string path, string role, string targetFormat, string colorSpace) {
        byte[] src = File.ReadAllBytes(path);
        uint levelCount = Math.Max(1u, BitConverter.ToUInt32(src, 0x28));
        uint sup = BitConverter.ToUInt32(src, 0x2C);
        uint kvdOff = BitConverter.ToUInt32(src, 0x38);
        uint kvdLen = BitConverter.ToUInt32(src, 0x3C);
        ulong sgdOff = BitConverter.ToUInt64(src, 0x40);

        var entries = new SortedDictionary<string, byte[]>(StringComparer.Ordinal);
        if (kvdOff > 0 && kvdLen > 0) {
            int p = (int)kvdOff;
            int end = p + (int)kvdLen;
            while (p + 4 <= end) {
                int len = BitConverter.ToInt32(src, p);
                p += 4;
                if (len <= 0 || p + len > end) break;
                int nul = Array.IndexOf(src, (byte)0, p, len);
                if (nul > p) {
                    string key = Encoding.UTF8.GetString(src, p, nul - p);
                    int valLen = len - (nul - p) - 1;
                    byte[] val = new byte[valLen];
                    Buffer.BlockCopy(src, nul + 1, val, 0, valLen);
                    entries[key] = val;
                }
                p += (len + 3) & ~3;
            }
        }
        entries["JZ_COLOR_SPACE"]   = Encoding.UTF8.GetBytes(colorSpace + "\0");
        entries["JZ_TARGET_FORMAT"] = Encoding.UTF8.GetBytes(targetFormat + "\0");
        entries["JZ_TEXTURE_ROLE"]  = Encoding.UTF8.GetBytes(role + "\0");

        byte[] newKvd;
        using (var msKvd = new MemoryStream()) {
            foreach (var kv in entries) {
                byte[] kb = Encoding.UTF8.GetBytes(kv.Key);
                int entryLen = kb.Length + 1 + kv.Value.Length;
                msKvd.Write(BitConverter.GetBytes(entryLen), 0, 4);
                msKvd.Write(kb, 0, kb.Length);
                msKvd.WriteByte(0);
                msKvd.Write(kv.Value, 0, kv.Value.Length);
                int pad = ((entryLen + 3) & ~3) - entryLen;
                for (int i = 0; i < pad; i++) msKvd.WriteByte(0);
            }
            newKvd = msKvd.ToArray();
        }

        int insertAt = (kvdOff > 0) ? (int)kvdOff : (int)(BitConverter.ToUInt32(src, 0x30) + BitConverter.ToUInt32(src, 0x34));
        int newAfterKvd = insertAt + newKvd.Length;
        int oldDataStart = (int)sgdOff;
        if (oldDataStart == 0) {
            ulong minLvl = ulong.MaxValue;
            for (int i = 0; i < (int)levelCount; i++) {
                ulong off = BitConverter.ToUInt64(src, 80 + i * 24);
                if (off > 0 && off < minLvl) minLvl = off;
            }
            oldDataStart = (int)minLvl;
        }
        int alignBytes = (sgdOff > 0) ? 8 : ((sup == 0) ? 16 : 4);
        int alignedEnd = (newAfterKvd + alignBytes - 1) & ~(alignBytes - 1);
        int delta = alignedEnd - oldDataStart;

        byte[] dst = new byte[src.Length + delta];
        Buffer.BlockCopy(src, 0, dst, 0, insertAt);
        Buffer.BlockCopy(newKvd, 0, dst, insertAt, newKvd.Length);
        Buffer.BlockCopy(src, oldDataStart, dst, oldDataStart + delta, src.Length - oldDataStart);

        Buffer.BlockCopy(BitConverter.GetBytes((uint)insertAt), 0, dst, 0x38, 4);
        Buffer.BlockCopy(BitConverter.GetBytes((uint)newKvd.Length), 0, dst, 0x3C, 4);
        if (sgdOff > 0) {
            Buffer.BlockCopy(BitConverter.GetBytes(sgdOff + (ulong)delta), 0, dst, 0x40, 8);
        }
        for (int i = 0; i < (int)levelCount; i++) {
            int lOff = 80 + i * 24;
            ulong off = BitConverter.ToUInt64(src, lOff);
            if (off > 0) {
                Buffer.BlockCopy(BitConverter.GetBytes(off + (ulong)delta), 0, dst, lOff, 8);
            }
        }
        File.WriteAllBytes(path, dst);
    }
}
"@

# -----------------------------------------------------------------------------
# 2. Locate KTX-Software CLI (ktx.exe)
# -----------------------------------------------------------------------------
function Find-ToolPath([string[]]$candidates, [string]$cmdName) {
    foreach ($c in $candidates) {
        if ($c -and (Test-Path -LiteralPath $c)) { return $c }
    }
    $cmd = Get-Command $cmdName -ErrorAction SilentlyContinue
    if ($cmd) { return $cmd.Source }
    return $null
}

$KtxExe = Find-ToolPath @(
    'C:\Program Files\KTX-Software\bin\ktx.exe',
    'C:\VulkanSDK\1.4.357.0\Bin\ktx.exe'
) 'ktx.exe'

if (-not $KtxExe) {
    throw "ktx.exe bulunamadi! KTX-Software kurulu olmalidir."
}

New-Item -ItemType Directory -Path $OutputDir -Force | Out-Null
$ScratchRoot = Join-Path $env:TEMP 'jingzero_1k_ktx2_staging'
New-Item -ItemType Directory -Path $ScratchRoot -Force | Out-Null

# CS Edition periodic table element folders (excluded unless -IncludeElements is specified)
$CsElementFolders = [System.Collections.Generic.HashSet[string]]::new([string[]]@(
    'actinium','aluminum','americium','antimony','arsenic','astatin','barium','beryllium','bismuth','boron',
    'cadmium','calcium','carbon','carbonfiber','cerium','cesium','chromium','cobalt','curium','dysprosium',
    'erbium','europium','francium','gadolinium','gallium','germanium','hafnium','holmium','indium','iodine',
    'iridium','lanthanum','lead','limestone','lithium','lutetium','magnesium','manganese','mercury','molybdenum',
    'neodymium','neptunium','nickel','niobium','osmium','palladium','phosphorus','platinum','plutonium','polonium',
    'potassium','praseodymium','promethium','protactinium','purplium','radium','rhenium','rhodium','rubidium',
    'ruthenium','samarium','scandium','selenium','silicium','silver','sodium','strontium','sulphur','tantalum',
    'tellurium','terbium','thallium','thorium','thulium','tin','titanium','tungsten','uranium','vanadium',
    'ytterbium','yttrium','zinc','zirconium'
), [System.StringComparer]::OrdinalIgnoreCase)

function Resolve-ChannelAndNormalizedBase([string]$baseName) {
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
        return @{ Prefix = $baseName; Role = 'DIFFUSE'; Suffix = '_diffuseOriginal' }
    }
}

# -----------------------------------------------------------------------------
# 3. Collect Conversion Jobs (Strictly READ-ONLY on $SourceCatalogDir)
# -----------------------------------------------------------------------------
Write-Host "================================================================================" -ForegroundColor Cyan
Write-Host " JingZero 1K Gamma-Corrected UASTC->BC7 KTX2 Catalog Converter" -ForegroundColor Cyan
Write-Host " Source (READ-ONLY) : $SourceCatalogDir"
Write-Host " Target (1K KTX2)   : $OutputDir"
Write-Host "================================================================================" -ForegroundColor Cyan

$jobs = New-Object 'System.Collections.Generic.List[hashtable]'
$skippedUpToDate = 0
$skippedEmpty    = 0
$skippedElements = 0
$skippedIncomp   = 0
$includedFolders = 0

$subFolders = Get-ChildItem -LiteralPath $SourceCatalogDir -Directory | Sort-Object Name
foreach ($folder in $subFolders) {
    if (-not $IncludeElements -and $CsElementFolders.Contains($folder.Name)) {
        $skippedElements++
        continue
    }

    $allFiles = Get-ChildItem -LiteralPath $folder.FullName -File | Where-Object { $_.Extension -in '.png', '.ktx2' }
    if ($allFiles.Count -eq 0) {
        $skippedEmpty++
        continue
    }

    $roleJobs = @{}
    $separateRhgGroups = @{}
    $faceChannelPresence = @{}

    foreach ($file in $allFiles) {
        $info = Resolve-ChannelAndNormalizedBase $file.BaseName
        $p = $info.Prefix
        if (-not $faceChannelPresence.ContainsKey($p)) { $faceChannelPresence[$p] = @{} }

        if ($info.Role -eq 'SEPARATE_RHG') {
            $faceChannelPresence[$p]['RHGSBM'] = $true
            if (-not $separateRhgGroups.ContainsKey($p)) { $separateRhgGroups[$p] = @{} }
            $separateRhgGroups[$p][$info.SubChannel] = $file.FullName
            continue
        }
        $faceChannelPresence[$p][$info.Role] = $true

        $jobKey = "$p|$($info.Role)"
        # Prefer .png over .ktx2 when both exist
        if (-not $roleJobs.ContainsKey($jobKey) -or $file.Extension -eq '.png') {
            $roleJobs[$jobKey] = @{
                Kind    = 'SINGLE'
                Folder  = $folder.Name
                SrcFile = $file.FullName
                SrcExt  = $file.Extension.ToLowerInvariant()
                SrcTime = $file.LastWriteTimeUtc
                Prefix  = $p
                Role    = $info.Role
                Suffix  = $info.Suffix
            }
        }
    }

    if ($CompleteOnly) {
        $isShared = $folder.Name -in @('wools','concretes','concrete_powders','glass_panes','redstone_lamp')
        $folderComplete = $true
        if (-not $isShared) {
            foreach ($fp in $faceChannelPresence.Keys) {
                $ch = $faceChannelPresence[$fp]
                if (-not ($ch.ContainsKey('DIFFUSE') -and $ch.ContainsKey('NORMAL') -and $ch.ContainsKey('AO') -and $ch.ContainsKey('EDGE') -and $ch.ContainsKey('RHGSBM'))) {
                    $folderComplete = $false
                    break
                }
            }
        }
        if (-not $folderComplete) {
            $skippedIncomp++
            continue
        }
    }

    $targetBlockFolder = Join-Path $OutputDir $folder.Name
    New-Item -ItemType Directory -Path $targetBlockFolder -Force | Out-Null
    $includedFolders++

    foreach ($j in $roleJobs.Values) {
        $outKtx2 = Join-Path $targetBlockFolder "$($j.Prefix)$($j.Suffix).ktx2"
        if ((-not $ForceRebuild) -and (Test-Path -LiteralPath $outKtx2)) {
            $outItem = Get-Item -LiteralPath $outKtx2
            if ($outItem.LastWriteTimeUtc -ge $j.SrcTime) {
                $skippedUpToDate++
                continue
            }
        }
        $j['OutKtx2'] = $outKtx2
        $jobs.Add($j)
    }

    foreach ($p in $separateRhgGroups.Keys) {
        $outRhgKtx2 = Join-Path $targetBlockFolder "${p}_rhgsbm.ktx2"
        $directJobKey = "${p}|RHGSBM"
        if ($roleJobs.ContainsKey($directJobKey)) { continue }
        if ((-not $ForceRebuild) -and (Test-Path -LiteralPath $outRhgKtx2)) {
            continue
        }
        $chMap = $separateRhgGroups[$p]
        $jobs.Add(@{
            Kind    = 'MERGE_RHG'
            Folder  = $folder.Name
            Prefix  = $p
            Role    = 'RHGSBM'
            Suffix  = '_rhgsbm'
            Height  = $chMap['height']
            Smooth  = $chMap['smoothness']
            Metal   = $chMap['metallic']
            OutKtx2 = $outRhgKtx2
        })
    }
}

Write-Host (" Included folders: {0} | Queued jobs: {1} | Up-to-date: {2} | Skipped empty: {3} | Skipped elements: {4}" -f $includedFolders, $jobs.Count, $skippedUpToDate, $skippedEmpty, $skippedElements) -ForegroundColor Yellow

# -----------------------------------------------------------------------------
# 4. Execute Jobs in Parallel via PowerShell RunspacePool
# -----------------------------------------------------------------------------
$sw = [Diagnostics.Stopwatch]::StartNew()
$converted = 0
$gammaRepaired = 0
$failed = 0

if ($jobs.Count -gt 0) {
    $pool = [runspacefactory]::CreateRunspacePool(1, [Math]::Max(1, $Workers))
    $pool.Open()

    $workerScript = {
        param($job, $KtxExe, $ScratchRoot, $TargetResolution)
        $tid = [System.Threading.Thread]::CurrentThread.ManagedThreadId
        $workDir = Join-Path $ScratchRoot "w_$tid"
        New-Item -ItemType Directory -Path $workDir -Force | Out-Null

        $role = $job.Role
        $isSrgb = ($role -eq 'DIFFUSE')
        $targetFmt = if ($isSrgb) { 'VK_FORMAT_BC7_SRGB_BLOCK' } else { 'VK_FORMAT_BC7_UNORM_BLOCK' }
        $colorSpace = if ($isSrgb) { 'SRGB' } else { 'LINEAR' }
        $vkInFmt = if ($isSrgb) { 'R8G8B8A8_SRGB' } else { 'R8G8B8A8_UNORM' }
        $tfFlag = if ($isSrgb) { 'srgb' } else { 'linear' }
        $uastcQual = if ($role -eq 'NORMAL') { '3' } else { '2' }

        $uid = [guid]::NewGuid().ToString('N')
        $rawPng = Join-Path $workDir "${uid}_raw.png"
        $prepPng = Join-Path $workDir "${uid}_prep.png"
        $repairedGamma = $false

        try {
            if ($job.Kind -eq 'MERGE_RHG') {
                [JingZeroPbrConverter]::MergeRhgsbmTo1KPng($job.Height, $job.Smooth, $job.Metal, $prepPng, $TargetResolution)
            } else {
                $applySrgbToLinear = $false
                if ($job.SrcExt -eq '.ktx2') {
                    if (-not $isSrgb) {
                        $srcTf = [JingZeroPbrConverter]::ReadDfdTransfer($job.SrcFile)
                        if ($srcTf -eq 2) {
                            $applySrgbToLinear = $true
                            $repairedGamma = $true
                        }
                    }
                    # Extract mip level 2 (1024x1024) from 4K KTX2 directly, else fallback level 0
                    & $KtxExe extract --level 2 $job.SrcFile $rawPng 2>$null
                    if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $rawPng)) {
                        & $KtxExe extract --level 0 $job.SrcFile $rawPng 2>$null
                    }
                    if (-not (Test-Path -LiteralPath $rawPng)) {
                        throw "ktx extract failed for $($job.SrcFile)"
                    }
                    [JingZeroPbrConverter]::ResizeAndOptionalLinearizePng($rawPng, $prepPng, $TargetResolution, $applySrgbToLinear)
                } else {
                    [JingZeroPbrConverter]::ResizeAndOptionalLinearizePng($job.SrcFile, $prepPng, $TargetResolution, $false)
                }
            }

            $tmpOut = Join-Path $workDir "${uid}_out.ktx2"
            & $KtxExe create --format $vkInFmt --assign-tf $tfFlag --width $TargetResolution --height $TargetResolution --generate-mipmap --encode uastc --uastc-quality $uastcQual --uastc-rdo --uastc-rdo-l 1.0 --zstd 19 --threads 1 $prepPng $tmpOut
            if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $tmpOut)) {
                throw "ktx create failed ($LASTEXITCODE) for $($job.OutKtx2)"
            }

            [JingZeroPbrConverter]::PatchKvd($tmpOut, $role, $targetFmt, $colorSpace)
            Move-Item -LiteralPath $tmpOut -Destination $job.OutKtx2 -Force
            return @{ Ok = $true; GammaFixed = $repairedGamma; Msg = "$($job.Folder)/$($job.Prefix)$($job.Suffix).ktx2" }
        } catch {
            return @{ Ok = $false; GammaFixed = $false; Msg = "$($job.Folder)/$($job.Prefix)$($job.Suffix): $($_.Exception.Message)" }
        } finally {
            if (Test-Path -LiteralPath $rawPng) { Remove-Item -LiteralPath $rawPng -Force -ErrorAction SilentlyContinue }
            if (Test-Path -LiteralPath $prepPng) { Remove-Item -LiteralPath $prepPng -Force -ErrorAction SilentlyContinue }
        }
    }

    $handles = New-Object 'System.Collections.Generic.List[object]'
    foreach ($job in $jobs) {
        $ps = [powershell]::Create()
        $ps.RunspacePool = $pool
        [void]$ps.AddScript($workerScript).AddArgument($job).AddArgument($KtxExe).AddArgument($ScratchRoot).AddArgument($TargetResolution)
        $handles.Add(@{ Ps = $ps; Async = $ps.BeginInvoke() })
    }

    $done = 0
    foreach ($h in $handles) {
        $res = $h.Ps.EndInvoke($h.Async)
        $h.Ps.Dispose()
        $done++
        if ($res.Count -gt 0 -and $res[0].Ok) {
            $converted++
            if ($res[0].GammaFixed) { $gammaRepaired++ }
        } else {
            $failed++
            $errMsg = if ($res.Count -gt 0) { $res[0].Msg } else { "Unknown worker failure" }
            Write-Host "[ERR] $errMsg" -ForegroundColor Red
        }
        if (($done % 50) -eq 0 -or $done -eq $jobs.Count) {
            Write-Host ("  Progress: {0}/{1} ({2:F1}s elapsed, gammaFixed={3}, failed={4})" -f $done, $jobs.Count, $sw.Elapsed.TotalSeconds, $gammaRepaired, $failed) -ForegroundColor Cyan
        }
    }
    $pool.Close()
    $pool.Dispose()
}

if (Test-Path -LiteralPath $ScratchRoot) {
    Remove-Item -LiteralPath $ScratchRoot -Recurse -Force -ErrorAction SilentlyContinue
}

Write-Host "================================================================================" -ForegroundColor Cyan
Write-Host (" Tamamlandi! Olusturulan: {0} | Gama Onarilan DATA: {1} | Atlanan: {2} | Hata: {3} | Sure: {4:F1}s" -f $converted, $gammaRepaired, $skippedUpToDate, $failed, $sw.Elapsed.TotalSeconds) -ForegroundColor Green
Write-Host "================================================================================" -ForegroundColor Cyan
