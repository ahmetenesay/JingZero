param(
    [string]$EntityRoot = 'C:\Users\aziml\my_projects\JingZero\src\main\resources\assets\jing_zero\textures\entity',
    [string]$RawBackupDir = 'C:\Users\aziml\Downloads\raw_entity_textures',
    [int]$TargetResolution = 2048,
    [int]$Workers = 8,
    [switch]$MoveSourcePngsToBackup
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$KtxExe = 'C:\Program Files\KTX-Software\bin\ktx.exe'
if (-not (Test-Path -LiteralPath $KtxExe)) {
    $KtxExe = (Get-Command ktx.exe -ErrorAction Stop).Source
}

# Canonical mapping from source PNG hash/stem token -> Minecraft entity folder/prefix
$EntityMappings = @(
    @{ Token = 'ae473db4'; Name = 'copper_golem'; Emissive = $false },
    @{ Token = 'c67a5e37'; Name = 'copper_golem_oxidized'; Emissive = $false },
    @{ Token = 'Create_2D_bogged_entity_model_70fcb712'; Name = 'bogged'; Emissive = $false },
    @{ Token = 'Create_2D_parched_entity_model_70fcb712'; Name = 'parched'; Emissive = $false },
    @{ Token = '8edc4576'; Name = 'cow'; Emissive = $false },
    @{ Token = '5227f70e'; Name = 'mooshroom_brown'; Emissive = $false },
    @{ Token = '56a5590d'; Name = 'mooshroom_red'; Emissive = $false },
    @{ Token = '4fe33a13'; Name = 'creeper'; Emissive = $false },
    @{ Token = '04186695'; Name = 'creeper_armor'; Emissive = $true },
    @{ Token = '70d28c76'; Name = 'creaking'; Emissive = $true },
    @{ Token = 'b63c3989'; Name = 'evoker'; Emissive = $false },
    @{ Token = '8818baa8'; Name = 'glow_squid'; Emissive = $true },
    @{ Token = '146f6be1'; Name = 'guardian'; Emissive = $true },
    @{ Token = '8cf2115d'; Name = 'elder_guardian'; Emissive = $true },
    @{ Token = '8a24e2be'; Name = 'piglin'; Emissive = $false },
    @{ Token = '67da47db'; Name = 'piglin_brute'; Emissive = $false },
    @{ Token = '9b6284fb'; Name = 'ravager'; Emissive = $false },
    @{ Token = '4dd1829f'; Name = 'sheep'; Emissive = $false },
    @{ Token = 'd626b0f0'; Name = 'cave_spider'; Emissive = $false },
    @{ Token = 'f74315db'; Name = 'spider'; Emissive = $false },
    @{ Token = '8479ad8f'; Name = 'vindicator'; Emissive = $false },
    @{ Token = '8783c3dd'; Name = 'witch'; Emissive = $false },
    @{ Token = '71969539'; Name = 'wither'; Emissive = $true },
    @{ Token = '4ae7c735'; Name = 'blaze'; Emissive = $true },
    @{ Token = '9f7af7a5'; Name = 'dragon_fireball'; Emissive = $true },
    @{ Token = 'c7d00253'; Name = 'enderman'; Emissive = $true },
    @{ Token = '2391f1b3'; Name = 'iron_golem'; Emissive = $false },
    @{ Token = '3bc9a15d'; Name = 'iron_golem_crackiness_high'; Emissive = $false },
    @{ Token = '4cb78cdd'; Name = 'iron_golem_crackiness_medium'; Emissive = $false },
    @{ Token = 'f59f2e32'; Name = 'phantom'; Emissive = $false },
    @{ Token = '688fc9c0'; Name = 'sniffer'; Emissive = $false },
    @{ Token = '09735a84'; Name = 'squid'; Emissive = $false },
    @{ Token = '06f6f26b'; Name = 'strider'; Emissive = $false },
    @{ Token = '52fe734c'; Name = 'strider_cold'; Emissive = $false },
    @{ Token = 'af1391b9'; Name = 'villager'; Emissive = $false },
    @{ Token = 'e66bf040'; Name = 'wandering_trader'; Emissive = $false },
    @{ Token = '06223cf1'; Name = 'warden'; Emissive = $false },
    @{ Token = '68bde55d'; Name = 'warden_bioluminescent_overlay'; Emissive = $true },
    @{ Token = '7d44dd3b'; Name = 'warden_heart'; Emissive = $true },
    @{ Token = '2c3a642a'; Name = 'hoglin'; Emissive = $false },
    @{ Token = '0d88ef82'; Name = 'ender_dragon'; Emissive = $true },
    @{ Token = 'df239908'; Name = 'pillager'; Emissive = $false }
)

Add-Type -ReferencedAssemblies 'System.Drawing' -TypeDefinition @"
using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

public static class JzEntityKtx2Baker {
    private static void RgbToHsv(byte rB, byte gB, byte bB, out float h, out float s, out float v) {
        float r = rB / 255.0f, g = gB / 255.0f, b = bB / 255.0f;
        float max = Math.Max(r, Math.Max(g, b));
        float min = Math.Min(r, Math.Min(g, b));
        float delta = max - min;
        v = max;
        s = (max > 1e-5f) ? (delta / max) : 0.0f;
        if (delta < 1e-5f) h = 0.0f;
        else if (max == r) h = 60.0f * (((g - b) / delta) % 6.0f);
        else if (max == g) h = 60.0f * (((b - r) / delta) + 2.0f);
        else h = 60.0f * (((r - g) / delta) + 4.0f);
        if (h < 0.0f) h += 360.0f;
    }

    private static void ClassifyEntityPixel(string entityName, byte r, byte g, byte b, byte a, out byte metal, out byte smooth) {
        metal = 0;
        smooth = 48; // default matte organic skin / fur / cloth
        if (a == 0) return;

        float h, s, v;
        RgbToHsv(r, g, b, out h, out s, out v);

        // Hue + Category-based classification (NO global neutral->chrome rule!)
        if (entityName.StartsWith("iron_golem")) {
            // Brushed wrought iron body; keep dark mossy vines matte
            bool isMoss = (h >= 75.0f && h <= 160.0f && s >= 0.25f);
            if (!isMoss && s < 0.28f && v >= 0.28f) {
                metal = 230; smooth = 165; return;
            }
            metal = 0; smooth = 55; return;
        }
        if (entityName == "copper_golem") {
            // Fresh copper tones (orange-brown metallic)
            if (h <= 42.0f && s >= 0.28f && v >= 0.22f) {
                metal = 245; smooth = 195; return;
            }
            // Oxidized accents remain matte patina
            metal = 0; smooth = 65; return;
        }
        if (entityName == "copper_golem_oxidized") {
            // Heavily oxidized patina is matte; residual copper patches are semi-metallic
            if (h <= 36.0f && s >= 0.35f && v >= 0.25f) {
                metal = 195; smooth = 135; return;
            }
            metal = 0; smooth = 58; return;
        }
        if (entityName == "piglin" || entityName == "piglin_brute") {
            // Gold armor/belt/bracers (warm saturated yellow-gold hue)
            if (h >= 34.0f && h <= 62.0f && s >= 0.48f && v >= 0.42f) {
                metal = 250; smooth = 225; return;
            }
            metal = 0; smooth = 52; return;
        }
        if (entityName == "ravager") {
            // Iron saddle/armor plates (cool neutral bright metal) vs brown/gray hide
            if (s < 0.16f && v >= 0.46f) {
                metal = 220; smooth = 160; return;
            }
            metal = 0; smooth = 48; return;
        }
        if (entityName == "pillager" || entityName == "vindicator" || entityName == "evoker") {
            // Gold/silver trim on robes/axes
            if (h >= 35.0f && h <= 60.0f && s >= 0.50f && v >= 0.45f) {
                metal = 240; smooth = 210; return;
            }
            metal = 0; smooth = 50; return;
        }
        if (entityName == "blaze" || entityName == "wither" || entityName == "dragon_fireball") {
            // Hot core / glossy dark armor
            metal = (entityName == "blaze" && v >= 0.72f) ? (byte)110 : (byte)0;
            smooth = (v >= 0.65f) ? (byte)185 : (byte)85;
            return;
        }
        if (entityName == "squid" || entityName == "glow_squid" || entityName == "guardian" || entityName == "elder_guardian") {
            // Wet aquatic skin / prismarine scales
            metal = 0;
            smooth = 148;
            return;
        }
        if (entityName == "creeper_armor" || entityName == "warden_bioluminescent_overlay" || entityName == "warden_heart") {
            metal = 0;
            smooth = 210;
            return;
        }
        if (entityName == "ender_dragon" || entityName == "enderman" || entityName == "creaking") {
            // Smooth eyes / crystalline accents, matte bark/scales
            bool glowingEye = (s >= 0.45f && v >= 0.65f);
            metal = 0;
            smooth = glowingEye ? (byte)215 : (byte)55;
            return;
        }
        // Standard organic mobs (cow, sheep, spider, bogged, parched, villager, etc.)
        metal = 0;
        smooth = 46;
    }

    public static void BakeAllChannels(
            string srcPng,
            string entityName,
            int res,
            string dstDiffPng,
            string dstNormPng,
            string dstRhgPng) {

        using (var src = new Bitmap(srcPng))
        using (var work = new Bitmap(res, res, PixelFormat.Format32bppArgb)) {
            using (var g = Graphics.FromImage(work)) {
                g.InterpolationMode = InterpolationMode.HighQualityBicubic;
                g.PixelOffsetMode = PixelOffsetMode.Half;
                g.DrawImage(src, 0, 0, res, res);
            }

            var rect = new Rectangle(0, 0, res, res);
            var bd = work.LockBits(rect, ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
            int stride = Math.Abs(bd.Stride);
            int bytes = stride * res;
            byte[] srcBuf = new byte[bytes];
            Marshal.Copy(bd.Scan0, srcBuf, 0, bytes);
            work.UnlockBits(bd);

            float[] lum = new float[res * res];
            byte[] diffBuf = new byte[bytes];
            byte[] rhgBuf = new byte[bytes];

            for (int y = 0; y < res; y++) {
                int rowOff = y * stride;
                int lRow = y * res;
                for (int x = 0; x < res; x++) {
                    int i = rowOff + x * 4;
                    byte b = srcBuf[i];
                    byte g = srcBuf[i + 1];
                    byte r = srcBuf[i + 2];
                    byte a = srcBuf[i + 3];

                    byte binA = (a >= 128) ? (byte)255 : (byte)0;
                    if (binA == 0) {
                        diffBuf[i] = 0; diffBuf[i + 1] = 0; diffBuf[i + 2] = 0; diffBuf[i + 3] = 0;
                        lum[lRow + x] = 0.0f;
                    } else {
                        diffBuf[i] = b; diffBuf[i + 1] = g; diffBuf[i + 2] = r; diffBuf[i + 3] = 255;
                        lum[lRow + x] = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255.0f;
                    }

                    byte metal, smooth;
                    ClassifyEntityPixel(entityName, r, g, b, binA, out metal, out smooth);
                    byte height = (byte)Math.Max(0, Math.Min(255, (int)(lum[lRow + x] * 255.0f)));
                    rhgBuf[i] = metal;   // B
                    rhgBuf[i + 1] = smooth; // G
                    rhgBuf[i + 2] = height; // R
                    rhgBuf[i + 3] = 255;    // A
                }
            }

            byte[] normBuf = new byte[bytes];
            const float normalStrength = 2.4f;

            for (int y = 0; y < res; y++) {
                int ym1 = Math.Max(0, y - 1);
                int yp1 = Math.Min(res - 1, y + 1);
                int rowOff = y * stride;
                for (int x = 0; x < res; x++) {
                    int xm1 = Math.Max(0, x - 1);
                    int xp1 = Math.Min(res - 1, x + 1);

                    float tl = lum[ym1 * res + xm1];
                    float tc = lum[ym1 * res + x];
                    float tr = lum[ym1 * res + xp1];
                    float ml = lum[y * res + xm1];
                    float mr = lum[y * res + xp1];
                    float bl = lum[yp1 * res + xm1];
                    float bc = lum[yp1 * res + x];
                    float br = lum[yp1 * res + xp1];

                    float dx = (tr + 2.0f * mr + br) - (tl + 2.0f * ml + bl);
                    float dy = (bl + 2.0f * bc + br) - (tl + 2.0f * tc + tr);

                    float nx = -dx * normalStrength;
                    float ny = -dy * normalStrength;
                    float nz = 1.0f;
                    float invLen = 1.0f / (float)Math.Sqrt(nx * nx + ny * ny + nz * nz);
                    nx *= invLen; ny *= invLen; nz *= invLen;

                    int i = rowOff + x * 4;
                    normBuf[i]     = (byte)Math.Max(0, Math.Min(255, (int)((nz * 0.5f + 0.5f) * 255.0f)));
                    normBuf[i + 1] = (byte)Math.Max(0, Math.Min(255, (int)((ny * 0.5f + 0.5f) * 255.0f)));
                    normBuf[i + 2] = (byte)Math.Max(0, Math.Min(255, (int)((nx * 0.5f + 0.5f) * 255.0f)));
                    normBuf[i + 3] = 255;
                }
            }

            SaveBufferPng(diffBuf, res, dstDiffPng);
            SaveBufferPng(normBuf, res, dstNormPng);
            SaveBufferPng(rhgBuf, res, dstRhgPng);
        }
    }

    private static void SaveBufferPng(byte[] buf, int res, string path) {
        using (var bmp = new Bitmap(res, res, PixelFormat.Format32bppArgb)) {
            var rect = new Rectangle(0, 0, res, res);
            var bd = bmp.LockBits(rect, ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
            Marshal.Copy(buf, 0, bd.Scan0, buf.Length);
            bmp.UnlockBits(bd);
            bmp.Save(path, ImageFormat.Png);
        }
    }

    public static void PatchKvd(string ktx2Path, string role, string targetFmt, string colorSpace) {
        byte[] file = File.ReadAllBytes(ktx2Path);
        if (file.Length < 80) throw new InvalidDataException("Invalid KTX2: " + ktx2Path);
        uint levelCount = BitConverter.ToUInt32(file, 0x28);
        int headerPlusLevels = 80 + (int)(Math.Max(1u, levelCount) * 24);
        uint dfdOff = BitConverter.ToUInt32(file, 0x30);
        uint dfdLen = BitConverter.ToUInt32(file, 0x34);
        uint sgdOff = BitConverter.ToUInt32(file, 0x40);
        ulong sgdLen = BitConverter.ToUInt64(file, 0x48);

        var kvMap = new SortedDictionary<string, byte[]>(StringComparer.Ordinal);
        kvMap["JZ_COLOR_SPACE"] = BuildKvdEntry("JZ_COLOR_SPACE", colorSpace);
        kvMap["JZ_TARGET_FORMAT"] = BuildKvdEntry("JZ_TARGET_FORMAT", targetFmt);
        kvMap["JZ_TEXTURE_ROLE"] = BuildKvdEntry("JZ_TEXTURE_ROLE", role);

        uint writerVer = BitConverter.ToUInt32(file, 0x38);
        uint writerLen = BitConverter.ToUInt32(file, 0x3C);
        if (writerLen > 0 && writerVer + writerLen <= file.Length) {
            byte[] oldKvd = new byte[writerLen];
            Buffer.BlockCopy(file, (int)writerVer, oldKvd, 0, (int)writerLen);
            int p = 0;
            while (p + 4 <= oldKvd.Length) {
                uint kvLen = BitConverter.ToUInt32(oldKvd, p); p += 4;
                if (kvLen == 0 || p + kvLen > oldKvd.Length) break;
                int nul = Array.IndexOf(oldKvd, (byte)0, p, (int)kvLen);
                string key = nul >= 0 ? Encoding.UTF8.GetString(oldKvd, p, nul - p) : "";
                if (!key.StartsWith("JZ_", StringComparison.Ordinal) && key.Length > 0) {
                    byte[] rawEntry = new byte[4 + kvLen];
                    Buffer.BlockCopy(oldKvd, p - 4, rawEntry, 0, rawEntry.Length);
                    kvMap[key] = Align4(rawEntry);
                }
                p += (int)((kvLen + 3) & ~3u);
            }
        }

        byte[] newKvd;
        using (var ms = new MemoryStream()) {
            foreach (var kv in kvMap) ms.Write(kv.Value, 0, kv.Value.Length);
            newKvd = ms.ToArray();
        }

        int kvdStart = (int)(dfdOff + dfdLen);
        int oldTailStart = (writerLen > 0) ? (int)(writerVer + ((writerLen + 3u) & ~3u)) : kvdStart;
        int delta = (kvdStart + newKvd.Length) - oldTailStart;

        byte[] outBytes = new byte[file.Length + delta];
        Buffer.BlockCopy(file, 0, outBytes, 0, kvdStart);
        Buffer.BlockCopy(newKvd, 0, outBytes, kvdStart, newKvd.Length);
        Buffer.BlockCopy(file, oldTailStart, outBytes, kvdStart + newKvd.Length, file.Length - oldTailStart);

        Buffer.BlockCopy(BitConverter.GetBytes((uint)kvdStart), 0, outBytes, 0x38, 4);
        Buffer.BlockCopy(BitConverter.GetBytes((uint)newKvd.Length), 0, outBytes, 0x3C, 4);
        if (sgdOff > 0 && sgdLen > 0) {
            Buffer.BlockCopy(BitConverter.GetBytes((uint)(sgdOff + delta)), 0, outBytes, 0x40, 4);
        }
        for (int l = 0; l < (int)Math.Max(1u, levelCount); l++) {
            int off = 80 + l * 24;
            ulong lvlOff = BitConverter.ToUInt64(outBytes, off);
            if (lvlOff > 0) {
                Buffer.BlockCopy(BitConverter.GetBytes((ulong)((long)lvlOff + delta)), 0, outBytes, off, 8);
            }
        }
        File.WriteAllBytes(ktx2Path, outBytes);
    }

    private static byte[] BuildKvdEntry(string key, string val) {
        byte[] kb = Encoding.UTF8.GetBytes(key);
        byte[] vb = Encoding.UTF8.GetBytes(val);
        uint len = (uint)(kb.Length + 1 + vb.Length + 1);
        byte[] raw = new byte[4 + len];
        Buffer.BlockCopy(BitConverter.GetBytes(len), 0, raw, 0, 4);
        Buffer.BlockCopy(kb, 0, raw, 4, kb.Length);
        raw[4 + kb.Length] = 0;
        Buffer.BlockCopy(vb, 0, raw, 5 + kb.Length, vb.Length);
        raw[raw.Length - 1] = 0;
        return Align4(raw);
    }

    private static byte[] Align4(byte[] raw) {
        int aligned = (raw.Length + 3) & ~3;
        if (aligned == raw.Length) return raw;
        byte[] res = new byte[aligned];
        Buffer.BlockCopy(raw, 0, res, 0, raw.Length);
        return res;
    }
}
"@

$allPngs = Get-ChildItem -Path $EntityRoot -File -Filter '*.png'
$ScratchRoot = Join-Path $env:TEMP ("jz_entity_bake_" + [guid]::NewGuid().ToString('N').Substring(0, 8))
New-Item -ItemType Directory -Path $ScratchRoot -Force | Out-Null

$jobs = @()
foreach ($map in $EntityMappings) {
    $match = $allPngs | Where-Object { $_.Name -like "*$($map.Token)*" } | Select-Object -First 1
    if ($null -eq $match) {
        Write-Warning "No source PNG matched token: $($map.Token) ($($map.Name))"
        continue
    }
    $jobs += @{
        SrcPng   = $match.FullName
        Name     = $map.Name
        Emissive = [bool]$map.Emissive
        OutDir   = Join-Path $EntityRoot $map.Name
    }
}

Write-Host "Found $($jobs.Count) entities to bake at ${TargetResolution}x${TargetResolution} (UASTC + Zstd-22, no _edge)..."

$iss = [initialsessionstate]::CreateDefault()
$pool = [runspacefactory]::CreateRunspacePool(1, $Workers, $iss, $Host)
$pool.Open()

$scriptBlock = {
    param($job, $KtxExe, $ScratchRoot, $TargetResolution)
    $tid = [System.Threading.Thread]::CurrentThread.ManagedThreadId
    $wDir = Join-Path $ScratchRoot "w_$tid"
    New-Item -ItemType Directory -Path $wDir -Force | Out-Null

    $name = $job.Name
    $outDir = $job.OutDir
    New-Item -ItemType Directory -Path $outDir -Force | Out-Null

    $uid = [guid]::NewGuid().ToString('N')
    $pDiff = Join-Path $wDir "${uid}_diff.png"
    $pNorm = Join-Path $wDir "${uid}_norm.png"
    $pRhg  = Join-Path $wDir "${uid}_rhg.png"

    $kDiff = Join-Path $outDir "${name}_diffuseOriginal.ktx2"
    $kNorm = Join-Path $outDir "${name}_normal.ktx2"
    $kRhg  = Join-Path $outDir "${name}_rhgsbm.ktx2"

    try {
        [JzEntityKtx2Baker]::BakeAllChannels($job.SrcPng, $name, $TargetResolution, $pDiff, $pNorm, $pRhg)

        $specs = @(
            @{ In = $pDiff; Out = $kDiff; Fmt = 'R8G8B8A8_SRGB';  Tf = 'srgb';   Role = 'DIFFUSE'; Vk = 'VK_FORMAT_BC7_SRGB_BLOCK';  Cs = 'SRGB' },
            @{ In = $pNorm; Out = $kNorm; Fmt = 'R8G8B8A8_UNORM'; Tf = 'linear'; Role = 'NORMAL';  Vk = 'VK_FORMAT_BC7_UNORM_BLOCK'; Cs = 'LINEAR' },
            @{ In = $pRhg;  Out = $kRhg;  Fmt = 'R8G8B8A8_UNORM'; Tf = 'linear'; Role = 'RHGSBM';  Vk = 'VK_FORMAT_BC7_UNORM_BLOCK'; Cs = 'LINEAR' }
        )

        foreach ($s in $specs) {
            $tmp = Join-Path $wDir ("${uid}_" + $s.Role + ".ktx2")
            & $KtxExe create --format $s.Fmt --assign-tf $s.Tf --width $TargetResolution --height $TargetResolution --generate-mipmap --encode uastc --uastc-quality 2 --uastc-rdo --uastc-rdo-l 1.0 --zstd 22 --threads 1 $s.In $tmp 2>$null
            if ($LASTEXITCODE -ne 0 -or -not (Test-Path -LiteralPath $tmp)) {
                return "ERR_KTX:$name`:$($s.Role)"
            }
            [JzEntityKtx2Baker]::PatchKvd($tmp, $s.Role, $s.Vk, $s.Cs)
            Move-Item -LiteralPath $tmp -Destination $s.Out -Force
        }

        if ($job.Emissive) {
            $mcmetaPath = "${kDiff}.mcmeta"
            $mcmetaJson = '{"jing_zero":{"emissive":true,"hdr_nits":18.0,"scanline":false}}'
            [System.IO.File]::WriteAllText($mcmetaPath, $mcmetaJson, [System.Text.UTF8Encoding]::new($false))
        }
        return "OK:$name"
    } catch {
        return "ERR:${name}:$($_.Exception.Message)"
    } finally {
        Remove-Item -LiteralPath $pDiff,$pNorm,$pRhg -ErrorAction SilentlyContinue
    }
}

$handles = New-Object 'System.Collections.Generic.List[hashtable]'
foreach ($j in $jobs) {
    $ps = [powershell]::Create()
    $ps.RunspacePool = $pool
    [void]$ps.AddScript($scriptBlock).AddArgument($j).AddArgument($KtxExe).AddArgument($ScratchRoot).AddArgument($TargetResolution)
    $handles.Add(@{ Ps = $ps; Handle = $ps.BeginInvoke() })
}

$ok = 0; $err = 0
for ($i = 0; $i -lt $handles.Count; $i++) {
    $res = $handles[$i].Ps.EndInvoke($handles[$i].Handle)
    $handles[$i].Ps.Dispose()
    if ($res -like 'OK:*') { $ok++ } else { $err++; Write-Warning $res }
    if ((($i + 1) % 6) -eq 0 -or ($i + 1) -eq $handles.Count) {
        Write-Host "Progress: $($i + 1)/$($handles.Count) (OK=$ok, ERR=$err)"
    }
}
$pool.Close()
$pool.Dispose()
Remove-Item -Recurse -Force $ScratchRoot -ErrorAction SilentlyContinue

if ($MoveSourcePngsToBackup -and $err -eq 0) {
    New-Item -ItemType Directory -Path $RawBackupDir -Force | Out-Null
    foreach ($png in $allPngs) {
        Move-Item -LiteralPath $png.FullName -Destination (Join-Path $RawBackupDir $png.Name) -Force
    }
    Write-Host "Moved $($allPngs.Count) raw entity PNGs to $RawBackupDir"
}

Write-Host "Entity 2K KTX2 bake complete! OK=$ok, ERR=$err"
