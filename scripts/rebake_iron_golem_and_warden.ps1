$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$EntityRoot = 'C:\Users\aziml\my_projects\JingZero\src\main\resources\assets\jing_zero\textures\entity'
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

public static class JzEntityPbrTuner {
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

    // mode:
    //   0 = iron_golem (BM=255 on iron, rough GS=92..120, vines+yellow flowers strongly raised in RH, strong micro-detail normal)
    //   1 = warden     (white/pale bones strongly raised in RH, dark sculk recessed, strong micro-detail normal)
    //   2 = warden_bioluminescent_overlay / warden_heart (FULL CONTINUOUS ORIGINAL ALPHA, NO binary crush!)
    public static void Bake(string srcPng, int mode, int res, string dstDiff, string dstNorm, string dstRhg) {
        using (var src = new Bitmap(srcPng))
        using (var work = new Bitmap(res, res, PixelFormat.Format32bppArgb)) {
            using (var g = Graphics.FromImage(work)) {
                g.InterpolationMode = InterpolationMode.HighQualityBicubic;
                g.PixelOffsetMode = PixelOffsetMode.Half;
                g.CompositingMode = CompositingMode.SourceCopy;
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
            float[] heightF = new float[res * res];
            byte[] diffBuf = new byte[bytes];
            byte[] rhgBuf = new byte[bytes];
            byte[] normBuf = new byte[bytes];

            for (int y = 0; y < res; y++) {
                int rowOff = y * stride;
                int lRow = y * res;
                for (int x = 0; x < res; x++) {
                    int i = rowOff + x * 4;
                    byte b = srcBuf[i], g = srcBuf[i + 1], r = srcBuf[i + 2], a = srcBuf[i + 3];

                    byte outA;
                    if (mode == 2) {
                        // Preserve FULL continuous original transparency for Warden bioluminescent layers & heart!
                        outA = a;
                    } else {
                        outA = (a >= 128) ? (byte)255 : (byte)0;
                    }

                    if (outA == 0) {
                        diffBuf[i] = 0; diffBuf[i + 1] = 0; diffBuf[i + 2] = 0; diffBuf[i + 3] = 0;
                        lum[lRow + x] = 0.0f;
                        heightF[lRow + x] = 0.0f;
                        rhgBuf[i] = 0; rhgBuf[i + 1] = 48; rhgBuf[i + 2] = 0; rhgBuf[i + 3] = 255;
                        continue;
                    }

                    diffBuf[i] = b; diffBuf[i + 1] = g; diffBuf[i + 2] = r; diffBuf[i + 3] = outA;
                    float lVal = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255.0f;
                    lum[lRow + x] = lVal;

                    float h, s, v;
                    RgbToHsv(r, g, b, out h, out s, out v);

                    byte metal = 0;
                    byte smooth = 55;
                    float hVal = lVal;

                    if (mode == 0) {
                        // Iron Golem:
                        bool isVine = (h >= 68.0f && h <= 165.0f && s >= 0.22f && v >= 0.16f);
                        bool isYellowFlower = (h >= 38.0f && h <= 68.0f && s >= 0.45f && v >= 0.42f);
                        bool isRust = (h >= 8.0f && h <= 36.0f && s >= 0.28f && v < 0.55f);
                        if (isYellowFlower) {
                            metal = 0;
                            smooth = 48;
                            hVal = 0.96f; // Flowers pop strongly in RH height channel!
                        } else if (isVine) {
                            metal = 0;
                            smooth = 52;
                            hVal = Math.Min(0.94f, 0.78f + lVal * 0.22f); // Vines strongly raised over iron!
                        } else if (isRust) {
                            metal = 190; // Oxidized rust slightly less metallic than bare wrought iron
                            smooth = 68;
                            hVal = Math.Max(0.18f, lVal * 0.65f);
                        } else {
                            // Wrought iron plates & rivets: BM = 255, rough GS = 88..118 (NOT glossy mirror!)
                            metal = 255;
                            smooth = (byte)Math.Max(78, Math.Min(128, (int)(86 + lVal * 34.0f)));
                            hVal = 0.22f + lVal * 0.46f;
                        }
                    } else if (mode == 1) {
                        // Warden body: pale/white bones & ribs strongly elevated in RH height channel!
                        bool isBone = (s < 0.42f && v >= 0.34f && r >= b * 0.92f) || (h >= 24.0f && h <= 62.0f && s >= 0.10f && s <= 0.55f && v >= 0.38f);
                        bool isGlow = (h >= 165.0f && h <= 210.0f && s >= 0.32f && v >= 0.38f);
                        metal = 0;
                        if (isBone) {
                            smooth = 74;
                            hVal = Math.Min(1.0f, 0.68f + (v - 0.34f) * 0.52f); // Bones strongly popped in RH!
                        } else if (isGlow) {
                            smooth = 195;
                            hVal = 0.48f + v * 0.28f;
                        } else {
                            smooth = 44;
                            hVal = Math.Max(0.05f, lVal * 0.48f); // Dark sculk skin stays deep/recessed
                        }
                    } else {
                        // Bioluminescent overlay / heart
                        metal = 0;
                        smooth = 225;
                        hVal = 0.50f + lVal * 0.50f;
                    }

                    heightF[lRow + x] = Math.Max(0.0f, Math.Min(1.0f, hVal));
                    rhgBuf[i] = metal;                                          // B = Metalness
                    rhgBuf[i + 1] = smooth;                                     // G = Smoothness
                    rhgBuf[i + 2] = (byte)(heightF[lRow + x] * 255.0f);         // R = Height
                    rhgBuf[i + 3] = 255;                                        // A
                }
            }

            // Multi-scale high micro-detail Sobel normal map (fine 1px + medium 3px taps)
            float fineStr = (mode == 2) ? 3.8f : 4.6f;
            float medStr  = (mode == 2) ? 1.2f : 1.9f;
            for (int y = 0; y < res; y++) {
                int ym1 = Math.Max(0, y - 1), yp1 = Math.Min(res - 1, y + 1);
                int ym3 = Math.Max(0, y - 3), yp3 = Math.Min(res - 1, y + 3);
                int rowOff = y * stride;
                for (int x = 0; x < res; x++) {
                    int xm1 = Math.Max(0, x - 1), xp1 = Math.Min(res - 1, x + 1);
                    int xm3 = Math.Max(0, x - 3), xp3 = Math.Min(res - 1, x + 3);

                    // Fine micro-detail gradient
                    float fdx = (heightF[ym1 * res + xp1] + 2.0f * heightF[y * res + xp1] + heightF[yp1 * res + xp1])
                              - (heightF[ym1 * res + xm1] + 2.0f * heightF[y * res + xm1] + heightF[yp1 * res + xm1]);
                    float fdy = (heightF[yp1 * res + xm1] + 2.0f * heightF[yp1 * res + x] + heightF[yp1 * res + xp1])
                              - (heightF[ym1 * res + xm1] + 2.0f * heightF[ym1 * res + x] + heightF[ym1 * res + xp1]);

                    // Medium structural bevel gradient
                    float mdx = heightF[y * res + xp3] - heightF[y * res + xm3];
                    float mdy = heightF[yp3 * res + x] - heightF[ym3 * res + x];

                    float nx = -(fdx * fineStr + mdx * medStr);
                    float ny = -(fdy * fineStr + mdy * medStr);
                    float nz = 1.0f;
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

$scratch = Join-Path $env:TEMP ("jz_ent_tune_" + [guid]::NewGuid().ToString('N').Substring(0,8))
New-Item -ItemType Directory -Path $scratch -Force | Out-Null

$jobs = @(
    @{ Dir='iron_golem'; Name='iron_golem'; Mode=0; Src='C:\Users\aziml\.gemini\antigravity\brain\6b81d386-9301-45ae-bcc8-7e8e469d8d4e\.user_uploaded\media_1798281684675_0ff11ecd.png' },
    @{ Dir='warden';     Name='warden';     Mode=1; Src='C:\Users\aziml\.gemini\antigravity\brain\6b81d386-9301-45ae-bcc8-7e8e469d8d4e\.user_uploaded\media_1798281696054_e0b25aca.png' },
    @{ Dir='warden';     Name='warden_bioluminescent_overlay'; Mode=2; Src='C:\Users\aziml\.gemini\antigravity\brain\6b81d386-9301-45ae-bcc8-7e8e469d8d4e\.user_uploaded\media_1798281810597_f85fe58a.png' },
    @{ Dir='warden';     Name='warden_heart'; Mode=2; Src='C:\Users\aziml\.gemini\antigravity\brain\6b81d386-9301-45ae-bcc8-7e8e469d8d4e\.user_uploaded\media_1798281814011_638959ed.png' }
)

foreach ($j in $jobs) {
    $outDir = Join-Path $EntityRoot $j.Dir
    New-Item -ItemType Directory -Path $outDir -Force | Out-Null
    $pDiff = Join-Path $scratch "$($j.Name)_diff.png"
    $pNorm = Join-Path $scratch "$($j.Name)_norm.png"
    $pRhg  = Join-Path $scratch "$($j.Name)_rhg.png"
    Write-Host "Rebaking $($j.Dir)/$($j.Name) (mode=$($j.Mode))..."
    [JzEntityPbrTuner]::Bake($j.Src, $j.Mode, $Res, $pDiff, $pNorm, $pRhg)

    $specs = @(
        @{ In = $pDiff; Out = (Join-Path $outDir "$($j.Name)_diffuseOriginal.ktx2"); Fmt = 'R8G8B8A8_SRGB';  Tf = 'srgb';   Role = 'DIFFUSE'; Vk = 'VK_FORMAT_BC7_SRGB_BLOCK';  Cs = 'SRGB' },
        @{ In = $pNorm; Out = (Join-Path $outDir "$($j.Name)_normal.ktx2");          Fmt = 'R8G8B8A8_UNORM'; Tf = 'linear'; Role = 'NORMAL';  Vk = 'VK_FORMAT_BC7_UNORM_BLOCK'; Cs = 'LINEAR' },
        @{ In = $pRhg;  Out = (Join-Path $outDir "$($j.Name)_rhgsbm.ktx2");          Fmt = 'R8G8B8A8_UNORM'; Tf = 'linear'; Role = 'RHGSBM';  Vk = 'VK_FORMAT_BC7_UNORM_BLOCK'; Cs = 'LINEAR' }
    )
    foreach ($s in $specs) {
        $tmp = Join-Path $scratch "$($j.Name)_$($s.Role).ktx2"
        & $KtxExe create --format $s.Fmt --assign-tf $s.Tf --width $Res --height $Res --generate-mipmap --encode uastc --uastc-quality 2 --uastc-rdo --uastc-rdo-l 1.0 --zstd 22 --threads 4 $s.In $tmp
        if ($LASTEXITCODE -ne 0) { throw "ktx failed for $($j.Name) $($s.Role)" }
        [JzEntityPbrTuner]::PatchKvd($tmp, $s.Role, $s.Vk, $s.Cs)
        Move-Item -LiteralPath $tmp -Destination $s.Out -Force
    }
    Write-Host "OK: $($j.Dir)/$($j.Name)"
}
Remove-Item -Recurse -Force $scratch -ErrorAction SilentlyContinue
Write-Host "IRON GOLEM + WARDEN PBR REBAKE DONE!"
