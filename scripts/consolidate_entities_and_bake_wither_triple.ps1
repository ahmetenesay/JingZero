$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$EntityRoot = 'C:\Users\aziml\my_projects\JingZero\src\main\resources\assets\jing_zero\textures\entity'
$RawBackupDir = 'C:\Users\aziml\Downloads\raw_entity_textures'
$KtxExe = 'C:\Program Files\KTX-Software\bin\ktx.exe'
$Res = 2048

# 1. Consolidate multi-variant entities into ONE folder per entity (matching entity/lead/)
$Merges = @(
    @{ From = 'creeper_armor';                 To = 'creeper' },
    @{ From = 'mooshroom_brown';               To = 'cow' },
    @{ From = 'mooshroom_red';                 To = 'cow' },
    @{ From = 'copper_golem_oxidized';         To = 'copper_golem' },
    @{ From = 'elder_guardian';                To = 'guardian' },
    @{ From = 'iron_golem_crackiness_high';    To = 'iron_golem' },
    @{ From = 'iron_golem_crackiness_medium';  To = 'iron_golem' },
    @{ From = 'piglin_brute';                  To = 'piglin' },
    @{ From = 'cave_spider';                   To = 'spider' },
    @{ From = 'glow_squid';                    To = 'squid' },
    @{ From = 'strider_cold';                  To = 'strider' },
    @{ From = 'warden_bioluminescent_overlay'; To = 'warden' },
    @{ From = 'warden_heart';                  To = 'warden' },
    @{ From = 'dragon_fireball';               To = 'ender_dragon' },
    @{ From = 'bogged';                        To = 'skeleton' },
    @{ From = 'parched';                       To = 'skeleton' },
    @{ From = 'evoker';                        To = 'illager' },
    @{ From = 'pillager';                      To = 'illager' },
    @{ From = 'ravager';                       To = 'illager' },
    @{ From = 'vindicator';                    To = 'illager' }
)

foreach ($m in $Merges) {
    $srcDir = Join-Path $EntityRoot $m.From
    $dstDir = Join-Path $EntityRoot $m.To
    if (Test-Path -LiteralPath $srcDir) {
        New-Item -ItemType Directory -Path $dstDir -Force | Out-Null
        Get-ChildItem -LiteralPath $srcDir -File | ForEach-Object {
            Move-Item -LiteralPath $_.FullName -Destination (Join-Path $dstDir $_.Name) -Force
        }
        if ((Get-ChildItem -LiteralPath $srcDir -Force).Count -eq 0) {
            Remove-Item -LiteralPath $srcDir -Force
        }
        Write-Host "Merged $($m.From) -> $($m.To)/"
    }
}

# Remove old misplaced wither_armor folder (all 3 wither textures belong inside entity/wither/)
$oldArmorDir = Join-Path $EntityRoot 'wither_armor'
if (Test-Path -LiteralPath $oldArmorDir) {
    Remove-Item -Recurse -Force -LiteralPath $oldArmorDir
    Write-Host "Removed separate wither_armor/ folder (moving into wither/)."
}

Add-Type -ReferencedAssemblies 'System.Drawing' -TypeDefinition @"
using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

public static class JzWitherTripleBaker {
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

    // mode: 0 = main wither, 1 = wither_invulnerable (blue lightning), 2 = wither_armor (gold energy, strip gray metal!)
    public static void Bake(string srcPng, int mode, int res, string dstDiff, string dstNorm, string dstRhg) {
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
            byte[] normBuf = new byte[bytes];

            for (int y = 0; y < res; y++) {
                int rowOff = y * stride;
                int lRow = y * res;
                for (int x = 0; x < res; x++) {
                    int i = rowOff + x * 4;
                    byte b = srcBuf[i], g = srcBuf[i + 1], r = srcBuf[i + 2], a = srcBuf[i + 3];
                    float h, s, v;
                    RgbToHsv(r, g, b, out h, out s, out v);

                    bool keepPixel;
                    if (mode == 2) {
                        // wither_armor: keep ONLY golden-yellow lightning/eyes/energy trim; strip dark gray metal shell!
                        bool isGoldEnergy = (h >= 14.0f && h <= 68.0f && s >= 0.24f && v >= 0.30f);
                        bool isHotWhiteCore = (s < 0.24f && v >= 0.88f);
                        keepPixel = (a >= 96) && (isGoldEnergy || isHotWhiteCore);
                        // Brighten kept golden sparks cleanly for additive/energy-swirl pop
                        if (keepPixel) {
                            r = (byte)Math.Min(255, (int)(r * 1.18f));
                            g = (byte)Math.Min(255, (int)(g * 1.14f));
                            b = (byte)Math.Min(255, (int)(b * 1.05f));
                        }
                    } else {
                        keepPixel = (a >= 128);
                    }

                    if (!keepPixel) {
                        diffBuf[i] = 0; diffBuf[i + 1] = 0; diffBuf[i + 2] = 0; diffBuf[i + 3] = 0;
                        lum[lRow + x] = 0.0f;
                        rhgBuf[i] = 0; rhgBuf[i + 1] = 48; rhgBuf[i + 2] = 0; rhgBuf[i + 3] = 255;
                        continue;
                    }

                    diffBuf[i] = b; diffBuf[i + 1] = g; diffBuf[i + 2] = r; diffBuf[i + 3] = 255;
                    float lVal = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255.0f;
                    lum[lRow + x] = lVal;

                    byte metal = 0;
                    byte smooth;
                    if (mode == 2) {
                        smooth = 235;
                    } else if (mode == 1) {
                        bool glow = (s < 0.28f && v >= 0.72f) || (h >= 170.0f && h <= 245.0f && s >= 0.22f && v >= 0.36f);
                        smooth = glow ? (byte)235 : (byte)86;
                    } else {
                        bool glow = (s < 0.28f && v >= 0.72f) || (h >= 165.0f && h <= 225.0f && s >= 0.22f && v >= 0.36f);
                        smooth = glow ? (byte)218 : (byte)58;
                    }
                    rhgBuf[i] = metal;      // B
                    rhgBuf[i + 1] = smooth; // G
                    rhgBuf[i + 2] = (byte)Math.Max(0, Math.Min(255, (int)(lVal * 255.0f))); // R
                    rhgBuf[i + 3] = 255;    // A
                }
            }

            const float normalStrength = 2.6f;
            for (int y = 0; y < res; y++) {
                int ym1 = Math.Max(0, y - 1), yp1 = Math.Min(res - 1, y + 1);
                int rowOff = y * stride;
                for (int x = 0; x < res; x++) {
                    int xm1 = Math.Max(0, x - 1), xp1 = Math.Min(res - 1, x + 1);
                    float tl = lum[ym1 * res + xm1], tc = lum[ym1 * res + x], tr = lum[ym1 * res + xp1];
                    float ml = lum[y * res + xm1], mr = lum[y * res + xp1];
                    float bl = lum[yp1 * res + xm1], bc = lum[yp1 * res + x], br = lum[yp1 * res + xp1];
                    float dx = (tr + 2.0f * mr + br) - (tl + 2.0f * ml + bl);
                    float dy = (bl + 2.0f * bc + br) - (tl + 2.0f * tc + tr);
                    float nx = -dx * normalStrength, ny = -dy * normalStrength, nz = 1.0f;
                    float invLen = 1.0f / (float)Math.Sqrt(nx * nx + ny * ny + nz * nz);
                    int i = rowOff + x * 4;
                    normBuf[i]     = (byte)Math.Max(0, Math.Min(255, (int)((nz * invLen * 0.5f + 0.5f) * 255.0f)));
                    normBuf[i + 1] = (byte)Math.Max(0, Math.Min(255, (int)((ny * invLen * 0.5f + 0.5f) * 255.0f)));
                    normBuf[i + 2] = (byte)Math.Max(0, Math.Min(255, (int)((nx * invLen * 0.5f + 0.5f) * 255.0f)));
                    normBuf[i + 3] = 255;
                }
            }
            SavePng(diffBuf, res, dstDiff);
            SavePng(normBuf, res, dstNorm);
            SavePng(rhgBuf, res, dstRhg);
        }
    }

    private static void SavePng(byte[] buf, int res, string path) {
        using (var bmp = new Bitmap(res, res, PixelFormat.Format32bppArgb)) {
            var bd = bmp.LockBits(new Rectangle(0, 0, res, res), ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
            Marshal.Copy(buf, 0, bd.Scan0, buf.Length);
            bmp.UnlockBits(bd);
            bmp.Save(path, ImageFormat.Png);
        }
    }

    public static void PatchKvd(string ktx2Path, string role, string targetFmt, string colorSpace) {
        byte[] file = File.ReadAllBytes(ktx2Path);
        uint levelCount = BitConverter.ToUInt32(file, 0x28);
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
        if (sgdOff > 0 && sgdLen > 0) Buffer.BlockCopy(BitConverter.GetBytes((uint)(sgdOff + delta)), 0, outBytes, 0x40, 4);
        for (int l = 0; l < (int)Math.Max(1u, levelCount); l++) {
            int off = 80 + l * 24;
            ulong lvlOff = BitConverter.ToUInt64(outBytes, off);
            if (lvlOff > 0) Buffer.BlockCopy(BitConverter.GetBytes((ulong)((long)lvlOff + delta)), 0, outBytes, off, 8);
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

$witherDir = Join-Path $EntityRoot 'wither'
New-Item -ItemType Directory -Path $witherDir -Force | Out-Null
$scratch = Join-Path $env:TEMP ("jz_wither3_" + [guid]::NewGuid().ToString('N').Substring(0,8))
New-Item -ItemType Directory -Path $scratch -Force | Out-Null

$targets = @(
    @{
        Name = 'wither'
        Mode = 0
        Src  = Join-Path $RawBackupDir 'Create_2D_Wither_entity_texture_abac0a32.png'
        Mcmeta = @"
{
  "jing_zero_emissive": {
    "light_level": 15,
    "blind_scan_weight": 0.0,
    "dark_damp": 0.16,
    "max_hdr_gain": 6.8,
    "hue_bands": [
      { "hue_min": 0.0,   "hue_max": 360.0, "sat_min": 0.0,  "val_min": 0.78, "emission": 1.0 },
      { "hue_min": 165.0, "hue_max": 225.0, "sat_min": 0.20, "val_min": 0.42, "emission": 0.92 },
      { "hue_min": 160.0, "hue_max": 235.0, "sat_min": 0.30, "val_min": 0.26, "emission": 0.60 }
    ]
  }
}
"@
    },
    @{
        Name = 'wither_invulnerable'
        Mode = 1
        Src  = Join-Path $RawBackupDir 'Create_2D_Wither_entity_texture_3bd25c83.png'
        Mcmeta = @"
{
  "jing_zero_emissive": {
    "light_level": 15,
    "blind_scan_weight": 0.0,
    "dark_damp": 0.14,
    "max_hdr_gain": 8.2,
    "hue_bands": [
      { "hue_min": 0.0,   "hue_max": 360.0, "sat_min": 0.0,  "val_min": 0.78, "emission": 1.0 },
      { "hue_min": 172.0, "hue_max": 216.0, "sat_min": 0.22, "val_min": 0.42, "emission": 1.0 },
      { "hue_min": 208.0, "hue_max": 248.0, "sat_min": 0.28, "val_min": 0.34, "emission": 0.85 }
    ]
  }
}
"@
    },
    @{
        Name = 'wither_armor'
        Mode = 2
        Src  = 'C:\Users\aziml\.gemini\antigravity\brain\6b81d386-9301-45ae-bcc8-7e8e469d8d4e\.user_uploaded\media_1798296775472_c58801c0.png'
        Mcmeta = @"
{
  "jing_zero_emissive": {
    "light_level": 15,
    "blind_scan_weight": 0.0,
    "dark_damp": 0.08,
    "max_hdr_gain": 8.5,
    "hue_bands": [
      { "hue_min": 18.0,  "hue_max": 64.0,  "sat_min": 0.22, "val_min": 0.32, "emission": 1.0 },
      { "hue_min": 0.0,   "hue_max": 360.0, "sat_min": 0.0,  "val_min": 0.82, "emission": 1.0 }
    ]
  }
}
"@
    }
)

foreach ($t in $targets) {
    $name = $t.Name
    $pDiff = Join-Path $scratch "${name}_diff.png"
    $pNorm = Join-Path $scratch "${name}_norm.png"
    $pRhg  = Join-Path $scratch "${name}_rhg.png"
    Write-Host "Baking entity/wither/$name (mode=$($t.Mode))..."
    [JzWitherTripleBaker]::Bake($t.Src, $t.Mode, $Res, $pDiff, $pNorm, $pRhg)

    $specs = @(
        @{ In = $pDiff; Out = (Join-Path $witherDir "${name}_diffuseOriginal.ktx2"); Fmt = 'R8G8B8A8_SRGB';  Tf = 'srgb';   Role = 'DIFFUSE'; Vk = 'VK_FORMAT_BC7_SRGB_BLOCK';  Cs = 'SRGB' },
        @{ In = $pNorm; Out = (Join-Path $witherDir "${name}_normal.ktx2");          Fmt = 'R8G8B8A8_UNORM'; Tf = 'linear'; Role = 'NORMAL';  Vk = 'VK_FORMAT_BC7_UNORM_BLOCK'; Cs = 'LINEAR' },
        @{ In = $pRhg;  Out = (Join-Path $witherDir "${name}_rhgsbm.ktx2");          Fmt = 'R8G8B8A8_UNORM'; Tf = 'linear'; Role = 'RHGSBM';  Vk = 'VK_FORMAT_BC7_UNORM_BLOCK'; Cs = 'LINEAR' }
    )
    foreach ($s in $specs) {
        $tmp = Join-Path $scratch ("${name}_" + $s.Role + ".ktx2")
        & $KtxExe create --format $s.Fmt --assign-tf $s.Tf --width $Res --height $Res --generate-mipmap --encode uastc --uastc-quality 2 --uastc-rdo --uastc-rdo-l 1.0 --zstd 22 --threads 4 $s.In $tmp
        if ($LASTEXITCODE -ne 0) { throw "ktx failed for $name $($s.Role)" }
        [JzWitherTripleBaker]::PatchKvd($tmp, $s.Role, $s.Vk, $s.Cs)
        Move-Item -LiteralPath $tmp -Destination $s.Out -Force
    }
    $mcPath = Join-Path $witherDir "${name}_diffuseOriginal.ktx2.mcmeta"
    [System.IO.File]::WriteAllText($mcPath, $t.Mcmeta, [System.Text.UTF8Encoding]::new($false))
    Write-Host "OK: entity/wither/$name"
}

Remove-Item -Recurse -Force $scratch -ErrorAction SilentlyContinue
Write-Host "=== Consolidated entity folders ==="
Get-ChildItem -LiteralPath $EntityRoot -Directory | Sort-Object Name | ForEach-Object {
    Write-Output "$($_.Name): $((Get-ChildItem $_.FullName -File).Count) files"
}
