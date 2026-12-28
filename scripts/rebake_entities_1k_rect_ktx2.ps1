param(
    [string]$EntityRoot = 'C:\Users\aziml\my_projects\JingZero\src\main\resources\assets\jing_zero\textures\entity',
    [string]$RawDir = 'C:\Users\aziml\Downloads\raw_entity_textures',
    [int]$BaseLongEdge = 1024,
    [int]$Workers = 8
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$KtxExe = 'C:\Program Files\KTX-Software\bin\ktx.exe'
if (-not (Test-Path -LiteralPath $KtxExe)) {
    $KtxExe = (Get-Command ktx.exe -ErrorAction Stop).Source
}

# Canonical entity mapping: Raw file token -> target subfolder + prefix + mode
# Mode:
#   default       = standard hue-based PBR + binary alpha cutout
#   iron_golem    = wrought iron (BM=220, rough GS=95..130, vines/flowers raised, balanced normal)
#   warden        = pale bones raised in RH, dark sculk recessed
#   warden_glow   = FULL continuous original alpha preserved (NO binary crush!)
#   wither        = main wither
#   wither_invuln = blue lightning wither
#   wither_armor  = golden energy swirl (strip gray metal shell)
$EntityJobs = @(
    @{ Token = 'ae473db4'; Dir = 'copper_golem';     Name = 'copper_golem';                  Mode = 'default' },
    @{ Token = 'c67a5e37'; Dir = 'copper_golem';     Name = 'copper_golem_oxidized';         Mode = 'default' },
    @{ Token = 'Create_2D_bogged_entity_model_70fcb712';  Dir = 'skeleton'; Name = 'bogged'; Mode = 'default' },
    @{ Token = 'Create_2D_parched_entity_model_70fcb712'; Dir = 'skeleton'; Name = 'parched'; Mode = 'default' },
    @{ Token = '8edc4576'; Dir = 'cow';              Name = 'cow';                           Mode = 'default' },
    @{ Token = '5227f70e'; Dir = 'cow';              Name = 'mooshroom_brown';               Mode = 'default' },
    @{ Token = '56a5590d'; Dir = 'cow';              Name = 'mooshroom_red';                 Mode = 'default' },
    @{ Token = '4fe33a13'; Dir = 'creeper';          Name = 'creeper';                       Mode = 'default' },
    @{ Token = '04186695'; Dir = 'creeper';          Name = 'creeper_armor';                 Mode = 'warden_glow' },
    @{ Token = '70d28c76'; Dir = 'creaking';         Name = 'creaking';                      Mode = 'default' },
    @{ Token = 'b63c3989'; Dir = 'illager';          Name = 'evoker';                        Mode = 'default' },
    @{ Token = 'df239908'; Dir = 'illager';          Name = 'pillager';                      Mode = 'default' },
    @{ Token = '9b6284fb'; Dir = 'illager';          Name = 'ravager';                       Mode = 'default' },
    @{ Token = '8479ad8f'; Dir = 'illager';          Name = 'vindicator';                    Mode = 'default' },
    @{ Token = '8818baa8'; Dir = 'squid';            Name = 'glow_squid';                    Mode = 'default' },
    @{ Token = '09735a84'; Dir = 'squid';            Name = 'squid';                         Mode = 'default' },
    @{ Token = '146f6be1'; Dir = 'guardian';         Name = 'guardian';                      Mode = 'default' },
    @{ Token = '8cf2115d'; Dir = 'guardian';         Name = 'elder_guardian';                Mode = 'default' },
    @{ Token = '8a24e2be'; Dir = 'piglin';           Name = 'piglin';                        Mode = 'default' },
    @{ Token = '67da47db'; Dir = 'piglin';           Name = 'piglin_brute';                  Mode = 'default' },
    @{ Token = '4dd1829f'; Dir = 'sheep';            Name = 'sheep';                         Mode = 'default' },
    @{ Token = 'd626b0f0'; Dir = 'spider';           Name = 'cave_spider';                   Mode = 'default' },
    @{ Token = 'f74315db'; Dir = 'spider';           Name = 'spider';                        Mode = 'default' },
    @{ Token = '8783c3dd'; Dir = 'witch';            Name = 'witch';                         Mode = 'default' },
    @{ Token = 'abac0a32'; Dir = 'wither';           Name = 'wither';                        Mode = 'wither' },
    @{ Token = '3bd25c83'; Dir = 'wither';           Name = 'wither_invulnerable';           Mode = 'wither_invuln' },
    @{ Token = '71969539'; Dir = 'wither';           Name = 'wither_armor';                  Mode = 'wither_armor' },
    @{ Token = '4ae7c735'; Dir = 'blaze';            Name = 'blaze';                         Mode = 'default' },
    @{ Token = '9f7af7a5'; Dir = 'ender_dragon';     Name = 'dragon_fireball';               Mode = 'default' },
    @{ Token = '0d88ef82'; Dir = 'ender_dragon';     Name = 'ender_dragon';                  Mode = 'default' },
    @{ Token = 'c7d00253'; Dir = 'enderman';         Name = 'enderman';                      Mode = 'default' },
    @{ Token = '2391f1b3'; Dir = 'iron_golem';       Name = 'iron_golem';                    Mode = 'iron_golem' },
    @{ Token = '3bc9a15d'; Dir = 'iron_golem';       Name = 'iron_golem_crackiness_high';    Mode = 'iron_golem' },
    @{ Token = '4cb78cdd'; Dir = 'iron_golem';       Name = 'iron_golem_crackiness_medium';  Mode = 'iron_golem' },
    @{ Token = 'f59f2e32'; Dir = 'phantom';          Name = 'phantom';                       Mode = 'default' },
    @{ Token = '688fc9c0'; Dir = 'sniffer';          Name = 'sniffer';                       Mode = 'default' },
    @{ Token = '06f6f26b'; Dir = 'strider';          Name = 'strider';                       Mode = 'default' },
    @{ Token = '52fe734c'; Dir = 'strider';          Name = 'strider_cold';                  Mode = 'default' },
    @{ Token = 'af1391b9'; Dir = 'villager';         Name = 'villager';                      Mode = 'default' },
    @{ Token = 'e66bf040'; Dir = 'wandering_trader'; Name = 'wandering_trader';              Mode = 'default' },
    @{ Token = '06223cf1'; Dir = 'warden';           Name = 'warden';                        Mode = 'warden' },
    @{ Token = '68bde55d'; Dir = 'warden';           Name = 'warden_bioluminescent_overlay'; Mode = 'warden_glow' },
    @{ Token = '7d44dd3b'; Dir = 'warden';           Name = 'warden_heart';                  Mode = 'warden_glow' },
    @{ Token = '2c3a642a'; Dir = 'hoglin';           Name = 'hoglin';                        Mode = 'default' }
)

$CSharpCode = @"
using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

public static class JzRectEntity1KBaker {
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

    private static int Align4Dim(double val) {
        int rounded = (int)Math.Round(val);
        int aligned = ((rounded + 2) / 4) * 4;
        return Math.Max(4, Math.Min(1024, aligned));
    }

    public static int[] BakeRect1K(
            string srcPng,
            string entityName,
            string mode,
            int baseLongEdge,
            string dstDiffPng,
            string dstNormPng,
            string dstRhgPng) {

        using (var src = new Bitmap(srcPng)) {
            int outW, outH;
            if (src.Width >= src.Height) {
                outW = Align4Dim(baseLongEdge);
                outH = Align4Dim((double)baseLongEdge * src.Height / Math.Max(1, src.Width));
            } else {
                outH = Align4Dim(baseLongEdge);
                outW = Align4Dim((double)baseLongEdge * src.Width / Math.Max(1, src.Height));
            }

            using (var work = new Bitmap(outW, outH, PixelFormat.Format32bppArgb)) {
                using (var g = Graphics.FromImage(work)) {
                    g.InterpolationMode = InterpolationMode.HighQualityBicubic;
                    g.PixelOffsetMode = PixelOffsetMode.Half;
                    g.SmoothingMode = SmoothingMode.HighQuality;
                    g.CompositingMode = CompositingMode.SourceCopy;
                    g.DrawImage(src, 0, 0, outW, outH);
                }

                var rect = new Rectangle(0, 0, outW, outH);
                var bd = work.LockBits(rect, ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
                int stride = Math.Abs(bd.Stride);
                int bytes = stride * outH;
                byte[] srcBuf = new byte[bytes];
                Marshal.Copy(bd.Scan0, srcBuf, 0, bytes);
                work.UnlockBits(bd);

                float[] heightF = new float[outW * outH];
                byte[] diffBuf = new byte[bytes];
                byte[] rhgBuf = new byte[bytes];
                byte[] normBuf = new byte[bytes];

                for (int y = 0; y < outH; y++) {
                    int rowOff = y * stride;
                    int hRow = y * outW;
                    for (int x = 0; x < outW; x++) {
                        int i = rowOff + x * 4;
                        byte b = srcBuf[i], g = srcBuf[i + 1], r = srcBuf[i + 2], a = srcBuf[i + 3];
                        float h, s, v;
                        RgbToHsv(r, g, b, out h, out s, out v);

                        byte outA;
                        if (mode == "warden_glow") {
                            outA = a;
                        } else if (mode == "wither_armor") {
                            bool isGoldEnergy = (h >= 14.0f && h <= 68.0f && s >= 0.24f && v >= 0.30f);
                            bool isHotWhite = (s < 0.24f && v >= 0.88f);
                            bool keep = (a >= 96) && (isGoldEnergy || isHotWhite);
                            outA = keep ? (byte)255 : (byte)0;
                            if (keep) {
                                r = (byte)Math.Min(255, (int)(r * 1.15f));
                                g = (byte)Math.Min(255, (int)(g * 1.12f));
                                b = (byte)Math.Min(255, (int)(b * 1.04f));
                            }
                        } else {
                            outA = (a >= 128) ? (byte)255 : (byte)0;
                        }

                        if (outA == 0) {
                            diffBuf[i] = 0; diffBuf[i + 1] = 0; diffBuf[i + 2] = 0; diffBuf[i + 3] = 0;
                            heightF[hRow + x] = 0.0f;
                            rhgBuf[i] = 0; rhgBuf[i + 1] = 48; rhgBuf[i + 2] = 0; rhgBuf[i + 3] = 255;
                            continue;
                        }

                        diffBuf[i] = b; diffBuf[i + 1] = g; diffBuf[i + 2] = r; diffBuf[i + 3] = outA;
                        float lVal = (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255.0f;

                        byte metal = 0;
                        byte smooth = 50;
                        float hVal = lVal;

                        if (mode == "iron_golem") {
                            bool isVine = (h >= 68.0f && h <= 165.0f && s >= 0.22f && v >= 0.16f);
                            bool isYellowFlower = (h >= 38.0f && h <= 68.0f && s >= 0.45f && v >= 0.42f);
                            bool isRust = (h >= 8.0f && h <= 36.0f && s >= 0.28f && v < 0.55f);
                            if (isYellowFlower) {
                                metal = 0; smooth = 48; hVal = 0.96f;
                            } else if (isVine) {
                                metal = 0; smooth = 52; hVal = Math.Min(0.94f, 0.78f + lVal * 0.22f);
                            } else if (isRust) {
                                metal = 140; smooth = 72; hVal = Math.Max(0.20f, lVal * 0.65f);
                            } else {
                                // Brushed wrought iron: realistic metalness + smooth rough-iron sheen (zero mirror speckle!)
                                metal = 215;
                                smooth = (byte)Math.Max(92, Math.Min(138, (int)(94 + lVal * 38.0f)));
                                hVal = 0.24f + lVal * 0.48f;
                            }
                        } else if (mode == "warden") {
                            bool isBone = (s < 0.42f && v >= 0.34f && r >= b * 0.92f) || (h >= 24.0f && h <= 62.0f && s >= 0.10f && s <= 0.55f && v >= 0.38f);
                            bool isGlow = (h >= 165.0f && h <= 210.0f && s >= 0.32f && v >= 0.38f);
                            metal = 0;
                            if (isBone) {
                                smooth = 74; hVal = Math.Min(1.0f, 0.68f + (v - 0.34f) * 0.52f);
                            } else if (isGlow) {
                                smooth = 195; hVal = 0.48f + v * 0.28f;
                            } else {
                                smooth = 44; hVal = Math.Max(0.06f, lVal * 0.50f);
                            }
                        } else if (mode == "warden_glow") {
                            metal = 0; smooth = 220; hVal = 0.50f + lVal * 0.50f;
                        } else if (mode == "wither_armor") {
                            metal = 0; smooth = 235;
                        } else if (mode == "wither_invuln") {
                            bool glow = (s < 0.28f && v >= 0.72f) || (h >= 170.0f && h <= 245.0f && s >= 0.22f && v >= 0.36f);
                            metal = 0; smooth = glow ? (byte)235 : (byte)86;
                        } else if (mode == "wither") {
                            bool glow = (s < 0.28f && v >= 0.72f) || (h >= 165.0f && h <= 225.0f && s >= 0.22f && v >= 0.36f);
                            metal = 0; smooth = glow ? (byte)218 : (byte)58;
                        } else if (entityName == "copper_golem") {
                            if (h <= 42.0f && s >= 0.28f && v >= 0.22f) { metal = 225; smooth = 175; }
                            else { metal = 0; smooth = 65; }
                        } else if (entityName == "copper_golem_oxidized") {
                            if (h <= 36.0f && s >= 0.35f && v >= 0.25f) { metal = 180; smooth = 130; }
                            else { metal = 0; smooth = 58; }
                        } else if (entityName == "piglin" || entityName == "piglin_brute") {
                            if (h >= 34.0f && h <= 62.0f && s >= 0.48f && v >= 0.42f) { metal = 235; smooth = 205; }
                            else { metal = 0; smooth = 52; }
                        } else if (entityName == "ravager") {
                            if (s < 0.16f && v >= 0.46f) { metal = 200; smooth = 148; }
                            else { metal = 0; smooth = 48; }
                        } else if (entityName == "pillager" || entityName == "vindicator" || entityName == "evoker") {
                            if (h >= 35.0f && h <= 60.0f && s >= 0.50f && v >= 0.45f) { metal = 220; smooth = 195; }
                            else { metal = 0; smooth = 50; }
                        } else if (entityName == "blaze" || entityName == "dragon_fireball") {
                            metal = (entityName == "blaze" && v >= 0.72f) ? (byte)95 : (byte)0;
                            smooth = (v >= 0.65f) ? (byte)185 : (byte)85;
                        } else if (entityName == "squid" || entityName == "glow_squid" || entityName == "guardian" || entityName == "elder_guardian") {
                            metal = 0; smooth = 145;
                        } else if (entityName == "ender_dragon" || entityName == "enderman" || entityName == "creaking") {
                            bool glowingEye = (s >= 0.45f && v >= 0.65f);
                            metal = 0; smooth = glowingEye ? (byte)215 : (byte)55;
                        } else {
                            metal = 0; smooth = 48;
                        }

                        heightF[hRow + x] = Math.Max(0.0f, Math.Min(1.0f, hVal));
                        rhgBuf[i]     = metal;
                        rhgBuf[i + 1] = smooth;
                        rhgBuf[i + 2] = (byte)(heightF[hRow + x] * 255.0f);
                        rhgBuf[i + 3] = 255;
                    }
                }

                // Balanced Sobel normal map (preserves crisp relief without flipping normals sideways into self-shadow!)
                float fineStr = (mode == "iron_golem" || mode == "warden") ? 2.2f : 1.9f;
                float medStr  = (mode == "iron_golem" || mode == "warden") ? 0.75f : 0.45f;
                for (int y = 0; y < outH; y++) {
                    int ym1 = Math.Max(0, y - 1), yp1 = Math.Min(outH - 1, y + 1);
                    int ym3 = Math.Max(0, y - 3), yp3 = Math.Min(outH - 1, y + 3);
                    int rowOff = y * stride;
                    for (int x = 0; x < outW; x++) {
                        int xm1 = Math.Max(0, x - 1), xp1 = Math.Min(outW - 1, x + 1);
                        int xm3 = Math.Max(0, x - 3), xp3 = Math.Min(outW - 1, x + 3);

                        float fdx = (heightF[ym1 * outW + xp1] + 2.0f * heightF[y * outW + xp1] + heightF[yp1 * outW + xp1])
                                  - (heightF[ym1 * outW + xm1] + 2.0f * heightF[y * outW + xm1] + heightF[yp1 * outW + xm1]);
                        float fdy = (heightF[yp1 * outW + xm1] + 2.0f * heightF[yp1 * outW + x] + heightF[yp1 * outW + xp1])
                                  - (heightF[ym1 * outW + xm1] + 2.0f * heightF[ym1 * outW + x] + heightF[ym1 * outW + xp1]);
                        float mdx = heightF[y * outW + xp3] - heightF[y * outW + xm3];
                        float mdy = heightF[yp3 * outW + x] - heightF[ym3 * outW + x];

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

                SavePng(diffBuf, outW, outH, dstDiffPng);
                SavePng(normBuf, outW, outH, dstNormPng);
                SavePng(rhgBuf,  outW, outH, dstRhgPng);
                return new int[] { outW, outH };
            }
        }
    }

    private static void SavePng(byte[] buf, int w, int h, string path) {
        using (var bmp = new Bitmap(w, h, PixelFormat.Format32bppArgb)) {
            var bd = bmp.LockBits(new Rectangle(0, 0, w, h), ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
            Marshal.Copy(buf, 0, bd.Scan0, buf.Length);
            bmp.UnlockBits(bd);
            bmp.Save(path, ImageFormat.Png);
        }
    }

    public static void PatchKvd(string ktx2Path, string role, string targetFmt, string colorSpace) {
        byte[] file = File.ReadAllBytes(ktx2Path);
        if (file.Length < 80) throw new InvalidDataException("Invalid KTX2: " + ktx2Path);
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

Add-Type -ReferencedAssemblies 'System.Drawing' -TypeDefinition $CSharpCode

$rawFiles = Get-ChildItem -LiteralPath $RawDir -File -Filter '*.png'
$scratchRoot = Join-Path $env:TEMP ("jz_ent1k_" + [guid]::NewGuid().ToString('N').Substring(0,8))
New-Item -ItemType Directory -Path $scratchRoot -Force | Out-Null

# Resolve each job's source file upfront
$resolvedJobs = @()
foreach ($job in $EntityJobs) {
    $match = $rawFiles | Where-Object { $_.Name -like "*$($job.Token)*" } | Select-Object -First 1
    if (-not $match) {
        Write-Warning "SKIP: no raw PNG matched token '$($job.Token)' for $($job.Dir)/$($job.Name)"
        continue
    }
    $resolvedJobs += @{
        SrcPath = $match.FullName
        SrcName = $match.Name
        Dir     = $job.Dir
        Name    = $job.Name
        Mode    = $job.Mode
    }
}

Write-Host "Rebaking $($resolvedJobs.Count) entity textures at 1K base (aspect-preserved) using $Workers parallel workers..."

$pool = [RunspaceFactory]::CreateRunspacePool(1, $Workers)
$pool.Open()
$tasks = New-Object System.Collections.Generic.List[object]

$workerScript = {
    param($job, $EntityRoot, $KtxExe, $BaseLongEdge, $scratchRoot, $CSharpCode)
    $ErrorActionPreference = 'Stop'
    Add-Type -AssemblyName System.Drawing
    if (-not ([System.Management.Automation.PSTypeName]'JzRectEntity1KBaker').Type) {
        Add-Type -ReferencedAssemblies 'System.Drawing' -TypeDefinition $CSharpCode
    }
    $outDir = Join-Path $EntityRoot $job.Dir
    New-Item -ItemType Directory -Path $outDir -Force | Out-Null
    $jobScratch = Join-Path $scratchRoot $job.Name
    New-Item -ItemType Directory -Path $jobScratch -Force | Out-Null

    $pDiff = Join-Path $jobScratch "$($job.Name)_diff.png"
    $pNorm = Join-Path $jobScratch "$($job.Name)_norm.png"
    $pRhg  = Join-Path $jobScratch "$($job.Name)_rhg.png"

    $dims = [JzRectEntity1KBaker]::BakeRect1K($job.SrcPath, $job.Name, $job.Mode, $BaseLongEdge, $pDiff, $pNorm, $pRhg)
    $w = $dims[0]
    $h = $dims[1]

    $specs = @(
        @{ In = $pDiff; Out = (Join-Path $outDir "$($job.Name)_diffuseOriginal.ktx2"); Fmt = 'R8G8B8A8_SRGB';  Tf = 'srgb';   Role = 'DIFFUSE'; Vk = 'VK_FORMAT_BC7_SRGB_BLOCK';  Cs = 'SRGB' },
        @{ In = $pNorm; Out = (Join-Path $outDir "$($job.Name)_normal.ktx2");          Fmt = 'R8G8B8A8_UNORM'; Tf = 'linear'; Role = 'NORMAL';  Vk = 'VK_FORMAT_BC7_UNORM_BLOCK'; Cs = 'LINEAR' },
        @{ In = $pRhg;  Out = (Join-Path $outDir "$($job.Name)_rhgsbm.ktx2");          Fmt = 'R8G8B8A8_UNORM'; Tf = 'linear'; Role = 'RHGSBM';  Vk = 'VK_FORMAT_BC7_UNORM_BLOCK'; Cs = 'LINEAR' }
    )
    foreach ($s in $specs) {
        $tmpKtx = Join-Path $jobScratch "$($job.Name)_$($s.Role).ktx2"
        & $KtxExe create --format $s.Fmt --assign-tf $s.Tf --width $w --height $h --generate-mipmap --encode uastc --uastc-quality 2 --uastc-rdo --uastc-rdo-l 1.0 --zstd 22 --threads 2 $s.In $tmpKtx 2>&1 | Out-Null
        if ($LASTEXITCODE -ne 0) {
            throw "ktx create failed for $($job.Name) $($s.Role) (${w}x${h}) exit=$LASTEXITCODE"
        }
        [JzRectEntity1KBaker]::PatchKvd($tmpKtx, $s.Role, $s.Vk, $s.Cs)
        Move-Item -LiteralPath $tmpKtx -Destination $s.Out -Force
    }
    return "OK: $($job.Dir)/$($job.Name) -> ${w}x${h} (from $($job.SrcName))"
}

foreach ($j in $resolvedJobs) {
    $ps = [PowerShell]::Create()
    $ps.RunspacePool = $pool
    [void]$ps.AddScript($workerScript)
    [void]$ps.AddArgument($j)
    [void]$ps.AddArgument($EntityRoot)
    [void]$ps.AddArgument($KtxExe)
    [void]$ps.AddArgument($BaseLongEdge)
    [void]$ps.AddArgument($scratchRoot)
    [void]$ps.AddArgument($CSharpCode)
    $handle = $ps.BeginInvoke()
    $tasks.Add([PSCustomObject]@{ PS = $ps; Handle = $handle; Name = $j.Name })
}

$errors = 0
foreach ($t in $tasks) {
    try {
        $res = $t.PS.EndInvoke($t.Handle)
        foreach ($line in $res) { Write-Host $line }
    } catch {
        Write-Warning "FAIL ($($t.Name)): $($_.Exception.Message)"
        $errors++
    } finally {
        $t.PS.Dispose()
    }
}
$pool.Close()
$pool.Dispose()
Remove-Item -Recurse -Force $scratchRoot -ErrorAction SilentlyContinue

if ($errors -gt 0) {
    throw "Completed with $errors error(s)."
}
Write-Host "ALL $($resolvedJobs.Count) 1K-BASE RECTANGULAR ENTITY KTX2 TEXTURES REBAKED CLEANLY!"
