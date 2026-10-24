package net.chiretallyn.jing_zero.font;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.font.GlyphRenderTypes;
import net.minecraft.client.gui.font.glyphs.BakedGlyph;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.client.gui.screens.inventory.BookEditScreen;
import net.minecraft.client.gui.screens.inventory.BookViewScreen;
import net.minecraft.client.gui.screens.inventory.CommandBlockEditScreen;
import net.minecraft.client.gui.screens.inventory.JigsawBlockEditScreen;
import net.minecraft.client.gui.screens.inventory.SignEditScreen;
import net.minecraft.client.gui.screens.inventory.StructureBlockEditScreen;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Unified active font routing hook:
 * Directs all game typography to the master unified font definition (jing_zero:jz_main).
 * Master jz_main seamlessly combines:
 * - Modern crisp UI (League Spartan)
 * - Pixel / container world (Jacquard 12)
 * - Books and Signs (Comic Relief)
 * - Accents & Titles (Concert One, Jacques Francois Shadow, Wire One)
 * - Ancient Runes / Enchanting (Noto Sans Old Turkic)
 * - Zero-Tofu Emojis (Noto Emoji full weights)
 */
public class FontRouter {

    public enum FontContext {
        HUD,
        CONTAINER,
        MENU,
        BOOK_SIGN,
        ALT
    }

    public static final ResourceLocation DEFAULT_FONT = ResourceLocation.fromNamespaceAndPath("minecraft", "default");
    public static final ResourceLocation ALT_FONT = ResourceLocation.fromNamespaceAndPath("minecraft", "alt");

    // Unified master font definition (jz_main.json)
    public static final ResourceLocation JZ_MAIN = ResourceLocation.fromNamespaceAndPath("jing_zero", "jz_main");
    public static final ResourceLocation JING_MAIN = JZ_MAIN;

    // Backward-compatibility aliases all mapped to JZ_MAIN
    public static final ResourceLocation JING_IN_GAME = JZ_MAIN;
    public static final ResourceLocation JING_MENU = JZ_MAIN;
    public static final ResourceLocation JING_COMIC_RELIEF = JZ_MAIN;
    public static final ResourceLocation JING_ALT = JZ_MAIN;

    public static final ScopedValue<Boolean> SCOPED_IS_RENDERING_SIGN = ScopedValue.newInstance();
    public static final ScopedValue<Boolean> SCOPED_IS_RESOLVING_FALLBACK = ScopedValue.newInstance();
    public static final ScopedValue<FontContext> SCOPED_FONT_CONTEXT = ScopedValue.newInstance();

    public static final ThreadLocal<Boolean> IS_RENDERING_SIGN = ThreadLocal.withInitial(() -> false);

    public static boolean isRenderingSign() {
        return SCOPED_IS_RENDERING_SIGN.isBound() ? SCOPED_IS_RENDERING_SIGN.get() : IS_RENDERING_SIGN.get();
    }

    private static final ThreadLocal<Deque<FontContext>> CONTEXT_STACK = ThreadLocal.withInitial(ArrayDeque::new);

    public static void pushContext(FontContext context) {
        if (context != null) {
            CONTEXT_STACK.get().push(context);
        }
    }

    public static void popContext() {
        Deque<FontContext> stack = CONTEXT_STACK.get();
        if (!stack.isEmpty()) {
            stack.pop();
        }
    }

    public static FontContext getCurrentContext() {
        if (SCOPED_FONT_CONTEXT.isBound()) {
            return SCOPED_FONT_CONTEXT.get();
        }
        Deque<FontContext> stack = CONTEXT_STACK.get();
        return stack.isEmpty() ? null : stack.peek();
    }

    /**
     * Absolute Zero-Tofu BakedGlyph singleton:
     * Managed by BakedGlyphMixin and FontMixin to guarantee ZERO vertices and zero draw calls are emitted.
     * Prevents any missing, control, or unmapped Unicode character from EVER displaying as a tofu box.
     */
    public static final BakedGlyph EMPTY_BAKED_GLYPH = new BakedGlyph(
        GlyphRenderTypes.createForIntensityTexture(ResourceLocation.fromNamespaceAndPath("minecraft", "empty")),
        0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f
    );

    private static final ThreadLocal<Boolean> IS_RESOLVING_FALLBACK = ThreadLocal.withInitial(() -> false);

    public static boolean isResolvingFallback() {
        return SCOPED_IS_RESOLVING_FALLBACK.isBound() ? SCOPED_IS_RESOLVING_FALLBACK.get() : IS_RESOLVING_FALLBACK.get();
    }

    public static void setResolvingFallback(boolean val) {
        IS_RESOLVING_FALLBACK.set(val);
    }

    public static boolean isIgnorableOrControl(int ch) {
        return (ch < 0x20 && ch != '\n') ||
               (ch >= 0x7F && ch <= 0x9F) ||
               (ch >= 0x200B && ch <= 0x200F) ||
               (ch >= 0x2028 && ch <= 0x202E) ||
               (ch >= 0x2060 && ch <= 0x206F) ||
               ch == 0xFEFF ||
               ch == 0xA0;
    }

    public static ResourceLocation resolve(ResourceLocation id) {
        if (id == null) return JZ_MAIN;

        // Bypass redirection when resolving cross-font fallbacks
        if (isResolvingFallback()) {
            return id;
        }

        // Galactic alphabet / Enchanting -> unified jz_main (includes Noto Sans Old Turkic)
        if (id.equals(ALT_FONT)) {
            return JZ_MAIN;
        }

        // Default font routing -> unified jz_main
        if (id.equals(DEFAULT_FONT) || id.getNamespace().equals("jing_zero")) {
            return JZ_MAIN;
        }

        return id;
    }

    public static boolean isBookOrSignScreen(Screen screen) {
        if (screen == null) return false;
        if (screen instanceof BookViewScreen || screen instanceof BookEditScreen) return true;
        if (screen instanceof SignEditScreen) return true;
        String name = screen.getClass().getName();
        return name.contains("SignEdit") || name.contains("HangingSignEdit") || name.contains("Book");
    }

    public static boolean isInGameInteractionOrHud(Screen screen) {
        // In-game HUD (no screen open): hotbar, health, hunger, chat overlay, actionbar, etc.
        if (screen == null) {
            return true;
        }

        // In-game chat input
        if (screen instanceof ChatScreen) {
            return true;
        }

        // All in-game block and entity interaction menus (Player Inventory, Creative Inventory,
        // Chest, Furnace, Crafting Table, Villager Trade, Anvil, Beacon, Hopper, Dispenser, etc.)
        if (screen instanceof AbstractContainerScreen<?>) {
            return true;
        }

        // Technical / Operator interaction blocks (Command Block, Structure Block, Jigsaw Block)
        if (screen instanceof CommandBlockEditScreen ||
            screen instanceof StructureBlockEditScreen ||
            screen instanceof JigsawBlockEditScreen) {
            return true;
        }

        // Class name checks for modded inventories
        String name = screen.getClass().getName();
        return name.contains("Container") ||
               name.contains("Inventory") ||
               name.contains("Chest") ||
               name.contains("Furnace") ||
               name.contains("Crafting") ||
               name.contains("Merchant") ||
               name.contains("Anvil") ||
               name.contains("Beacon") ||
               name.contains("Hopper") ||
               name.contains("Dispenser");
    }
}
