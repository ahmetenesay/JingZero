package net.chiretallyn.jing_zero.physics;

import net.minecraft.world.level.Level;

/**
 * <h1>WindFieldSystem</h1>
 * Unified deterministic CPU &amp; GPU aerodynamic wind field shared across:
 * <ul>
 *   <li><b>GPU Foliage Meshlet Shader ({@code 08_terrain_meshlet_mesh.mesh}):</b> leaves, grass, ferns,
 *       flowers, vines, saplings, and crops swaying with identical direction, phase, and weather gusts.</li>
 *   <li><b>BEPUphysics v2 Cloth Simulation:</b> {@link BepuBannerCloth} (high surface area &rarr; dramatic billowing)
 *       and {@link BepuCapeCloth} (player sprint/jump airflow + wind gusts).</li>
 *   <li><b>BEPUphysics v2 Leash Simulation ({@link BepuLeashChain}):</b> low projected rope surface area
 *       ({@code ~0.025 m^2/node}) so leashes barely move in light breeze and sway realistically in storms.</li>
 * </ul>
 * <p>
 * Both CPU and GPU evaluate the exact same analytical multi-octave gust field using the shared monotonic
 * clock ({@link #getShaderTimeSec()}) and weather wind multiplier ({@link #getWeatherWindStrength()}).
 */
public final class WindFieldSystem {

    /**
     * Air density at sea level (kg / m^3).
     */
    public static final float AIR_DENSITY = 1.225f;

    private static final WindFieldSystem INSTANCE = new WindFieldSystem();
    private static final long EPOCH_NANOS = System.nanoTime();

    private volatile float windDirX = 0.8660254f; // ~30 deg NE default
    private volatile float windDirZ = 0.5000000f;
    private volatile float weatherWindStrength = 1.0f; // 1.0 = clear breeze, 2.2 = rain, 3.6 = thunder
    private volatile float rainLevel = 0.0f;
    private volatile float thunderLevel = 0.0f;

    private WindFieldSystem() {
    }

    public static WindFieldSystem getInstance() {
        return INSTANCE;
    }

    /**
     * Monotonic wrapped time in seconds synchronized between GPU {@code Tier3SceneUBO.camPosTime.w}
     * and CPU BEPU physics integrators.
     */
    public float getShaderTimeSec() {
        return (float) (((System.nanoTime() - EPOCH_NANOS) * 1e-9) % 10000.0);
    }

    /**
     * Updates global wind direction drift and weather intensity from the active Minecraft {@link Level}.
     */
    public void updateFromLevel(Level level) {
        float t = getShaderTimeSec();
        // Slow natural wind heading drift (~0.015 rad/s)
        double heading = 0.52 + 0.35 * Math.sin(t * 0.015) + 0.15 * Math.cos(t * 0.0073);
        this.windDirX = (float) Math.cos(heading);
        this.windDirZ = (float) Math.sin(heading);

        float rain = 0.0f;
        float thunder = 0.0f;
        if (level != null) {
            try {
                rain = Math.max(0.0f, Math.min(1.0f, level.getRainLevel(1.0f)));
                thunder = Math.max(0.0f, Math.min(1.0f, level.getThunderLevel(1.0f)));
            } catch (Throwable ignored) {
            }
        }
        this.rainLevel = rain;
        this.thunderLevel = thunder;
        this.weatherWindStrength = 1.0f + 1.25f * rain + 1.45f * thunder;
    }

    public float getWindDirX() {
        return windDirX;
    }

    public float getWindDirZ() {
        return windDirZ;
    }

    public float getWeatherWindStrength() {
        return weatherWindStrength;
    }

    public float getRainLevel() {
        return rainLevel;
    }

    public float getThunderLevel() {
        return thunderLevel;
    }

    /**
     * Evaluates the exact 3D wind velocity vector (m/s) at world position {@code (wx, wy, wz)}
     * matching the analytical wave function inside {@code 08_terrain_meshlet_mesh.mesh}.
     */
    public void sampleWindVelocity(double wx, double wy, double wz, float timeSec, float[] outVel3) {
        float dx = windDirX;
        float dz = windDirZ;
        float strength = weatherWindStrength;

        // Primary traveling gust wave along wind axis
        float proj = (float) (wx * dx + wz * dz);
        float cross = (float) (-wx * dz + wz * dx);
        float gustPrimary = 0.65f + 0.35f * (float) Math.sin(timeSec * 1.15 - proj * 0.11 + wy * 0.04);
        float gustSecondary = 0.25f * (float) Math.sin(timeSec * 2.45 - proj * 0.27 + cross * 0.19);
        float eddyCross = 0.32f * (float) Math.sin(timeSec * 1.85 + cross * 0.31 - proj * 0.08);
        float verticalEddy = 0.16f * (float) Math.sin(timeSec * 1.60 + proj * 0.17 + cross * 0.23);

        // Altitude boundary layer (wind accelerates gently above ground level y=62)
        float altFactor = 0.85f + 0.35f * Math.max(0.0f, Math.min(1.0f, (float) ((wy - 56.0) / 48.0)));
        float baseSpeed = 2.6f * strength * altFactor;

        float along = baseSpeed * Math.max(0.15f, gustPrimary + gustSecondary);
        float perp = baseSpeed * eddyCross;

        outVel3[0] = dx * along - dz * perp;
        outVel3[1] = baseSpeed * verticalEddy;
        outVel3[2] = dz * along + dx * perp;
    }

    /**
     * Computes physically-based aerodynamic wind force scaled strictly by surface area {@code areaM2}.
     * <ul>
     *   <li>Banners &amp; Capes ({@code areaM2 ~ 0.08..0.15 m^2} per cell) receive strong normal pressure + billow lift.</li>
     *   <li>Thin cylindrical leashes ({@code areaM2 ~ 0.020..0.030 m^2} per link) receive minimal force in light breeze.</li>
     * </ul>
     */
    public void computeAerodynamicWindForce(
            double wx, double wy, double wz,
            float areaM2,
            float nx, float ny, float nz,
            float bodyVx, float bodyVy, float bodyVz,
            float dragCoeff,
            float timeSec,
            float[] outForce3) {
        if (areaM2 <= 1e-6f) {
            outForce3[0] = 0.0f;
            outForce3[1] = 0.0f;
            outForce3[2] = 0.0f;
            return;
        }
        float[] wind = new float[3];
        sampleWindVelocity(wx, wy, wz, timeSec, wind);

        float rvx = wind[0] - bodyVx;
        float rvy = wind[1] - bodyVy;
        float rvz = wind[2] - bodyVz;

        float speed = (float) Math.sqrt(rvx * rvx + rvy * rvy + rvz * rvz);
        if (speed < 1e-4f) {
            outForce3[0] = 0.0f;
            outForce3[1] = 0.0f;
            outForce3[2] = 0.0f;
            return;
        }

        // Normal aerodynamic pressure + tangential skin friction
        float vDotN = rvx * nx + rvy * ny + rvz * nz;
        float q = 0.5f * AIR_DENSITY * areaM2;
        float normalFactor = q * dragCoeff * Math.abs(vDotN) * vDotN;
        float skinFactor = q * (dragCoeff * 0.22f) * speed;

        outForce3[0] = nx * normalFactor + rvx * skinFactor;
        outForce3[1] = ny * normalFactor + rvy * skinFactor;
        outForce3[2] = nz * normalFactor + rvz * skinFactor;
    }
}
