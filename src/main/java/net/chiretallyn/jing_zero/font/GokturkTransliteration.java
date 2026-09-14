package net.chiretallyn.jing_zero.font;

import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.Style;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * Transliterates Latin text into authentic Orkhon (Göktürk) runic script (U+10C00 - U+10C48)
 * for the enchantment table and ancient runic inscription displays.
 */
public class GokturkTransliteration {

    public static String transliterate(String input) {
        if (input == null || input.isEmpty()) return input;

        StringBuilder sb = new StringBuilder(input.length() * 2);
        for (int i = 0; i < input.length(); i++) {
            char c = input.charAt(i);
            char lower = Character.toLowerCase(c);

            int runeCodePoint = mapToRune(lower);
            if (runeCodePoint > 0) {
                sb.appendCodePoint(runeCodePoint);
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static int mapToRune(char c) {
        return switch (c) {
            case 'a', 'e' -> 0x10C00; // 𐰀 (A/E)
            case 'b'      -> 0x10C09; // 𐰉 (B1)
            case 'c', 'j' -> 0x10C1A; // 𐰲 (Ç)
            case 'd'      -> 0x10C11; // 𐰑 (D1)
            case 'f'      -> 0x10C2F; // 𐰯 (P)
            case 'g'      -> 0x10C0F; // 𐰏 (G2)
            case 'h'      -> 0x10C17; // 𐰴 (Q/H)
            case 'i'      -> 0x10C03; // 𐰃 (I)
            case 'k'      -> 0x10C1C; // 𐰚 (K2)
            case 'l'      -> 0x10C20; // 𐰠 (L2)
            case 'm'      -> 0x10C25; // 𐰢 (M)
            case 'n'      -> 0x10C28; // 𐰤 (N2)
            case 'o', 'u' -> 0x10C01; // 𐰆 (O/U)
            case 'p'      -> 0x10C2F; // 𐰯 (P)
            case 'q'      -> 0x10C17; // 𐰴 (Q)
            case 'r'      -> 0x10C2C; // 𐰼 (R2)
            case 's'      -> 0x10C3E; // 𐰾 (S2)
            case 't'      -> 0x10C36; // 𐱅 (T2)
            case 'v', 'w' -> 0x10C09; // 𐰉 (B)
            case 'x'      -> 0x10C0B; // 𐰋 (B2)
            case 'y'      -> 0x10C22; // 𐰖 (Y1)
            case 'z'      -> 0x10C14; // 𐰔 (Z)
            default       -> -1;
        };
    }

    public static FormattedText transliterateFormatted(FormattedText text) {
        if (text == null) return null;

        List<FormattedText> parts = new ArrayList<>();
        text.visit((style, content) -> {
            parts.add(FormattedText.of(transliterate(content), style));
            return Optional.empty();
        }, Style.EMPTY);

        if (parts.isEmpty()) return text;
        if (parts.size() == 1) return parts.get(0);
        return FormattedText.composite(parts);
    }
}
