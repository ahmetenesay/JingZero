$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$EntityRoot = 'C:\Users\aziml\my_projects\JingZero\src\main\resources\assets\jing_zero\textures\entity'
$RawBackupDir = 'C:\Users\aziml\Downloads\raw_entity_textures'
$KtxExe = 'C:\Program Files\KTX-Software\bin\ktx.exe'
$Res = 2048

Add-Type -ReferencedAssemblies 'System.Drawing' -TypeDefinition @"
using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

public static class JzWitherBaker {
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

    public static void Bake(string srcPng, bool isArmor, int res, string dstDiff, string dstNorm, string dstRhg) {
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
                    byte binA = (a >= 128) ? (byte)255 : (byte)0;
                    if (binA == 0) {
                        diffBuf[i] = 0; diffBuf[i + 1] = 0; diffBuf[i + 2] = 0; diffBuf[i + 3] = 0;
                        lum[lRow + x] = 0.0f;
                        rhgBuf[i] = 0; rhgBuf[i + 1] = 48; rhgBuf[i + 2] = 0; rhgBuf[i + 3] = 255;
                        continue;
                    }
                    diffBuf[i] = b; diffBuf[i + 1] = g; diffBuf[i + 2] = r; diffBuf[i + 3] = 255;
                    float lVal = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255.0f;
                    lum[lRow + x] = lVal;

                    float h, s, v;
                    RgbToHsv(r, g, b, out h, out s, out v);
                    bool glowingEye = (s < 0.28f && v >= 0.72f);
                    bool glowingArc = (h >= 168.0f && h <= 242.0f && s >= 0.24f && v >= 0.42f);

                    byte metal = 0;
                    byte smooth;
                    if (glowingEye || glowingArc) {
                        smooth = isArmor ? (byte)230 : (byte)215;
                        metal = 0;
                    } else {
                        // Bone / charred stone matte body (zero global neutral->chrome mirror rule!)
                        smooth = isArmor ? (byte)92 : (byte)58;
                        metal = 0;
                    }
                    byte height = (byte)Math.Max(0, Math.Min(255, (int)(lVal * 255.0f)));
                    rhgBuf[i] = metal;      // B
                    rhgBuf[i + 1] = smooth; // G
                    rhgBuf[i + 2] = height; // R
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

$scratch = Join-Path $env:TEMP ("jz_wither_" + [guid]::NewGuid().ToString('N').Substring(0,8))
New-Item -ItemType Directory -Path $scratch -Force | Out-Null

$targets = @(
    @{
        Name = 'wither'
        Src  = Join-Path $EntityRoot 'Create_2D_Wither_entity_texture_abac0a32.png'
        Armor = $false
        Mcmeta = @"
{
  "jing_zero_emissive": {
    "light_level": 15,
    "blind_scan_weight": 0.0,
    "dark_damp": 0.18,
    "max_hdr_gain": 6.5,
    "hue_bands": [
      { "hue_min": 0.0,   "hue_max": 360.0, "sat_min": 0.0,  "val_min": 0.78, "emission": 1.0 },
      { "hue_min": 170.0, "hue_max": 220.0, "sat_min": 0.22, "val_min": 0.45, "emission": 0.85 },
      { "hue_min": 165.0, "hue_max": 230.0, "sat_min": 0.35, "val_min": 0.30, "emission": 0.48 }
    ]
  }
}
"@
    },
    @{
        Name = 'wither_armor'
        Src  = Join-Path $EntityRoot 'Create_2D_Wither_entity_texture_3bd25c83.png'
        Armor = $true
        Mcmeta = @"
{
  "jing_zero_emissive": {
    "light_level": 15,
    "blind_scan_weight": 0.0,
    "dark_damp": 0.20,
    "max_hdr_gain": 5.8,
    "hue_bands": [
      { "hue_min": 0.0,   "hue_max": 360.0, "sat_min": 0.0,  "val_min": 0.82, "emission": 1.0 },
      { "hue_min": 175.0, "hue_max": 215.0, "sat_min": 0.25, "val_min": 0.48, "emission": 0.92 },
      { "hue_min": 210.0, "hue_max": 245.0, "sat_min": 0.30, "val_min": 0.40, "emission": 0.68 }
    ]
  }
}
"@
    }
)

foreach ($t in $targets) {
    $name = $t.Name
    $outDir = Join-Path $EntityRoot $name
    New-Item -ItemType Directory -Path $outDir -Force | Out-Null
    $pDiff = Join-Path $scratch "${name}_diff.png"
    $pNorm = Join-Path $scratch "${name}_norm.png"
    $pRhg  = Join-Path $scratch "${name}_rhg.png"
    Write-Host "Baking $name from $(Split-Path -Leaf $t.Src)..."
    [JzWitherBaker]::Bake($t.Src, $t.Armor, $Res, $pDiff, $pNorm, $pRhg)

    $specs = @(
        @{ In = $pDiff; Out = (Join-Path $outDir "${name}_diffuseOriginal.ktx2"); Fmt = 'R8G8B8A8_SRGB';  Tf = 'srgb';   Role = 'DIFFUSE'; Vk = 'VK_FORMAT_BC7_SRGB_BLOCK';  Cs = 'SRGB' },
        @{ In = $pNorm; Out = (Join-Path $outDir "${name}_normal.ktx2");          Fmt = 'R8G8B8A8_UNORM'; Tf = 'linear'; Role = 'NORMAL';  Vk = 'VK_FORMAT_BC7_UNORM_BLOCK'; Cs = 'LINEAR' },
        @{ In = $pRhg;  Out = (Join-Path $outDir "${name}_rhgsbm.ktx2");          Fmt = 'R8G8B8A8_UNORM'; Tf = 'linear'; Role = 'RHGSBM';  Vk = 'VK_FORMAT_BC7_UNORM_BLOCK'; Cs = 'LINEAR' }
    )
    foreach ($s in $specs) {
        $tmp = Join-Path $scratch ("${name}_" + $s.Role + ".ktx2")
        & $KtxExe create --format $s.Fmt --assign-tf $s.Tf --width $Res --height $Res --generate-mipmap --encode uastc --uastc-quality 2 --uastc-rdo --uastc-rdo-l 1.0 --zstd 22 --threads 4 $s.In $tmp
        if ($LASTEXITCODE -ne 0) { throw "ktx failed for $name $($s.Role)" }
        [JzWitherBaker]::PatchKvd($tmp, $s.Role, $s.Vk, $s.Cs)
        Move-Item -LiteralPath $tmp -Destination $s.Out -Force
    }
    $mcPath = Join-Path $outDir "${name}_diffuseOriginal.ktx2.mcmeta"
    [System.IO.File]::WriteAllText($mcPath, $t.Mcmeta, [System.Text.UTF8Encoding]::new($false))
    New-Item -ItemType Directory -Path $RawBackupDir -Force | Out-Null
    Move-Item -LiteralPath $t.Src -Destination (Join-Path $RawBackupDir (Split-Path -Leaf $t.Src)) -Force
    Write-Host "OK: $name (+ HDR jing_zero_emissive .mcmeta)"
}

# Upgrade the other 11 entity .mcmeta files to real "jing_zero_emissive" schema with hue_bands
$entityMcmetas = @{
    'blaze' = '{"jing_zero_emissive":{"light_level":14,"blind_scan_weight":0.0,"dark_damp":0.25,"max_hdr_gain":4.8,"hue_bands":[{"hue_min":28.0,"hue_max":62.0,"sat_min":0.35,"val_min":0.75,"emission":1.0},{"hue_min":8.0,"hue_max":32.0,"sat_min":0.55,"val_min":0.55,"emission":0.65}]}}'
    'creaking' = '{"jing_zero_emissive":{"light_level":8,"blind_scan_weight":0.0,"dark_damp":0.12,"max_hdr_gain":5.2,"hue_bands":[{"hue_min":18.0,"hue_max":48.0,"sat_min":0.55,"val_min":0.65,"emission":1.0}]}}'
    'creeper_armor' = '{"jing_zero_emissive":{"light_level":12,"blind_scan_weight":0.0,"dark_damp":0.25,"max_hdr_gain":4.5,"hue_bands":[{"hue_min":175.0,"hue_max":225.0,"sat_min":0.25,"val_min":0.55,"emission":1.0}]}}'
    'dragon_fireball' = '{"jing_zero_emissive":{"light_level":14,"blind_scan_weight":0.0,"dark_damp":0.22,"max_hdr_gain":5.4,"hue_bands":[{"hue_min":265.0,"hue_max":320.0,"sat_min":0.32,"val_min":0.55,"emission":1.0},{"hue_min":0.0,"hue_max":360.0,"sat_min":0.0,"val_min":0.86,"emission":0.95}]}}'
    'elder_guardian' = '{"jing_zero_emissive":{"light_level":7,"blind_scan_weight":0.0,"dark_damp":0.20,"max_hdr_gain":3.8,"hue_bands":[{"hue_min":350.0,"hue_max":18.0,"sat_min":0.45,"val_min":0.60,"emission":1.0}]}}'
    'ender_dragon' = '{"jing_zero_emissive":{"light_level":9,"blind_scan_weight":0.0,"dark_damp":0.14,"max_hdr_gain":5.2,"hue_bands":[{"hue_min":268.0,"hue_max":318.0,"sat_min":0.40,"val_min":0.55,"emission":1.0}]}}'
    'enderman' = '{"jing_zero_emissive":{"light_level":8,"blind_scan_weight":0.0,"dark_damp":0.12,"max_hdr_gain":5.6,"hue_bands":[{"hue_min":268.0,"hue_max":316.0,"sat_min":0.45,"val_min":0.62,"emission":1.0}]}}'
    'glow_squid' = '{"jing_zero_emissive":{"light_level":11,"blind_scan_weight":0.0,"dark_damp":0.24,"max_hdr_gain":4.2,"hue_bands":[{"hue_min":150.0,"hue_max":198.0,"sat_min":0.38,"val_min":0.58,"emission":1.0}]}}'
    'guardian' = '{"jing_zero_emissive":{"light_level":7,"blind_scan_weight":0.0,"dark_damp":0.20,"max_hdr_gain":3.8,"hue_bands":[{"hue_min":15.0,"hue_max":42.0,"sat_min":0.52,"val_min":0.62,"emission":1.0}]}}'
    'warden_bioluminescent_overlay' = '{"jing_zero_emissive":{"light_level":10,"blind_scan_weight":0.0,"dark_damp":0.18,"max_hdr_gain":4.8,"hue_bands":[{"hue_min":168.0,"hue_max":206.0,"sat_min":0.36,"val_min":0.50,"emission":1.0}]}}'
    'warden_heart' = '{"jing_zero_emissive":{"light_level":12,"blind_scan_weight":0.0,"dark_damp":0.18,"max_hdr_gain":5.4,"hue_bands":[{"hue_min":168.0,"hue_max":206.0,"sat_min":0.36,"val_min":0.52,"emission":1.0}]}}'
}
foreach ($k in $entityMcmetas.Keys) {
    $mp = Join-Path (Join-Path $EntityRoot $k) "${k}_diffuseOriginal.ktx2.mcmeta"
    if (Test-Path (Split-Path -Parent $mp)) {
        [System.IO.File]::WriteAllText($mp, $entityMcmetas[$k], [System.Text.UTF8Encoding]::new($false))
        Write-Host "Upgraded .mcmeta: $k"
    }
}

Remove-Item -Recurse -Force $scratch -ErrorAction SilentlyContinue
Write-Host "DONE!"
