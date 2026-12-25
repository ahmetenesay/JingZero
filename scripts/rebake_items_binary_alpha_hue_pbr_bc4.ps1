param(
    [string]$ItemDir = 'C:\Users\aziml\my_projects\JingZero\src\main\resources\assets\jing_zero\textures\item',
    [string]$RawPngDir = 'C:\Users\aziml\Downloads\raw_item_textures',
    [int]$TargetResolution = 1024,
    [int]$Workers = 12,
    [string[]]$FilterItems = @(),
    [switch]$IncludeDiffuseAndAoEdge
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
using System.Drawing.Drawing2D;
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

    private static bool IsToolWoodHandle(string lower, float u, float v, float h, float s, float val) {
        // Diagonal coordinates:
        // t = u + (1 - v) goes from 0.0 at bottom-left (0,1) to 2.0 at top-right (1,0)
        // d = u + v - 1.0 is perpendicular offset from the bottom-left -> top-right diagonal
        float t = u + (1.0f - v);
        float d = u + v - 1.0f;
        float absD = Math.Abs(d);
        // sTL goes from 0.0 at bottom-right (1,1) to 2.0 at top-left (0,0) for *_spear_in_hand
        float sTL = 2.0f - u - v;

        if (lower.EndsWith("_sword")) {
            return (t > 0.19f && t < 0.62f);
        }
        if (lower.EndsWith("_pickaxe")) {
            if (t >= 1.62f && absD < 0.10f) return true; // tiny top wood stub
            return !(t >= 1.32f || absD >= 0.11f);
        }
        if (lower.EndsWith("_axe")) {
            if (t >= 1.62f && absD < 0.10f) return true; // tiny top wood stub
            if (t <= 0.24f) return false; // metal butt cap
            return !(t >= 1.18f || d < -0.11f);
        }
        if (lower.EndsWith("_shovel")) {
            if (t < 0.22f && u < 0.14f && v > 0.84f) return true; // inner wood grip inside D-ring
            return (t > 0.36f && t < 1.08f);
        }
        if (lower.EndsWith("_hoe")) {
            if (t >= 1.62f && absD < 0.10f) return true; // tiny top wood stub
            return !(t >= 1.30f || d < -0.11f);
        }
        if (lower.EndsWith("_spear_in_hand")) {
            return (sTL > 0.22f && sTL < 1.38f);
        }
        if (lower.EndsWith("_spear")) {
            return (t < 0.90f);
        }
        return (h >= 12.0f && h <= 42.0f && s >= 0.35f && val >= 0.14f);
    }

    private static bool IsBucketLiquidOrContents(string lower, float u, float v, float h, float s, float val) {
        // Contents sit inside the top opening of the bucket
        if (v > 0.56f || u < 0.18f || u > 0.82f) return false;
        if (lower == "water_bucket") return (h >= 180.0f && h <= 250.0f && s >= 0.25f);
        if (lower == "lava_bucket")  return (h <= 62.0f && s >= 0.45f && val >= 0.35f);
        if (lower == "milk_bucket")  return (s < 0.15f && val >= 0.72f);
        if (lower == "powder_snow_bucket") return (s < 0.22f && val >= 0.65f);
        if (lower == "axolotl_bucket" || lower == "cod_bucket" || lower == "salmon_bucket" ||
            lower == "pufferfish_bucket" || lower == "tropical_fish_bucket" || lower == "tadpole_bucket") {
            return (s >= 0.20f);
        }
        return false;
    }

    private static void ClassifyPixel(
            string lower,
            float u, float v,
            float h, float s, float val,
            out byte metal, out byte smooth) {

        // Default SAFE fallback: matte dielectric (NO global neutral->chrome mirror rule!)
        metal = 0;
        smooth = 55;

        // 1. Exact high-priority special items
        if (lower == "golden_apple" || lower == "enchanted_golden_apple") {
            // Exclude small brown stem at top center
            if (v < 0.19f && u > 0.44f && u < 0.62f && s < 0.72f && val < 0.72f) {
                metal = 0; smooth = 55; return;
            }
            metal = 255; smooth = 245; return;
        }
        if (lower == "golden_carrot") {
            // Exclude dark olive/green leaves in top-right
            bool isGreenLeaf = (h > 58.0f && h <= 165.0f) ||
                               (u > 0.42f && v < 0.66f && (h > 48.0f || (h >= 28.0f && val < 0.50f && s < 0.88f)));
            if (isGreenLeaf) { metal = 0; smooth = 52; return; }
            metal = 255; smooth = 245; return;
        }
        if (lower == "glistering_melon_slice") {
            if (h >= 32.0f && h <= 65.0f && s >= 0.40f) { metal = 255; smooth = 235; return; }
            metal = 0; smooth = 55; return;
        }
        if (lower == "totem_of_undying") {
            // Emerald eyes
            if (h >= 120.0f && h <= 178.0f && s >= 0.42f) { metal = 0; smooth = 235; return; }
            metal = 255; smooth = 242; return;
        }
        if (lower == "brush") {
            float t = u + (1.0f - v);
            // Small copper band/ferrule across the middle diagonal
            if (t >= 0.66f && t <= 1.06f && (h <= 26.0f || h >= 338.0f) && s >= 0.45f) {
                metal = 255; smooth = 205; return;
            }
            metal = 0; smooth = 50; return;
        }
        if (lower == "blaze_rod" || lower == "blaze_powder") {
            metal = 160; smooth = 175; return;
        }
        if (lower == "breeze_rod") {
            metal = 0; smooth = 165; return;
        }
        if (lower == "mace") {
            float t = u + (1.0f - v);
            float absD = Math.Abs(u + v - 1.0f);
            if (t >= 1.15f || absD >= 0.11f) { metal = 255; smooth = 175; return; }
            metal = 0; smooth = 155; return;
        }
        if (lower == "wind_charge") {
            metal = 0; smooth = 85; return;
        }
        if (lower == "fire_charge") {
            metal = 0; smooth = 45; return;
        }
        if (lower == "magma_cream") {
            metal = 0; smooth = 95; return;
        }
        if (lower == "ender_pearl" || lower == "ender_eye") {
            metal = 0; smooth = 205; return;
        }
        if (lower == "firework_rocket") {
            metal = 0; smooth = 45; return;
        }
        if (lower == "dried_kelp" || lower == "kelp") {
            metal = 0; smooth = 45; return;
        }
        if (lower == "tropical_fish" || lower == "pufferfish" || lower == "cod" || lower == "salmon") {
            metal = 0; smooth = 70; return;
        }
        if (lower == "lapis_lazuli") {
            metal = 0; smooth = 140; return;
        }
        if (lower == "raw_iron") {
            // Subtle semi-metallic flecks only on neutral silver streaks
            if (s < 0.16f) { metal = 175; smooth = 108; return; }
            metal = 0; smooth = 72; return;
        }
        if (lower == "raw_gold") {
            metal = 230; smooth = 175; return;
        }
        if (lower == "raw_copper") {
            if (h >= 140.0f && h <= 185.0f && s >= 0.20f) { metal = 0; smooth = 65; return; } // patina rock
            metal = 220; smooth = 155; return;
        }
        if (lower == "flint") {
            metal = 0; smooth = 128; return;
        }
        if (lower == "slime_ball") {
            metal = 0; smooth = 135; return;
        }
        if (lower == "nautilus_shell") {
            metal = 0; smooth = 100; return;
        }
        if (lower == "shulker_shell") {
            metal = 0; smooth = 78; return;
        }
        if (lower == "popped_chorus_fruit" || lower == "chorus_fruit") {
            metal = 0; smooth = 55; return;
        }
        if (lower == "ink_sac") {
            metal = 0; smooth = 55; return;
        }
        if (lower == "glow_ink_sac") {
            metal = 0; smooth = 58; return;
        }
        if (lower == "sugar" || lower == "gunpowder" || lower == "bone_meal" || lower == "glowstone_dust") {
            metal = 0; smooth = 35; return;
        }
        if (lower == "ghast_tear") {
            metal = 0; smooth = 222; return;
        }
        if (lower == "snowball") {
            metal = 0; smooth = 35; return;
        }
        if (lower == "turtle_scute" || lower == "armadillo_scute" || lower == "wolf_armor" || lower == "turtle_helmet") {
            metal = 0; smooth = 68; return;
        }
        if (lower == "phantom_membrane") {
            metal = 0; smooth = 45; return;
        }
        if (lower == "redstone") {
            metal = 0; smooth = 50; return;
        }
        if (lower == "redstone_torch" || lower == "soul_torch") {
            if (v < 0.56f && (h <= 25.0f || h >= 320.0f || (h >= 165.0f && h <= 210.0f))) {
                metal = 0; smooth = 120; return;
            }
            metal = 0; smooth = 52; return;
        }
        if (lower == "repeater") {
            if ((h <= 15.0f || h >= 340.0f) && s >= 0.45f) { metal = 0; smooth = 90; return; }
            metal = 0; smooth = 55; return;
        }
        if (lower == "comparator") {
            if ((h <= 15.0f || h >= 340.0f) && s >= 0.45f) { metal = 0; smooth = 90; return; }
            if (v < 0.55f && s < 0.16f && val >= 0.72f) { metal = 0; smooth = 195; return; } // quartz pin
            metal = 0; smooth = 55; return;
        }
        if (lower == "trial_key") {
            metal = 255; smooth = 195; return;
        }
        if (lower == "ominous_trial_key") {
            if (h >= 145.0f && h <= 185.0f && s >= 0.32f) { metal = 0; smooth = 190; return; }
            metal = 255; smooth = 175; return;
        }

        // 2. Smithing Templates
        if (lower == "netherite_upgrade_smithing_template") {
            // Cyan diamond arrow inlay in center
            if (h >= 165.0f && h <= 215.0f && s >= 0.42f) { metal = 0; smooth = 248; return; }
            metal = 0; smooth = 52; return;
        }
        if (lower.EndsWith("_armor_trim_smithing_template")) {
            // Keep outer stone tablet strictly matte; give subtle gloss only to bright cyan inlay accents
            if (h >= 165.0f && h <= 210.0f && s >= 0.50f && val >= 0.55f) { metal = 0; smooth = 190; return; }
            metal = 0; smooth = 55; return;
        }

        // 3. Always-matte families (early return so nothing turns shiny)
        if (lower.EndsWith("_dye") || lower.EndsWith("_banner_pattern") ||
            lower.EndsWith("_egg") || lower == "egg" ||
            lower.EndsWith("_bundle") || lower.EndsWith("_bundle_open_back") || lower.EndsWith("_bundle_open_front") ||
            lower.EndsWith("_candle") || lower.EndsWith("_cushion") || lower.EndsWith("_harness") ||
            lower.EndsWith("_pottery_sherd") || lower.EndsWith("_boat") || lower.EndsWith("_chest_boat") ||
            lower.EndsWith("_raft") || lower.EndsWith("_sign") || lower.EndsWith("_hanging_sign") ||
            lower.EndsWith("_seeds") || lower.StartsWith("wooden_") || lower.StartsWith("stone_") ||
            lower.StartsWith("leather_") || lower.EndsWith("_stew") || lower.EndsWith("_soup") ||
            (lower.EndsWith("_door") && lower != "iron_door" && !lower.Contains("copper_door"))) {
            metal = 0; smooth = 45;
            if (lower.EndsWith("_dye")) smooth = 42;
            else if (lower.EndsWith("_banner_pattern")) smooth = 40;
            else if (lower.EndsWith("_egg") || lower == "egg") smooth = 55;
            return;
        }

        // 4. Minecarts
        if (lower == "minecart" || lower == "hopper_minecart") {
            metal = 255; smooth = 185; return;
        }
        if (lower == "chest_minecart") {
            if (v < 0.62f && u > 0.14f && u < 0.86f && h >= 14.0f && h <= 46.0f && s >= 0.28f) {
                metal = 0; smooth = 55; return; // wood chest
            }
            metal = 255; smooth = 185; return;
        }
        if (lower == "tnt_minecart") {
            if (v < 0.62f && u > 0.14f && u < 0.86f &&
                (((h <= 18.0f || h >= 335.0f) && s >= 0.36f) || (h >= 20.0f && h <= 48.0f && s >= 0.24f))) {
                metal = 0; smooth = 52; return; // TNT sticks & tan band
            }
            metal = 255; smooth = 185; return;
        }
        if (lower == "furnace_minecart") {
            if (v < 0.56f && u > 0.18f && u < 0.82f && s < 0.22f && val < 0.34f) {
                metal = 0; smooth = 58; return; // stone furnace top
            }
            metal = 255; smooth = 185; return;
        }
        if (lower == "command_block_minecart") {
            if (v < 0.58f && u > 0.18f && u < 0.82f && s >= 0.28f) {
                metal = 0; smooth = 62; return;
            }
            metal = 255; smooth = 185; return;
        }

        // 5. Netherite (UNIFORM brushed metal; wooden handles on tools matte)
        if (lower.StartsWith("netherite_")) {
            bool isTool = lower.EndsWith("_sword") || lower.EndsWith("_pickaxe") || lower.EndsWith("_axe") ||
                          lower.EndsWith("_shovel") || lower.EndsWith("_hoe") || lower.EndsWith("_spear") ||
                          lower.EndsWith("_spear_in_hand");
            if (isTool && IsToolWoodHandle(lower, u, v, h, s, val)) {
                metal = 0; smooth = 55; return;
            }
            metal = 255; smooth = 158; return;
        }

        // 6. Gold tools, armor, ingots, clocks, bell
        if (lower.StartsWith("golden_") || lower == "gold_ingot" || lower == "gold_nugget" || lower == "bell") {
            bool isTool = lower.EndsWith("_sword") || lower.EndsWith("_pickaxe") || lower.EndsWith("_axe") ||
                          lower.EndsWith("_shovel") || lower.EndsWith("_hoe") || lower.EndsWith("_spear") ||
                          lower.EndsWith("_spear_in_hand");
            if (isTool && IsToolWoodHandle(lower, u, v, h, s, val)) {
                metal = 0; smooth = 55; return;
            }
            metal = 255; smooth = 240; return;
        }
        if (lower.StartsWith("clock_")) {
            float dx = u - 0.5f, dy = v - 0.5f;
            if (dx * dx + dy * dy >= 0.105f || (h >= 24.0f && h <= 65.0f && s >= 0.35f)) {
                metal = 255; smooth = 235; return;
            }
            metal = 0; smooth = 210; return;
        }

        // 7. Diamond tools/armor/gem (dielectric crystal, wooden handles matte)
        if (lower == "diamond" || lower.StartsWith("diamond_")) {
            bool isTool = lower.EndsWith("_sword") || lower.EndsWith("_pickaxe") || lower.EndsWith("_axe") ||
                          lower.EndsWith("_shovel") || lower.EndsWith("_hoe") || lower.EndsWith("_spear") ||
                          lower.EndsWith("_spear_in_hand");
            if (isTool && IsToolWoodHandle(lower, u, v, h, s, val)) {
                metal = 0; smooth = 55; return;
            }
            metal = 0; smooth = 255; return;
        }

        // 8. Copper family (fresh copper metallic; weathered/oxidized patina matte; wood handles matte)
        if (lower.Contains("copper") && !lower.Contains("spawn_egg")) {
            bool isTool = lower.EndsWith("_sword") || lower.EndsWith("_pickaxe") || lower.EndsWith("_axe") ||
                          lower.EndsWith("_shovel") || lower.EndsWith("_hoe") || lower.EndsWith("_spear") ||
                          lower.EndsWith("_spear_in_hand");
            if (isTool && IsToolWoodHandle(lower, u, v, h, s, val)) {
                metal = 0; smooth = 55; return;
            }
            bool isPatina = (h >= 120.0f && h <= 190.0f && s >= 0.18f);
            if (isPatina || lower.StartsWith("oxidized_")) {
                metal = 0; smooth = 68; return;
            }
            if (lower.StartsWith("weathered_")) {
                metal = 120; smooth = 120; return;
            }
            if (lower.StartsWith("exposed_")) {
                metal = 210; smooth = 165; return;
            }
            metal = 255; smooth = 205; return;
        }

        // 9. Iron/Steel family (uniform metallic; wood handles & bucket contents excluded)
        if (lower.StartsWith("iron_") || lower.StartsWith("chainmail_") || lower == "chain" ||
            lower == "hopper" || lower == "cauldron" || lower == "shears" ||
            lower == "flint_and_steel" || lower == "spyglass" || lower == "spyglass_model" ||
            lower == "trident" || lower == "lantern" || lower == "soul_lantern") {
            bool isTool = lower.EndsWith("_sword") || lower.EndsWith("_pickaxe") || lower.EndsWith("_axe") ||
                          lower.EndsWith("_shovel") || lower.EndsWith("_hoe") || lower.EndsWith("_spear") ||
                          lower.EndsWith("_spear_in_hand");
            if (isTool && IsToolWoodHandle(lower, u, v, h, s, val)) {
                metal = 0; smooth = 55; return;
            }
            if (lower == "spyglass" || lower == "spyglass_model") {
                if (h >= 180.0f && h <= 220.0f && s >= 0.25f) { metal = 0; smooth = 235; return; }
                metal = 255; smooth = 215; return;
            }
            if (lower == "lantern" || lower == "soul_lantern") {
                if (s >= 0.32f && val >= 0.55f) { metal = 0; smooth = 160; return; } // glowing glass pane
            }
            metal = 255; smooth = (lower == "iron_door" || lower == "hopper") ? (byte)190 : (byte)215;
            return;
        }
        if (lower == "bucket" || lower.EndsWith("_bucket")) {
            if (IsBucketLiquidOrContents(lower, u, v, h, s, val)) {
                if (lower == "water_bucket") { metal = 0; smooth = 225; return; }
                metal = 0; smooth = 70; return;
            }
            metal = 255; smooth = 215; return;
        }
        if (lower.StartsWith("compass_") || lower.StartsWith("recovery_compass_")) {
            if (s >= 0.30f && (h <= 25.0f || h >= 335.0f || (h >= 165.0f && h <= 215.0f))) {
                metal = 0; smooth = 190; return; // needle
            }
            metal = 255; smooth = 210; return;
        }

        // 10. Gems & Crystals (smooth dielectric, NO metal)
        if (lower == "emerald" || lower == "amethyst_shard" || lower == "quartz" ||
            lower == "prismarine_crystals" || lower == "prismarine_shard" ||
            lower == "echo_shard" || lower == "heart_of_the_sea" || lower == "nether_star" ||
            lower == "end_crystal" || lower == "disc_fragment_5") {
            metal = 0; smooth = 235; return;
        }

        // 11. Glass / Bottles / Potions (smooth dielectric, NO metal)
        if (lower == "potion" || lower == "splash_potion" || lower == "lingering_potion" ||
            lower == "glass_bottle" || lower == "honey_bottle" || lower == "experience_bottle" ||
            lower == "dragon_breath" || lower == "ominous_bottle") {
            metal = 0; smooth = 225; return;
        }

        // 12. Music discs (semi-gloss vinyl, NO metal)
        if (lower.StartsWith("music_disc_")) {
            metal = 0; smooth = 195; return;
        }

        // Default: matte dielectric (55, 0)
        metal = 0;
        smooth = 55;
    }

    public static void ProcessRhgsbmFromRaw(
            string itemName,
            string rawDiffusePng,
            string srcRhgsbmPng,
            string dstRhgsbmPng,
            int targetRes) {
        string lower = itemName.ToLowerInvariant();
        using (var diffBmp = new Bitmap(rawDiffusePng))
        using (var rhgBmp = File.Exists(srcRhgsbmPng) ? new Bitmap(srcRhgsbmPng) : null)
        using (var diffWork = new Bitmap(targetRes, targetRes, PixelFormat.Format32bppArgb))
        using (var rhgWork = new Bitmap(targetRes, targetRes, PixelFormat.Format32bppArgb)) {
            using (var g1 = Graphics.FromImage(diffWork)) {
                g1.InterpolationMode = InterpolationMode.HighQualityBilinear;
                g1.PixelOffsetMode = PixelOffsetMode.Half;
                g1.DrawImage(diffBmp, 0, 0, targetRes, targetRes);
            }
            using (var g2 = Graphics.FromImage(rhgWork)) {
                if (rhgBmp != null) {
                    if (rhgBmp.Width == targetRes && rhgBmp.Height == targetRes)
                        g2.DrawImageUnscaled(rhgBmp, 0, 0);
                    else {
                        g2.InterpolationMode = InterpolationMode.HighQualityBilinear;
                        g2.DrawImage(rhgBmp, 0, 0, targetRes, targetRes);
                    }
                } else {
                    g2.Clear(Color.FromArgb(255, 128, 0, 0));
                }
            }

            var rect = new Rectangle(0, 0, targetRes, targetRes);
            var bdD = diffWork.LockBits(rect, ImageLockMode.ReadOnly, PixelFormat.Format32bppArgb);
            var bdR = rhgWork.LockBits(rect, ImageLockMode.ReadWrite, PixelFormat.Format32bppArgb);
            try {
                int stride = Math.Abs(bdD.Stride);
                int bytes = stride * targetRes;
                byte[] bufD = new byte[bytes];
                byte[] bufR = new byte[bytes];
                Marshal.Copy(bdD.Scan0, bufD, 0, bytes);
                Marshal.Copy(bdR.Scan0, bufR, 0, bytes);

                float invRes = 1.0f / Math.Max(1, targetRes - 1);
                for (int y = 0; y < targetRes; y++) {
                    float vf = y * invRes;
                    int row = y * stride;
                    for (int x = 0; x < targetRes; x++) {
                        int i = row + x * 4;
                        byte a = bufD[i + 3];
                        if (a < 128) {
                            bufR[i]     = 0;   // B: Metal
                            bufR[i + 1] = 0;   // G: Smooth
                            bufR[i + 2] = 128; // R: Height neutral
                            bufR[i + 3] = 255;
                            continue;
                        }
                        byte b = bufD[i], g = bufD[i + 1], r = bufD[i + 2];
                        float h, s, val;
                        RgbToHsv(r, g, b, out h, out s, out val);
                        float uf = x * invRes;
                        byte metal, smooth;
                        ClassifyPixel(lower, uf, vf, h, s, val, out metal, out smooth);

                        bufR[i]     = metal;
                        bufR[i + 1] = smooth;
                        // Preserve R (Height) from existing _rhgsbm.ktx2
                        bufR[i + 3] = 255;
                    }
                }
                Marshal.Copy(bufR, 0, bdR.Scan0, bytes);
            } finally {
                diffWork.UnlockBits(bdD);
                rhgWork.UnlockBits(bdR);
            }
            rhgWork.Save(dstRhgsbmPng, ImageFormat.Png);
        }
    }

    public static void ProcessDiffuseBinaryAlpha(string rawDiffusePng, string dstDiffusePng, int targetRes) {
        using (var diffBmp = new Bitmap(rawDiffusePng))
        using (var diffWork = new Bitmap(targetRes, targetRes, PixelFormat.Format32bppArgb)) {
            using (var g1 = Graphics.FromImage(diffWork)) {
                g1.InterpolationMode = InterpolationMode.HighQualityBilinear;
                g1.PixelOffsetMode = PixelOffsetMode.Half;
                g1.DrawImage(diffBmp, 0, 0, targetRes, targetRes);
            }
            var rect = new Rectangle(0, 0, targetRes, targetRes);
            var bdD = diffWork.LockBits(rect, ImageLockMode.ReadWrite, PixelFormat.Format32bppArgb);
            try {
                int bytes = Math.Abs(bdD.Stride) * targetRes;
                byte[] bufD = new byte[bytes];
                Marshal.Copy(bdD.Scan0, bufD, 0, bytes);
                for (int i = 0; i < bytes; i += 4) {
                    if (bufD[i + 3] < 128) {
                        bufD[i] = 0; bufD[i + 1] = 0; bufD[i + 2] = 0; bufD[i + 3] = 0;
                    } else {
                        bufD[i + 3] = 255;
                    }
                }
                Marshal.Copy(bufD, 0, bdD.Scan0, bytes);
            } finally {
                diffWork.UnlockBits(bdD);
            }
            diffWork.Save(dstDiffusePng, ImageFormat.Png);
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
                    byte gEdge = sBuf[i + 1];
                    byte rAo   = sBuf[i + 2];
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

Write-Host "Re-baking $($folders.Count) item folders (Workers=$Workers, IncludeDiffuseAndAoEdge=$IncludeDiffuseAndAoEdge)..."

$pool = [runspacefactory]::CreateRunspacePool(1, [Math]::Max(1, $Workers))
$pool.Open()

$scriptBlock = {
    param($folderPath, $folderName, $RawPngDir, $KtxExe, $ScratchRoot, $TargetResolution, $IncludeDiffuseAndAoEdge)
    $tid = [System.Threading.Thread]::CurrentThread.ManagedThreadId
    $wDir = Join-Path $ScratchRoot "w_$tid"
    New-Item -ItemType Directory -Path $wDir -Force | Out-Null

    $rawSourcePng = Join-Path $RawPngDir "${folderName}.png"
    $diffKtx = Join-Path $folderPath "${folderName}_diffuseOriginal.ktx2"
    $rhgKtx  = Join-Path $folderPath "${folderName}_rhgsbm.ktx2"
    $aoEdgeKtx = Join-Path $folderPath "${folderName}_ao_edge.ktx2"
    $aoKtx   = Join-Path $folderPath "${folderName}_ao.ktx2"
    $edgeKtx = Join-Path $folderPath "${folderName}_edge.ktx2"

    $uid = [guid]::NewGuid().ToString('N')
    $dstDiff = Join-Path $wDir "${uid}_diff_out.png"
    $rawRhg  = Join-Path $wDir "${uid}_rhg_raw.png"
    $dstRhg  = Join-Path $wDir "${uid}_rhg_out.png"
    $rawAe   = Join-Path $wDir "${uid}_ae_raw.png"
    $dstAo   = Join-Path $wDir "${uid}_ao_out.png"
    $dstEdge = Join-Path $wDir "${uid}_edge_out.png"

    try {
        if (-not (Test-Path -LiteralPath $rawSourcePng)) {
            return "SKIP_NO_RAW:$folderName"
        }

        if (Test-Path -LiteralPath $rhgKtx) {
            # Ensure existing KVD is sorted before extraction (fixes legacy error-7012)
            $tmpHeadKtx = Join-Path $wDir "${uid}_head_rhg.ktx2"
            Copy-Item -LiteralPath $rhgKtx -Destination $tmpHeadKtx -Force
            [JzItemRebaker]::PatchKvd($tmpHeadKtx, 'RHGSBM', 'VK_FORMAT_BC7_UNORM_BLOCK', 'LINEAR')
            & $KtxExe extract --level 0 $tmpHeadKtx $rawRhg 2>$null
            Remove-Item -LiteralPath $tmpHeadKtx -ErrorAction SilentlyContinue
            if (-not (Test-Path -LiteralPath $rawRhg)) {
                return "ERR_EXTRACT_RHG:$folderName"
            }
        }
        [JzItemRebaker]::ProcessRhgsbmFromRaw($folderName, $rawSourcePng, $rawRhg, $dstRhg, $TargetResolution)

        $tmpRhgKtx = Join-Path $wDir "${uid}_rhg.ktx2"
        & $KtxExe create --format R8G8B8A8_UNORM --assign-tf linear --width $TargetResolution --height $TargetResolution --generate-mipmap --encode uastc --uastc-quality 2 --uastc-rdo --uastc-rdo-l 1.0 --zstd 19 --threads 1 $dstRhg $tmpRhgKtx 2>$null
        if ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath $tmpRhgKtx)) {
            [JzItemRebaker]::PatchKvd($tmpRhgKtx, 'RHGSBM', 'VK_FORMAT_BC7_UNORM_BLOCK', 'LINEAR')
            Move-Item -LiteralPath $tmpRhgKtx -Destination $rhgKtx -Force
        } else {
            return "ERR_KTX_RHG:$folderName"
        }

        if ($IncludeDiffuseAndAoEdge) {
            [JzItemRebaker]::ProcessDiffuseBinaryAlpha($rawSourcePng, $dstDiff, $TargetResolution)
            $tmpDiffKtx = Join-Path $wDir "${uid}_diff.ktx2"
            & $KtxExe create --format R8G8B8A8_SRGB --assign-tf srgb --width $TargetResolution --height $TargetResolution --generate-mipmap --encode uastc --uastc-quality 2 --uastc-rdo --uastc-rdo-l 1.0 --zstd 19 --threads 1 $dstDiff $tmpDiffKtx 2>$null
            if ($LASTEXITCODE -eq 0 -and (Test-Path -LiteralPath $tmpDiffKtx)) {
                [JzItemRebaker]::PatchKvd($tmpDiffKtx, 'DIFFUSE', 'VK_FORMAT_BC7_SRGB_BLOCK', 'SRGB')
                Move-Item -LiteralPath $tmpDiffKtx -Destination $diffKtx -Force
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
                    # Note: _edge.ktx2 generation intentionally removed to save VRAM.
                    if (Test-Path -LiteralPath $aoKtx) {
                        Remove-Item -LiteralPath $aoEdgeKtx -Force
                    }
                }
            }
        }
        return "OK:$folderName"
    } catch {
        return "ERR:${folderName}:$($_.Exception.Message)"
    } finally {
        Remove-Item -LiteralPath $dstDiff,$rawRhg,$dstRhg,$rawAe,$dstAo,$dstEdge -ErrorAction SilentlyContinue
    }
}

$handles = New-Object 'System.Collections.Generic.List[hashtable]'
foreach ($f in $folders) {
    $ps = [powershell]::Create()
    $ps.RunspacePool = $pool
    [void]$ps.AddScript($scriptBlock).AddArgument($f.FullName).AddArgument($f.Name).AddArgument($RawPngDir).AddArgument($KtxExe).AddArgument($ScratchRoot).AddArgument($TargetResolution).AddArgument([bool]$IncludeDiffuseAndAoEdge)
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
