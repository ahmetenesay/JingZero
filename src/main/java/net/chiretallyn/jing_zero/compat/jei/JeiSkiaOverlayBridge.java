package net.chiretallyn.jing_zero.compat.jei;

import net.chiretallyn.jing_zero.ui.Skia2DRenderer;
import net.minecraftforge.fml.ModList;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Zero-hard-dependency JEI compatibility bridge rendering JEI ingredient list, bookmark panel,
 * search bar, recipe category tabs, and slot highlights via JingZero's native {@link Skia2DRenderer}
 * using the authoritative {@link JeiSkiaThemePalette}.
 */
public final class JeiSkiaOverlayBridge {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-JeiSkia");
    private static final String JEI_MOD_ID = "jei";
    private static final JeiSkiaOverlayBridge INSTANCE = new JeiSkiaOverlayBridge();

    private volatile boolean availabilityChecked = false;
    private volatile boolean jeiPresent = false;
    private volatile boolean enabled = true;

    private JeiSkiaOverlayBridge() {
    }

    public static JeiSkiaOverlayBridge getInstance() {
        return INSTANCE;
    }

    public boolean isJeiLoaded() {
        if (!availabilityChecked) {
            synchronized (this) {
                if (!availabilityChecked) {
                    boolean found = false;
                    try {
                        ModList ml = ModList.get();
                        if (ml != null && ml.isLoaded(JEI_MOD_ID)) {
                            found = true;
                        }
                    } catch (Throwable ignored) {
                    }
                    if (!found) {
                        try {
                            Class.forName("mezz.jei.api.IModPlugin", false, JeiSkiaOverlayBridge.class.getClassLoader());
                            found = true;
                        } catch (Throwable ignored) {
                        }
                    }
                    jeiPresent = found;
                    availabilityChecked = true;
                    if (found) {
                        LOGGER.info("[JingZero-JeiSkia] JEI detected — Skia overlay theme bridge active.");
                    }
                }
            }
        }
        return jeiPresent;
    }

    public boolean isEnabled() {
        return enabled && isJeiLoaded();
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    /**
     * Renders a Skia-styled JEI panel background (ingredient list or bookmarks drawer).
     */
    public void renderPanelFrame(float x, float y, float width, float height, float cornerRadius) {
        if (width <= 0.0f || height <= 0.0f) {
            return;
        }
        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        skia.drawVectorCard(
                x, y, width, height, cornerRadius,
                JeiSkiaThemePalette.PANEL_BG,
                JeiSkiaThemePalette.PANEL_BG_GRADIENT_BOTTOM,
                JeiSkiaThemePalette.PANEL_BORDER,
                1.25f
        );
    }

    /**
     * Renders the JEI search bar in Skia vector style.
     */
    public void renderSearchBox(float x, float y, float width, float height, boolean focused) {
        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        float radius = Math.min(6.0f, height * 0.28f);
        skia.drawVectorRoundRect(x, y, width, height, radius, JeiSkiaThemePalette.SEARCH_BG);
        skia.drawVectorRoundRectOutline(
                x, y, width, height, radius,
                focused ? JeiSkiaThemePalette.SEARCH_BORDER_FOCUSED : JeiSkiaThemePalette.SEARCH_BORDER_IDLE,
                focused ? 1.6f : 1.0f
        );
    }

    /**
     * Renders a single JEI ingredient slot background and optional hover highlight.
     */
    public void renderIngredientSlot(float x, float y, float size, boolean hovered) {
        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        skia.drawVectorRoundRect(x, y, size, size, 3.0f,
                hovered ? JeiSkiaThemePalette.SLOT_HOVER_FILL : JeiSkiaThemePalette.SLOT_BG);
        skia.drawVectorRoundRectOutline(x, y, size, size, 3.0f,
                hovered ? JeiSkiaThemePalette.SLOT_HOVER_BORDER : JeiSkiaThemePalette.SLOT_BORDER,
                hovered ? 1.4f : 0.8f);
    }

    /**
     * Renders a JEI recipe category tab in Acacia Bark styling.
     */
    public void renderCategoryTab(float x, float y, float width, float height, boolean active) {
        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        skia.drawVectorRoundRect(x, y, width, height, 4.0f,
                active ? JeiSkiaThemePalette.TAB_ACTIVE_BG : JeiSkiaThemePalette.TAB_IDLE_BG);
        skia.drawVectorRoundRectOutline(x, y, width, height, 4.0f, JeiSkiaThemePalette.TAB_BORDER,
                active ? 1.4f : 0.9f);
    }

    /**
     * Renders a horizontal section divider inside JEI recipe views.
     */
    public void renderDivider(float x0, float y, float x1) {
        Skia2DRenderer.getInstance().drawVectorLine(x0, y, x1, y, JeiSkiaThemePalette.DIVIDER, 1.0f);
    }

    /**
     * Renders a vertical scrollbar track + thumb matching the Acacia Bark / Dark Diamond Blue theme.
     */
    public void renderScrollbar(float x, float y, float width, float height, float normalizedOffset, float thumbRatio) {
        Skia2DRenderer skia = Skia2DRenderer.getInstance();
        skia.drawVectorRoundRect(x, y, width, height, width * 0.5f, JeiSkiaThemePalette.SCROLL_TRACK);
        float clampedRatio = Math.max(0.12f, Math.min(1.0f, thumbRatio));
        float clampedOffset = Math.max(0.0f, Math.min(1.0f, normalizedOffset));
        float thumbH = height * clampedRatio;
        float thumbY = y + (height - thumbH) * clampedOffset;
        skia.drawVectorRoundRect(x, thumbY, width, thumbH, width * 0.5f, JeiSkiaThemePalette.SCROLL_THUMB);
    }
}
