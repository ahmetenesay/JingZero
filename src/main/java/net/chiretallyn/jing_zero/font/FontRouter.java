package net.chiretallyn.jing_zero.font;

import com.mojang.blaze3d.vertex.VertexConsumer;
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
import org.joml.Matrix4f;

import java.util.ArrayDeque;
import java.util.Deque;

/**
 * Context-aware dynamic active font routing hook:
 * - HUD (in-game HUD, chat overlay, hotbar) -> Jacquard 12 (jing_zero:in_game)
 * - Containers (inventories, chests, crafting, furnace, anvil, etc.) -> Jacquard 12 (jing_zero:in_game)
 * - Books and Signs (SignEditScreen, BookViewScreen, BookEditScreen, and in-world SignRenderer) -> Comic Relief (jing_zero:comic_relief)
 * - Menus (options, pause, settings, video/controls, mod menus, title screen) -> League Spartan (jing_zero:menu)
 * - Galactic Alphabet / Enchanting -> Gokturk / Orkhon runic script (jing_zero:alt)
 * - Emojis -> Noto Emoji Bold fallback embedded across all font definitions
 */
public class FontRouter {

    public enum FontContext {
        HUD,
        CONTAINER,
        MENU,
        BOOK_SIGN,
        ALT
    }

    public static final ResourceLocation DEFAULT_FONT = new ResourceLocation("minecraft", "default");
    public static final ResourceLocation ALT_FONT = new ResourceLocation("minecraft", "alt");

    public static final ResourceLocation JING_IN_GAME = new ResourceLocation("jing_zero", "in_game");
    public static final ResourceLocation JING_MENU = new ResourceLocation("jing_zero", "menu");
    public static final ResourceLocation JING_COMIC_RELIEF = new ResourceLocation("jing_zero", "comic_relief");
    public static final ResourceLocation JING_ALT = new ResourceLocation("jing_zero", "alt");

    public static final ThreadLocal<Boolean> IS_RENDERING_SIGN = ThreadLocal.withInitial(() -> false);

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
        Deque<FontContext> stack = CONTEXT_STACK.get();
        return stack.isEmpty() ? null : stack.peek();
    }

    /**
     * Absolute Zero-Tofu BakedGlyph singleton:
     * Overrides render() to guarantee ZERO vertices and zero draw calls are emitted.
     * Prevents any missing, control, or unmapped Unicode character from EVER displaying as a tofu box.
     */
    public static final BakedGlyph EMPTY_BAKED_GLYPH = new BakedGlyph(
        GlyphRenderTypes.createForIntensityTexture(new ResourceLocation("minecraft", "empty")),
        0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f
    ) {
        @Override
        public void render(boolean italic, float x, float y, Matrix4f pose, VertexConsumer consumer, float r, float g, float b, float a, int light) {
            // Absolute zero rendering: zero draw calls, guaranteeing 100% immunity against tofu boxes.
        }
    };

    private static final ThreadLocal<Boolean> IS_RESOLVING_FALLBACK = ThreadLocal.withInitial(() -> false);

    public static boolean isResolvingFallback() {
        return IS_RESOLVING_FALLBACK.get();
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
        if (id == null) return DEFAULT_FONT;

        // Bypass redirection when resolving cross-font fallbacks
        if (isResolvingFallback()) {
            return id;
        }

        // Galactic alphabet / Enchanting -> Gokturk (Noto Sans Old Turkic)
        if (id.equals(ALT_FONT)) {
            return JING_ALT;
        }

        // Default font routing
        if (id.equals(DEFAULT_FONT)) {
            // 1. In-world sign rendering (SignRenderer & HangingSignRenderer)
            if (IS_RENDERING_SIGN.get()) {
                return JING_COMIC_RELIEF;
            }

            // 2. Explicit render context stack (HUD, MENU, CONTAINER, BOOK_SIGN)
            FontContext ctx = getCurrentContext();
            if (ctx != null) {
                switch (ctx) {
                    case HUD, CONTAINER -> {
                        return JING_IN_GAME;
                    }
                    case BOOK_SIGN -> {
                        return JING_COMIC_RELIEF;
                    }
                    case MENU -> {
                        return JING_MENU;
                    }
                    case ALT -> {
                        return JING_ALT;
                    }
                }
            }

            // Fallback screen inspection if not inside an explicit mixin render block
            Minecraft mc = Minecraft.getInstance();
            if (mc == null) return JING_IN_GAME;

            Screen currentScreen = mc.screen;

            // Books & Sign editing screens -> Comic Relief
            if (isBookOrSignScreen(currentScreen)) {
                return JING_COMIC_RELIEF;
            }

            // In-Game interaction menus & HUD (inventories, containers, chat, hotbar) -> Jacquard 12
            if (isInGameInteractionOrHud(currentScreen)) {
                return JING_IN_GAME;
            }

            // All settings, options, pause, audio/video/controls, mod menus, and main menu -> League Spartan
            return JING_MENU;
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
