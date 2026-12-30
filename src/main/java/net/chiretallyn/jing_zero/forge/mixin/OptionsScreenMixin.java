package net.chiretallyn.jing_zero.forge.mixin;

import net.chiretallyn.jing_zero.ui.JZLocale;
import net.chiretallyn.jing_zero.ui.physics.JZPhysicsSettingsScreen;
import net.chiretallyn.jing_zero.ui.security.JZSecuritySettingsScreen;
import net.chiretallyn.jing_zero.ui.work.JZWorkStrategySettingsScreen;
import net.minecraft.client.Options;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.OptionsScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.ArrayList;
import java.util.List;

/**
 * Rearranges Minecraft's {@link OptionsScreen} grid so Video Settings and Music &amp; Sounds sit
 * side by side, with matching-size "Work Strategy" ({@code tbbbind_2_5} vs Soft OS Focus) and
 * "Physics Settings" buttons placed directly underneath them side by side.
 */
@Mixin(value = OptionsScreen.class, remap = false)
public abstract class OptionsScreenMixin extends Screen {

    @Shadow(aliases = {"f_96236_"})
    private Options options;

    protected OptionsScreenMixin(Component title) {
        super(title);
    }

    private static void placePair(AbstractWidget left, AbstractWidget right, int leftX, int rightX, int y) {
        if (left != null) {
            left.setX(leftX);
            left.setY(y);
        }
        if (right != null) {
            right.setX(rightX);
            right.setY(y);
        }
    }

    private static int placePairIfAny(AbstractWidget left, AbstractWidget right, int leftX, int rightX, int y, int step) {
        if (left == null && right == null) {
            return y;
        }
        placePair(left, right, leftX, rightX, y);
        return y + step;
    }

    private static String extractTranslationKey(Component comp) {
        if (comp != null && comp.getContents() instanceof TranslatableContents tc) {
            return tc.getKey();
        }
        return null;
    }

    @Inject(method = {"init", "m_7856_"}, at = @At("TAIL"), require = 0)
    private void jingZero$layoutWorkStrategyAndPhysics(CallbackInfo ci) {
        AbstractWidget videoBtn = null;
        AbstractWidget soundBtn = null;
        AbstractWidget skinBtn = null;
        AbstractWidget controlsBtn = null;
        AbstractWidget langBtn = null;
        AbstractWidget chatBtn = null;
        AbstractWidget packBtn = null;
        AbstractWidget accessBtn = null;
        AbstractWidget telemetryBtn = null;
        AbstractWidget creditsBtn = null;
        AbstractWidget doneBtn = null;
        int minTopRowY = Integer.MAX_VALUE;
        int minMainGridY = Integer.MAX_VALUE;
        List<AbstractWidget> extraWidgets = new ArrayList<>();

        for (GuiEventListener child : this.children()) {
            if (!(child instanceof AbstractWidget w)) continue;
            String key = extractTranslationKey(w.getMessage());
            if ("options.fov".equals(key) || w.getWidth() < 140) {
                minTopRowY = Math.min(minTopRowY, w.getY());
                continue;
            }
            if (key == null) {
                if (w.getY() < 80) {
                    minTopRowY = Math.min(minTopRowY, w.getY());
                } else {
                    extraWidgets.add(w);
                }
                continue;
            }
            switch (key) {
                case "options.online" -> minTopRowY = Math.min(minTopRowY, w.getY());
                case "options.video" -> {
                    videoBtn = w;
                    minMainGridY = Math.min(minMainGridY, w.getY());
                }
                case "options.sounds" -> {
                    soundBtn = w;
                    minMainGridY = Math.min(minMainGridY, w.getY());
                }
                case "options.skinCustomisation" -> {
                    skinBtn = w;
                    minMainGridY = Math.min(minMainGridY, w.getY());
                }
                case "options.controls" -> controlsBtn = w;
                case "options.language" -> langBtn = w;
                case "options.chat", "options.chat.title" -> chatBtn = w;
                case "options.resourcepack" -> packBtn = w;
                case "options.accessibility", "options.accessibility.title" -> accessBtn = w;
                case "options.telemetry" -> telemetryBtn = w;
                case "options.credits_and_attribution" -> creditsBtn = w;
                case "gui.done" -> doneBtn = w;
                default -> {
                    if (w.getY() <= (minTopRowY == Integer.MAX_VALUE ? 64 : minTopRowY + 4)) {
                        minTopRowY = Math.min(minTopRowY, w.getY());
                    } else {
                        extraWidgets.add(w);
                    }
                }
            }
        }

        int btnW = (videoBtn != null) ? videoBtn.getWidth() : 150;
        int btnH = (videoBtn != null) ? videoBtn.getHeight() : 20;
        int leftX = this.width / 2 - btnW - 5;
        int rightX = this.width / 2 + 5;
        int topBase = (minTopRowY != Integer.MAX_VALUE) ? minTopRowY : (this.height / 6 - 12);
        int startY = (minMainGridY != Integer.MAX_VALUE) ? Math.max(topBase + 34, minMainGridY - 12) : (topBase + 36);
        int rowStep = (this.height < 280) ? 21 : 23;

        int curY = startY;
        // Row 1: Video Settings | Music & Sounds side by side
        placePair(videoBtn, soundBtn, leftX, rightX, curY);
        curY += rowStep;

        // Row 2: Work Strategy | Physics Settings side by side (directly under Video & Sounds)
        Button workStrategyBtn = Button.builder(
                        Component.literal(JZLocale.tr("jz.options.work_strategy")),
                        b -> {
                            if (this.minecraft != null) {
                                this.minecraft.setScreen(new JZWorkStrategySettingsScreen(this, this.options));
                            }
                        })
                .bounds(leftX, curY, btnW, btnH)
                .build();
        Button physicsBtn = Button.builder(
                        Component.literal(JZLocale.tr("jz.options.physics")),
                        b -> {
                            if (this.minecraft != null) {
                                this.minecraft.setScreen(new JZPhysicsSettingsScreen(this, this.options));
                            }
                        })
                .bounds(rightX, curY, btnW, btnH)
                .build();
        this.addRenderableWidget(workStrategyBtn);
        this.addRenderableWidget(physicsBtn);
        curY += rowStep;

        // Subsequent rows
        curY = placePairIfAny(skinBtn, controlsBtn, leftX, rightX, curY, rowStep);
        curY = placePairIfAny(langBtn, chatBtn, leftX, rightX, curY, rowStep);
        curY = placePairIfAny(packBtn, accessBtn, leftX, rightX, curY, rowStep);
        curY = placePairIfAny(telemetryBtn, creditsBtn, leftX, rightX, curY, rowStep);

        Button securityBtn = Button.builder(
                        Component.literal(JZLocale.tr("jz.options.security")),
                        b -> {
                            if (this.minecraft != null) {
                                this.minecraft.setScreen(new JZSecuritySettingsScreen(this, this.options));
                            }
                        })
                .bounds(leftX, curY, btnW, btnH)
                .build();
        this.addRenderableWidget(securityBtn);
        extraWidgets.add(0, securityBtn);

        for (int i = 0; i < extraWidgets.size(); i += 2) {
            AbstractWidget l = extraWidgets.get(i);
            AbstractWidget r = (i + 1 < extraWidgets.size()) ? extraWidgets.get(i + 1) : null;
            if (l != null && r == null) {
                // Center single bottom-row Security button cleanly above Done
                l.setX(this.width / 2 - l.getWidth() / 2);
                l.setY(curY);
                curY += rowStep;
            } else {
                curY = placePairIfAny(l, r, leftX, rightX, curY, rowStep);
            }
        }

        if (doneBtn != null) {
            doneBtn.setX(this.width / 2 - doneBtn.getWidth() / 2);
            doneBtn.setY(Math.min(this.height - 26, curY + 4));
        }
    }
}
