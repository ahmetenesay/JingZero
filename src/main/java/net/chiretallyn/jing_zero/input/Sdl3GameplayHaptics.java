package net.chiretallyn.jing_zero.input;

import net.chiretallyn.jing_zero.input.JZInputConfig.HapticEvent;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.BowItem;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.TridentItem;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.player.AttackEntityEvent;
import net.minecraftforge.event.level.ExplosionEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;

/**
 * <h1>Sdl3GameplayHaptics</h1>
 * Dispatches stereo motor rumble and impulse trigger haptics across gameplay events when SDL3 Input API is selected.
 * Includes raycast-assisted spatial directional panning so damage and explosions shake the grip/trigger facing the threat.
 */
@Mod.EventBusSubscriber(modid = "jing_zero", bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class Sdl3GameplayHaptics {

    private static int prevHurtTime = 0;
    private static float prevHealth = -1.0f;
    private static float prevFallDistance = 0.0f;
    private static boolean prevOnGround = true;
    private static boolean prevFallFlying = false;
    private static boolean prevUsingDrawWeapon = false;
    private static int bowUseTicks = 0;
    private static boolean prevBlocking = false;
    private static boolean prevShieldCooldown = false;
    private static int miningPulseCooldown = 0;
    private static boolean prevWasMining = false;

    private Sdl3GameplayHaptics() {
    }

    private static SpatialCue computeSpatialCue(Level level, LocalPlayer player, Vec3 threatPos) {
        if (threatPos == null || !JZInputConfig.getInstance().directionalHapticsEnabled) {
            return SpatialCue.NONE;
        }
        Vec3 eye = player.getEyePosition();
        Vec3 toThreat = threatPos.subtract(eye);
        double horizSq = toThreat.x * toThreat.x + toThreat.z * toThreat.z;
        if (horizSq < 1e-4) {
            return new SpatialCue(0.0f, 1.0f);
        }

        double invHoriz = 1.0 / Math.sqrt(horizSq);
        double dx = toThreat.x * invHoriz;
        double dz = toThreat.z * invHoriz;

        // Minecraft yaw=0 faces +Z (South); right vector = (-cos(yaw), 0, -sin(yaw))
        double yawRad = Math.toRadians(player.getYRot());
        double rx = -Math.cos(yawRad);
        double rz = -Math.sin(yawRad);
        float sideDot = (float) Math.max(-1.0, Math.min(1.0, dx * rx + dz * rz));

        // Raycast occlusion check: solid wall between player eye and threat softens impact slightly
        float occlusionGain = 1.0f;
        try {
            HitResult clip = level.clip(new ClipContext(
                    eye,
                    threatPos,
                    ClipContext.Block.COLLIDER,
                    ClipContext.Fluid.NONE,
                    player
            ));
            if (clip.getType() == HitResult.Type.BLOCK) {
                occlusionGain = 0.65f;
            }
        } catch (Throwable ignored) {
        }
        return new SpatialCue(sideDot, occlusionGain);
    }

    private static Vec3 estimateDamageSourcePosition(Level level, LocalPlayer player) {
        DamageSource src = player.getLastDamageSource();
        if (src != null) {
            Vec3 pos = src.getSourcePosition();
            if (pos != null) {
                return pos;
            }
            if (src.getDirectEntity() != null) {
                return src.getDirectEntity().getEyePosition();
            }
            if (src.getEntity() != null) {
                return src.getEntity().getEyePosition();
            }
        }
        // Fallback: raycast line-of-sight scan for nearest hostile mob or projectile within 12 blocks
        Vec3 eye = player.getEyePosition();
        AABB box = player.getBoundingBox().inflate(12.0);
        List<Entity> candidates = level.getEntities(player, box,
                e -> e != player && e.isAlive() && (e instanceof Enemy || e instanceof Projectile));
        Vec3 bestPos = null;
        double bestScore = Double.MAX_VALUE;
        for (Entity e : candidates) {
            Vec3 target = e.getEyePosition();
            double dSq = target.distanceToSqr(eye);
            if (dSq >= bestScore) {
                continue;
            }
            HitResult hit = level.clip(new ClipContext(
                    eye, target, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
            double penalty = (hit.getType() == HitResult.Type.BLOCK) ? 64.0 : 0.0;
            if (dSq + penalty < bestScore) {
                bestScore = dSq + penalty;
                bestPos = target;
            }
        }
        return bestPos;
    }

    @SubscribeEvent
    public static void onAttackEntity(AttackEntityEvent event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || event.getEntity() != mc.player) {
            return;
        }
        if (mc.level == null || !mc.level.isClientSide()) {
            return;
        }
        float chargeScale = Math.max(0.55f, Math.min(1.25f, mc.player.getAttackStrengthScale(0.5f) * 1.1f));
        GlfwGamepadManager.getInstance().triggerHapticEvent(HapticEvent.MELEE_HIT, chargeScale, 90);
    }

    @SubscribeEvent
    public static void onExplosionDetonate(ExplosionEvent.Detonate event) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null || !mc.level.isClientSide()) {
            return;
        }
        Vec3 boomPos = event.getExplosion().getPosition();
        double distSq = mc.player.position().distanceToSqr(boomPos);
        if (distSq > 32.0 * 32.0) {
            return;
        }
        double dist = Math.sqrt(distSq);
        float falloff = (float) Math.max(0.20, Math.min(1.30, 1.30 - (dist / 28.0)));
        SpatialCue cue = computeSpatialCue(mc.level, mc.player, boomPos);
        int duration = Math.round(140 + falloff * 140);
        GlfwGamepadManager.getInstance().triggerHapticEventWithPan(
                HapticEvent.EXPLOSION, falloff * cue.occlusionGain(), cue.pan(), duration);
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent event) {
        if (event.phase != TickEvent.Phase.END) {
            return;
        }
        Sdl3HapticBackend.getInstance().tickStopWatchdog();
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || mc.player == null || mc.level == null || mc.isPaused()) {
            Sdl3HapticBackend.getInstance().stopAllRumble();
            resetTracking();
            return;
        }
        LocalPlayer player = mc.player;
        GlfwGamepadManager gp = GlfwGamepadManager.getInstance();
        // In AUTO mode, any live keyboard/mouse action immediately hands control off the gamepad and silences motors
        if (JZInputConfig.getInstance().inputDeviceMode == JZInputConfig.InputDeviceMode.AUTO
                && !gp.isGamepadHoldingMovementOrCombat()
                && (mc.mouseHandler.isLeftPressed() || mc.mouseHandler.isRightPressed()
                || mc.options.keyUp.isDown() || mc.options.keyDown.isDown()
                || mc.options.keyLeft.isDown() || mc.options.keyRight.isDown()
                || mc.options.keyJump.isDown())) {
            gp.notifyKeyboardMouseActivity();
        }
        if (!JZInputConfig.getInstance().isRumbleEffectiveEnabled()
                || !gp.isGamepadDrivingInput()
                || !gp.isHapticsSupported()) {
            Sdl3HapticBackend.getInstance().stopAllRumble();
            captureBaseline(player);
            return;
        }

        // 1. Damage taken edge detection (with raycast spatial direction!)
        int hurtTime = player.hurtTime;
        float health = player.getHealth();
        if (hurtTime > prevHurtTime || (prevHealth > 0.0f && health < prevHealth - 0.1f)) {
            float dmg = (prevHealth > 0.0f && health < prevHealth) ? (prevHealth - health) : 4.0f;
            float scale = Math.max(0.55f, Math.min(1.35f, dmg / 6.0f + (prevFallFlying ? 0.35f : 0.0f)));
            int dur = prevFallFlying ? 220 : Math.min(240, 130 + (int) (dmg * 12));
            Vec3 threatPos = estimateDamageSourcePosition(mc.level, player);
            SpatialCue cue = computeSpatialCue(mc.level, player, threatPos);
            gp.triggerHapticEventWithPan(HapticEvent.DAMAGE_TAKEN, scale * cue.occlusionGain(), cue.pan(), dur);
        }

        // 2. Shield raise / parry / disable (raycast-directed on block!)
        boolean blocking = player.isBlocking();
        boolean shieldCooldown = player.getCooldowns().isOnCooldown(Items.SHIELD);
        if (shieldCooldown && !prevShieldCooldown) {
            Vec3 threatPos = estimateDamageSourcePosition(mc.level, player);
            SpatialCue cue = computeSpatialCue(mc.level, player, threatPos);
            gp.triggerHapticEventWithPan(HapticEvent.SHIELD_BLOCK, 1.30f * cue.occlusionGain(), cue.pan(), 165);
        } else if (blocking && !prevBlocking) {
            gp.triggerHapticEvent(HapticEvent.SHIELD_BLOCK, 0.35f, 40);
        } else if (blocking && hurtTime > 0 && prevHurtTime == 0) {
            Vec3 threatPos = estimateDamageSourcePosition(mc.level, player);
            SpatialCue cue = computeSpatialCue(mc.level, player, threatPos);
            gp.triggerHapticEventWithPan(HapticEvent.SHIELD_BLOCK, cue.occlusionGain(), cue.pan(), 120);
        }

        // 3. Bow / Crossbow / Trident tension and release
        ItemStack useItem = player.isUsingItem() ? player.getUseItem() : ItemStack.EMPTY;
        boolean usingDraw = !useItem.isEmpty() && (useItem.getItem() instanceof BowItem
                || useItem.getItem() instanceof CrossbowItem
                || useItem.getItem() instanceof TridentItem);
        if (usingDraw) {
            bowUseTicks++;
            if (bowUseTicks % 6 == 3) {
                float tension = Math.min(0.65f, 0.18f + (bowUseTicks / 25.0f) * 0.45f);
                gp.triggerHapticEvent(HapticEvent.BOW_CROSSBOW, tension, 32);
            }
        } else if (prevUsingDrawWeapon) {
            if (bowUseTicks >= 4) {
                float releaseScale = Math.min(1.20f, 0.50f + (bowUseTicks / 20.0f) * 0.70f);
                gp.triggerHapticEvent(HapticEvent.BOW_CROSSBOW, releaseScale, 85);
            }
            bowUseTicks = 0;
        } else {
            bowUseTicks = 0;
        }

        // 4. Hard landing / fall / elytra impact (uses user's exact configured balance, e.g. 0.00 = 100% L+R!)
        boolean onGround = player.onGround();
        boolean fallFlying = player.isFallFlying();
        if (!prevOnGround && onGround && prevFallDistance >= 3.2f) {
            float impact = Math.max(0.35f, Math.min(1.35f, (prevFallDistance - 2.2f) / 9.5f));
            gp.triggerHapticEvent(HapticEvent.FALL_ELYTRA, impact, (int) (95 + impact * 100));
        } else if (prevFallFlying && !fallFlying && prevFallDistance >= 1.5f) {
            gp.triggerHapticEvent(HapticEvent.FALL_ELYTRA, 0.75f, 115);
        }

        // 5. Block mining cadence (uses user's exact configured amount + L/R balance!)
        boolean isMining = mc.gameMode != null
                && mc.options.keyAttack.isDown()
                && mc.hitResult != null
                && mc.hitResult.getType() == HitResult.Type.BLOCK
                && player.swinging;
        if (miningPulseCooldown > 0) {
            miningPulseCooldown--;
        }
        if (isMining && miningPulseCooldown == 0) {
            gp.triggerHapticEvent(HapticEvent.MINING_BREAK, 0.48f, 38);
            miningPulseCooldown = 4;
        } else if (prevWasMining && !isMining && !mc.options.keyAttack.isDown()) {
            gp.triggerHapticEvent(HapticEvent.MINING_BREAK, 0.65f, 52);
        }

        prevHurtTime = hurtTime;
        prevHealth = health;
        prevFallDistance = onGround ? 0.0f : Math.max(prevFallDistance, player.fallDistance);
        prevOnGround = onGround;
        prevFallFlying = fallFlying;
        prevUsingDrawWeapon = usingDraw;
        prevBlocking = blocking;
        prevShieldCooldown = shieldCooldown;
        prevWasMining = isMining;
    }

    private static void captureBaseline(LocalPlayer player) {
        prevHurtTime = player.hurtTime;
        prevHealth = player.getHealth();
        prevFallDistance = player.fallDistance;
        prevOnGround = player.onGround();
        prevFallFlying = player.isFallFlying();
        prevUsingDrawWeapon = false;
        bowUseTicks = 0;
        prevBlocking = player.isBlocking();
        prevShieldCooldown = player.getCooldowns().isOnCooldown(Items.SHIELD);
        miningPulseCooldown = 0;
        prevWasMining = false;
    }

    private static void resetTracking() {
        prevHurtTime = 0;
        prevHealth = -1.0f;
        prevFallDistance = 0.0f;
        prevOnGround = true;
        prevFallFlying = false;
        prevUsingDrawWeapon = false;
        bowUseTicks = 0;
        prevBlocking = false;
        prevShieldCooldown = false;
        miningPulseCooldown = 0;
        prevWasMining = false;
    }

    /**
     * Computes horizontal stereo motor pan ({@code -1.0 = Left}, {@code 0.0 = Center}, {@code +1.0 = Right})
     * and raycast line-of-sight occlusion attenuation relative to the player's facing yaw.
     */
    private record SpatialCue(float pan, float occlusionGain) {
        static final SpatialCue NONE = new SpatialCue(Float.NaN, 1.0f);
    }
}
