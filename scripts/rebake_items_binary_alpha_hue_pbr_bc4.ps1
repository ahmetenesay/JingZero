param(
    [string]$ItemDir = 'C:\Users\aziml\my_projects\JingZero\src\main\resources\assets\jing_zero\textures\item',
    [int]$TargetResolution = 1024,
    [int]$Workers = 12,
    [string[]]$FilterItems = @()
)

$ErrorActionPreference = 'Stop'
Add-Type -AssemblyName System.Drawing

$KtxExe = 'C:\Program Files\KTX-Software\bin\ktx.exe'
if (-not (Test-Path -LiteralPath $KtxExe)) {
    $KtxExe = (Get-Command ktx.exe -ErrorAction Stop).Source
}

Add-Type -ReferencedAssemblies 'System.Drawing' -TypeDefinition @"
using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Runtime.InteropServices;
using System.Text;

public static class JzItemRebaker {
    private static void RgbToHsv(byte rB, byte gB, byte bB, out float h, out float s, out float v) {
        float r = rB / 255.0f;
        float g = gB / 255.0f;
        float b = bB / 255.0f;
        float max = Math.Max(r, Math.Max(g, b));
        float min = Math.Min(r, Math.Min(g, b));
        float delta = max - min;
        v = max;
        s = (max > 1e-5f) ? (delta / max) : 0.0f;
        if (delta < 1e-5f) {
            h = 0.0f;
        } else if (max == r) {
            h = 60.0f * (((g - b) / delta) % 6.0f);
        } else if (max == g) {
            h = 60.0f * (((b - r) / delta) + 2.0f);
        } else {
            h = 60.0f * (((r - g) / delta) + 4.0f);
        }
        if (h < 0.0f) h += 360.0f;
    }

    public static void ProcessDiffuseAndRhgsbm(
            string itemName,
            string srcDiffusePng,
            string dstDiffusePng,
            string srcRhgsbmPng,
            string dstRhgsbmPng) {
        string lower = itemName.ToLowerInvariant();
        bool isNetherite = lower.Contains("netherite");
        bool isDiamond   = lower.Contains("diamond");
        bool isGold      = lower.Contains("gold") || lower.Contains("bell") || lower.Contains("clock") || lower.Contains("spyglass") || lower.Contains("raw_gold");
        bool isIronLike  = lower.Contains("iron") || lower.Contains("chainmail") || lower.Contains("shears")
                        || lower.Contains("bucket") || lower.Contains("compass") || lower.Contains("minecart")
                        || lower.Contains("anvil") || lower.Contains("cauldron") || lower.Contains("hopper")
                        || lower.Contains("flint_and_steel") || lower.Contains("crossbow") || lower.Contains("trident")
                        || lower.Contains("shield") || lower.Contains("rail") || lower.Contains("heavy_weighted")
                        || lower.Contains("light_weighted") || lower.Contains("spyglass");
        bool isCopper    = lower.Contains("copper") || lower.Contains("lightning_rod") || lower.Contains("brush");
        bool isGem       = lower.Contains("emerald") || lower.Contains("amethyst") || lower.Contains("lapis")
                        || lower.Contains("quartz") || lower.Contains("prismarine") || lower.Contains("ender_pearl")
                        || lower.Contains("ender_eye") || lower.Contains("echo_shard") || lower.Contains("music_disc")
                        || lower.Contains("crystal") || lower.Contains("glowstone");
        bool isAlwaysMatte = lower.Contains("apple") || lower.Contains("bread") || lower.Contains("beef")
                        || lower.Contains("porkchop") || lower.Contains("mutton") || lower.Contains("chicken")
                        || lower.Contains("rabbit") || lower.Contains("cod") || lower.Contains("salmon")
                        || lower.Contains("potato") || lower.Contains("carrot") || lower.Contains("beetroot")
                        || lower.Contains("melon") || lower.Contains("berry") || lower.Contains("cookie")
                        || lower.Contains("cake") || lower.Contains("pie") || lower.Contains("stew")
                        || lower.Contains("soup") || lower.Contains("leather") || lower.Contains("wood")
                        || lower.Contains("wooden") || lower.Contains("stick") || lower.Contains("paper")
                        || lower.Contains("book") || lower.Contains("feather") || lower.Contains("leather")
                        || lower.Contains("saddle") || lower.Contains("lead") || lower.Contains("string")
                        || lower.Contains("wheat") || lower.Contains("seed") || lower.Contains("bone")
                        || lower.Contains("coal") || lower.Contains("charcoal") || lower.Contains("flint")
                        || lower.Contains("stone") || lower.Contains("clay") || lower.Contains("brick");

        using (var diffBmp = new Bitmap(srcDiffusePng))
        using (var diffWork = new Bitmap(diffBmp.Width, diffBmp.Height, PixelFormat.Format32bppArgb))
        using (var rhgBmp = File.Exists(srcRhgsbmPng) ? new Bitmap(srcRhgsbmPng) : new Bitmap(diffBmp.Width, diffBmp.Height, PixelFormat.Format32bppArgb))
        using (var rhgWork = new Bitmap(diffBmp.Width, diffBmp.Height, PixelFormat.Format32bppArgb)) {
            using (var g1 = Graphics.FromImage(diffWork)) { g1.DrawImageUnscaled(diffBmp, 0, 0); }
            using (var g2 = Graphics.FromImage(rhgWork)) {
                if (rhgBmp.Width == diffBmp.Width && rhgBmp.Height == diffBmp.Height)
                    g2.DrawImageUnscaled(rhgBmp, 0, 0);
                else
                    g2.DrawImage(rhgBmp, 0, 0, diffBmp.Width, diffBmp.Height);
            }

            var rect = new Rectangle(0, 0, diffWork.Width, diffWork.Height);
            var bdD = diffWork.LockBits(rect, ImageLockMode.ReadWrite, PixelFormat.Format32bppArgb);
            var bdR = rhgWork.LockBits(rect, ImageLockMode.ReadWrite, PixelFormat.Format32bppArgb);
            try {
                int bytes = Math.Abs(bdD.Stride) * diffWork.Height;
                byte[] bufD = new byte[bytes];
                byte[] bufR = new byte[bytes];
                Marshal.Copy(bdD.Scan0, bufD, 0, bytes);
                Marshal.Copy(bdR.Scan0, bufR, 0, bytes);

                for (int i = 0; i < bytes; i += 4) {
                    byte b = bufD[i];
                    byte g = bufD[i + 1];
                    byte r = bufD[i + 2];
                    byte a = bufD[i + 3];

                    if (a < 128) {
                        bufD[i] = 0;
                        bufD[i + 1] = 0;
                        bufD[i + 2] = 0;
                        bufD[i + 3] = 0;

                        bufR[i] = 0;     // B: Metal
                        bufR[i + 1] = 0; // G: Smooth
                        bufR[i + 2] = 128; // R: Height neutral
                        bufR[i + 3] = 255;
                        continue;
                    }

                    bufD[i + 3] = 255; // strict binary alpha 255

                    float h, s, v;
                    RgbToHsv(r, g, b, out h, out s, out v);

                    byte smooth = 65;
                    byte metal  = 0;

                    // Wood/leather handle hue band (brown/orange-tan): always matte non-metal
                    bool isWoodHue = (h >= 12.0f && h <= 44.0f && s >= 0.22f);
                    // Cyan/aqua diamond hue band
                    bool isDiamondHue = (h >= 160.0f && h <= 210.0f && s >= 0.25f);
                    // Gold hue band
                    bool isGoldHue = (h > 44.0f && h <= 68.0f && s >= 0.25f);
                    // Copper hue band
                    bool isCopperHue = ((h >= 0.0f && h < 32.0f) || h >= 340.0f) && s >= 0.25f;
                    // Gem hue bands (emerald / blue / purple-magenta)
                    bool isGemHue = ((h >= 85.0f && h <= 155.0f) || (h > 210.0f && h <= 325.0f)) && s >= 0.25f;

                    if (isWoodHue && !isGold && !isCopper) {
                        smooth = 55;
                        metal  = 0;
                    } else if (isAlwaysMatte && !isGold && !isIronLike && !isNetherite && !isDiamond) {
                        smooth = 60;
                        metal  = 0;
                    } else if (isDiamond && (isDiamondHue || s >= 0.18f)) {
                        // Diamond: full green (smooth=255, metal=0)
                        smooth = 255;
                        metal  = 0;
                    } else if (isDiamondHue && !isIronLike && !isNetherite) {
                        smooth = 255;
                        metal  = 0;
                    } else if (isNetherite && !isWoodHue) {
                        // Netherite: full blue (metal=255), uniform brushed smoothness regardless of pixel V
                        smooth = 155;
                        metal  = 255;
                    } else if ((isGold || isGoldHue) && !isAlwaysMatte) {
                        smooth = 235;
                        metal  = 255;
                    } else if (isCopper && isCopperHue) {
                        smooth = 210;
                        metal  = 255;
                    } else if (isIronLike && s < 0.24f) {
                        // Iron/steel/neutral metal: uniform regardless of dark/bright pixel V
                        smooth = 230;
                        metal  = 255;
                    } else if (isGem && isGemHue) {
                        smooth = 235;
                        metal  = 0;
                    } else if (s < 0.16f && !isAlwaysMatte) {
                        // Neutral gray/silver trim on misc items (swords, armor, tools)
                        smooth = 220;
                        metal  = 255;
                    } else {
                        smooth = 70;
                        metal  = 0;
                    }

                    bufR[i]     = metal;
                    bufR[i + 1] = smooth;
                    bufR[i + 3] = 255;
                }

                Marshal.Copy(bufD, 0, bdD.Scan0, bytes);
                Marshal.Copy(bufR, 0, bdR.Scan0, bytes);
            } finally {
                diffWork.UnlockBits(bdD);
                rhgWork.UnlockBits(bdR);
            }

            diffWork.Save(dstDiffusePng, ImageFormat.Png);
            rhgWork.Save(dstRhgsbmPng, ImageFormat.Png);
        }
    }

    public static void SplitAoEdgeToSingleChannelPngs(string srcAoEdgePng, string dstAoPng, string dstEdgePng) {
        using (var src = new Bitmap(srcAoEdgePng))
        using (var work = new Bitmap(src.Width, src.Height, PixelFormat.Format32bppArgb))
        using (var aoBmp = new Bitmap(src.Width, src.Height, PixelFormat.Format32bppArgb))
        using (var edgeBmp = new Bitmap(src.Width, src.Height, PixelFormat.Format32bppArgb)) {
            using (var g = Graphics.FromImage(work)) { g.DrawImageUnscaled(src, 0, 0); }
            var rect = new Rectangle(0, 0, work.Width, work.Height);
            var bdS = work.LockBits(rect, ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
            var bdA = aoBmp.LockBits(rect, ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
            var bdE = edgeBmp.LockBits(rect, ImageLockMode.WriteOnly, PixelFormat.Format32bppArgb);
            try {
                int bytes = Math.Abs(bdS.Stride) * work.Height;
                byte[] sBuf = new byte[bytes];
                byte[] aBuf = new byte[bytes];
                byte[] eBuf = new byte[bytes];
                Marshal.Copy(bdS.Scan0, sBuf, 0, bytes);
                for (int i = 0; i < bytes; i += 4) {
                    byte gEdge = sBuf[i + 1]; // G = Edge
                    byte rAo   = sBuf[i + 2]; // R = AO
                    aBuf[i] = rAo;   aBuf[i + 1] = rAo;   aBuf[i + 2] = rAo;   aBuf[i + 3] = 255;
                    eBuf[i] = gEdge; eBuf[i + 1] = gEdge; eBuf[i + 2] = gEdge; eBuf[i + 3] = 255;
                }
                Marshal.Copy(aBuf, 0, bdA.Scan0, bytes);
                Marshal.Copy(eBuf, 0, bdE.Scan0, bytes);
            } finally {
                work.UnlockBits(bdS);
                aoBmp.UnlockBits(bdA);
                edgeBmp.UnlockBits(bdE);
            }
            aoBmp.Save(dstAoPng, ImageFormat.Png);
            edgeBmp.Save(dstEdgePng, ImageFormat.Png);
        }
    }

    public static void PatchKvd(string ktx2Path, string role, string targetFmt, string colorSpace) {
        byte[] file = File.ReadAllBytes(ktx2Path);
        if (file.Length < 80) throw new InvalidDataException("Invalid KTX2: " + ktx2Path);
        uint levelCount = BitConverter.ToUInt32(file, 0x28);
        int levelIdxBytes = (int)(Math.Max(1u, levelCount) * 24);
        int headerPlusLevels = 80 + levelIdxBytes;
        uint dfdOff = BitConverter.ToUInt32(file, 0x30);
        uint dfdLen = BitConverter.ToUInt32(file, 0x34);
        uint sgdOff = BitConverter.ToUInt32(file, 0x40);
        ulong sgdLen = BitConverter.ToUInt64(file, 0x48);

        var entries = new List<byte[]>();
        entries.Add(BuildKvdEntry("JZ_TEXTURE_ROLE", role));
        entries.Add(BuildKvdEntry("JZ_TARGET_FORMAT", targetFmt));
        entries.Add(BuildKvdEntry("JZ_COLOR_SPACE", colorSpace));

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
                if (!key.StartsWith("JZ_", StringComparison.Ordinal)) {
                    byte[] rawEntry = new byte[4 + kvLen];
                    Buffer.BlockCopy(oldKvd, p - 4, rawEntry, 0, rawEntry.Length);
                    entries.Add(Align4(rawEntry));
                }
                p += (int)((kvLen + 3) & ~3u);
            }
        }

        byte[] newKvd;
        using (var ms = new MemoryStream()) {
            foreach (var e in entries) ms.Write(e, 0, e.Length);
            newKvd = ms.ToArray();
        }

        byte[] dfdBytes = new byte[dfdLen];
        Buffer.BlockCopy(file, (int)dfdOff, dfdBytes, 0, (int)dfdLen);

        int tailStart = (sgdLen > 0 && sgdOff > 0) ? (int)sgdOff : (int)(dfdOff + dfdLen);
        int oldKvdEnd = (writerLen > 0) ? (int)(writerVer + ((writerLen + 3) & ~3u)) : (int)(dfdOff + dfdLen);
        if (tailStart < oldKvdEnd) tailStart = oldKvdEnd;
        byte[] tailBytes = new byte[file.Length - tailStart];
        Buffer.BlockCopy(file, tailStart, tailBytes, 0, tailBytes.Length);

        int newDfdOff = headerPlusLevels;
        int newKvdOff = newDfdOff + dfdBytes.Length;
        int newTailOff = newKvdOff + newKvd.Length;
        if (sgdLen > 0 && (newTailOff & 7) != 0) {
            int pad = 8 - (newTailOff & 7);
            newTailOff += pad;
        }
        int delta = newTailOff - tailStart;

        byte[] outFile = new byte[newTailOff + tailBytes.Length];
        Buffer.BlockCopy(file, 0, outFile, 0, headerPlusLevels);
        Buffer.BlockCopy(dfdBytes, 0, outFile, newDfdOff, dfdBytes.Length);
        Buffer.BlockCopy(newKvd, 0, outFile, newKvdOff, newKvd.Length);
        Buffer.BlockCopy(tailBytes, 0, outFile, newTailOff, tailBytes.Length);

        BitConverter.GetBytes((uint)newDfdOff).CopyTo(outFile, 0x30);
        BitConverter.GetBytes((uint)dfdBytes.Length).CopyTo(outFile, 0x34);
        BitConverter.GetBytes((uint)newKvdOff).CopyTo(outFile, 0x38);
        BitConverter.GetBytes((uint)newKvd.Length).CopyTo(outFile, 0x3C);
        if (sgdLen > 0 && sgdOff > 0) {
            BitConverter.GetBytes((ulong)((long)sgdOff + delta)).CopyTo(outFile, 0x40);
        }
        for (int i = 0; i < (int)levelCount; i++) {
            int idxOff = 80 + i * 24;
            ulong lvOff = BitConverter.ToUInt64(outFile, idxOff);
            BitConverter.GetBytes((ulong)((long)lvOff + delta)).CopyTo(outFile, idxOff);
        }
        File.WriteAllBytes(ktx2Path, outFile);
    }

    private static byte[] BuildKvdEntry(string key, string val) {
        byte[] k = Encoding.UTF8.GetBytes(key);
        byte[] v = Encoding.UTF8.GetBytes(val);
        uint kvLen = (uint)(k.Length + 1 + v.Length + 1);
        int padded = (int)((4 + kvLen + 3) & ~3u);
        byte[] buf = new byte[padded];
        BitConverter.GetBytes(kvLen).CopyTo(buf, 0);
        Buffer.BlockCopy(k, 0, buf, 4, k.Length);
        Buffer.BlockCopy(v, 0, buf, 4 + k.Length + 1, v.Length);
        return buf;
    }

    private static byte[] Align4(byte[] raw) {
        int padded = (raw.Length + 3) & ~3;
        if (padded == raw.Length) return raw;
        byte[] b = new byte[padded];
        Buffer.BlockCopy(raw, 0, b, 0, raw.Length);
        return b;
    }
}
"@

$ScratchRoot = Join-Path $env:TEMP 'jz_item_rebake'
New-Item -ItemType Directory -Path $ScratchRoot -Force | Out-Null

$folders = Get-ChildItem -LiteralPath $ItemDir -Directory | Sort-Object Name
if ($FilterItems.Count -gt 0) {
    $set = [System.Collections.Generic.HashSet[string]]::new($FilterItems, [System.StringComparer]::OrdinalIgnoreCase)
    $folders = $folders | Where-Object { $set.Contains($_.Name) }
}

Write-Host "Re-baking $($folders.Count) item folders (Workers=$Workers)..."

$pool = [runspacefactory]::CreateRunspacePool(1, [Math]::Max(1, $Workers))
$pool.Open()

$scriptBlock = {
    param($folderPath, $folderName, $KtxExe, $ScratchRoot, $TargetResolution)
    $tid = [System.Threading.Thread]::CurrentThread.ManagedThreadId
    $wDir = Join-Path $ScratchRoot "w_$tid"
    New-Item -ItemType Directory -Path $wDir -Force | Out-Null

    $diffKtx = Join-Path $folderPath "${folderName}_diffuseOriginal.ktx2"
    $rhgKtx  = Join-Path $folderPath "${folderName}_rhgsbm.ktx2"
    $aoEdgeKtx = Join-Path $folderPath "${folderName}_ao_edge.ktx2"
    $aoKtx   = Join-Path $folderPath "${folderName}_ao.ktx2"
    $edgeKtx = Join-Path $folderPath "${folderName}_edge.ktx2"

    $uid = [guid]::NewGuid().ToString('N')
    $rawDiff = Join-Path $wDir "${uid}_diff_raw.png"
    $dstDiff = Join-Path $wDir "${uid}_diff_out.png"
    $rawRhg  = Join-Path $wDir "${uid}_rhg_raw.png"
    $dstRhg  = Join-Path $wDir "${uid}_rhg_out.png"
    $rawAe   = Join-Path $wDir "${uid}_ae_raw.png"
    $dstAo   = Join-Path $wDir "${uid}_ao_out.png"
    $dstEdge = Join-Path $wDir "${uid}_edge_out.png"

    try {
        if (Test-Path -LiteralPath $diffKtx) {
            & $KtxExe extract --level 0 $diffKtx $rawDiff 2>$null
            if (Test-Path -LiteralPath $rhgKtx) {
                & $KtxExe extract --level 0 $rhgKtx $rawRhg 2>$null
            }
            if ((Test-Path -LiteralPath $rawDiff)) {
                [JzItemRebaker]::ProcessDiffuseAndRhgsbm($folderName, $rawDiff, $dstDiff, $rawRhg, $dstRhg)

                $tmpDiffKtx = Join-Path $wDir "${uid}_diff.ktx2"
                & $KtxExe create --format R8G8B8A8_SRGB --assign-tf srgb --width $TargetResolution --height $TargetResolution --generate-mipmap --encode uastc --uastc-quality 2 --uastc-rdo --uastc-rdo-l 1.0 --zstd 19 --threads 1 $dstDiff $tmpDiffKtx 2>$null
                if ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath $tmpDiffKtx)) {
                    [JzItemRebaker]::PatchKvd($tmpDiffKtx, 'DIFFUSE', 'VK_FORMAT_BC7_SRGB_BLOCK', 'SRGB')
                    Move-Item -LiteralPath $tmpDiffKtx -Destination $diffKtx -Force
                }

                $tmpRhgKtx = Join-Path $wDir "${uid}_rhg.ktx2"
                & $KtxExe create --format R8G8B8A8_UNORM --assign-tf linear --width $TargetResolution --height $TargetResolution --generate-mipmap --encode uastc --uastc-quality 2 --uastc-rdo --uastc-rdo-l 1.0 --zstd 19 --threads 1 $dstRhg $tmpRhgKtx 2>$null
                if ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath $tmpRhgKtx)) {
                    [JzItemRebaker]::PatchKvd($tmpRhgKtx, 'RHGSBM', 'VK_FORMAT_BC7_UNORM_BLOCK', 'LINEAR')
                    Move-Item -LiteralPath $tmpRhgKtx -Destination $rhgKtx -Force
                }
            }
        }

        if (Test-Path -LiteralPath $aoEdgeKtx) {
            & $KtxExe extract --level 0 $aoEdgeKtx $rawAe 2>$null
            if (Test-Path -LiteralPath $rawAe) {
                [JzItemRebaker]::SplitAoEdgeToSingleChannelPngs($rawAe, $dstAo, $dstEdge)

                $tmpAoKtx = Join-Path $wDir "${uid}_ao.ktx2"
                & $KtxExe create --format R8_UNORM --assign-tf linear --width $TargetResolution --height $TargetResolution --generate-mipmap --encode uastc --uastc-quality 2 --uastc-rdo --uastc-rdo-l 1.0 --zstd 19 --threads 1 $dstAo $tmpAoKtx 2>$null
                if ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath $tmpAoKtx)) {
                    [JzItemRebaker]::PatchKvd($tmpAoKtx, 'AO', 'VK_FORMAT_BC4_UNORM_BLOCK', 'LINEAR')
                    Move-Item -LiteralPath $tmpAoKtx -Destination $aoKtx -Force
                }

                $tmpEdgeKtx = Join-Path $wDir "${uid}_edge.ktx2"
                & $KtxExe create --format R8_UNORM --assign-tf linear --width $TargetResolution --height $TargetResolution --generate-mipmap --encode uastc --uastc-quality 2 --uastc-rdo --uastc-rdo-l 1.0 --zstd 19 --threads 1 $dstEdge $tmpEdgeKtx 2>$null
                if ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath $tmpEdgeKtx)) {
                    [JzItemRebaker]::PatchKvd($tmpEdgeKtx, 'EDGE', 'VK_FORMAT_BC4_UNORM_BLOCK', 'LINEAR')
                    Move-Item -LiteralPath $tmpEdgeKtx -Destination $edgeKtx -Force
                }

                if ((Test-Path -LiteralPath $aoKtx) -and (Test-Path -LiteralPath $edgeKtx)) {
                    Remove-Item -LiteralPath $aoEdgeKtx -Force
                }
            }
        }
        return "OK:$folderName"
    } catch {
        return "ERR:${folderName}:$($_.Exception.Message)"
    } finally {
        Remove-Item -LiteralPath $rawDiff,$dstDiff,$rawRhg,$dstRhg,$rawAe,$dstAo,$dstEdge -ErrorAction SilentlyContinue
    }
}

$handles = New-Object 'System.Collections.Generic.List[hashtable]'
foreach ($f in $folders) {
    $ps = [powershell]::Create()
    $ps.RunspacePool = $pool
    [void]$ps.AddScript($scriptBlock).AddArgument($f.FullName).AddArgument($f.Name).AddArgument($KtxExe).AddArgument($ScratchRoot).AddArgument($TargetResolution)
    $handles.Add(@{ Ps = $ps; Handle = $ps.BeginInvoke() })
}

$ok = 0; $err = 0
for ($i = 0; $i -lt $handles.Count; $i++) {
    $res = $handles[$i].Ps.EndInvoke($handles[$i].Handle)
    $handles[$i].Ps.Dispose()
    if ($res -like 'OK:*') { $ok++ } else { $err++; Write-Warning $res }
    if ((($i + 1) % 50) -eq 0 -or ($i + 1) -eq $handles.Count) {
        Write-Host "Progress: $($i + 1)/$($handles.Count) (OK=$ok, ERR=$err)"
    }
}
$pool.Close()
$pool.Dispose()
Write-Host "Done! OK=$ok, ERR=$err"
