package net.chiretallyn.jing_zero.ui.work;

import net.chiretallyn.jing_zero.threading.CpuArchitecture;
import net.chiretallyn.jing_zero.threading.CpuThreadScheduler;
import net.chiretallyn.jing_zero.threading.TbbTaskArena;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

/**
 * Configuration and persistence for JingZero's CPU Work Strategy &amp; Thread Scheduling settings
 * ({@code tbbbind_2_5} hardware core binding vs Soft OS Focus assignment).
 */
public final class JZWorkStrategyConfig {

    /**
     * Primary soft OS core-focus hinting (SetThreadSelectedCpuSets + QoS) with full TBB work-stealing.
     */
    public static final int STRATEGY_SOFT_OS_FOCUS = 0;

    /**
     * Hardware core_type binding via Intel oneTBB {@code tbbbind_2_5} topology constraints.
     */
    public static final int STRATEGY_TBBBIND_2_5 = 1;

    private static final Path CONFIG_PATH = Paths.get("config", "jing_zero_work_strategy.properties");
    private static volatile JZWorkStrategyConfig instance;

    /**
     * 0 = Soft OS Focus (default), 1 = tbbbind_2_5
     */
    public int strategyMode = STRATEGY_SOFT_OS_FOCUS;

    /**
     * Enables adaptive server tick priority escalation under TPS pressure.
     */
    public boolean adaptiveTickPriorityBoost = true;

    /**
     * Allows cross-tier TBB work-stealing across P/E/LP-E cores during burst stalls.
     */
    public boolean hybridWorkStealing = true;

    private JZWorkStrategyConfig() {
        load();
        applyToEngine();
    }

    private JZWorkStrategyConfig(boolean skipLoad) {
        if (!skipLoad) {
            load();
        }
    }

    public static JZWorkStrategyConfig getInstance() {
        JZWorkStrategyConfig cur = instance;
        if (cur == null) {
            synchronized (JZWorkStrategyConfig.class) {
                cur = instance;
                if (cur == null) {
                    cur = new JZWorkStrategyConfig();
                    instance = cur;
                }
            }
        }
        return cur;
    }

    private static int parseInt(String val, int def, int min, int max) {
        if (val == null) return def;
        try {
            return Math.max(min, Math.min(max, Integer.parseInt(val.trim())));
        } catch (NumberFormatException ignored) {
            return def;
        }
    }

    private static boolean parseBool(String val, boolean def) {
        if (val == null) return def;
        return Boolean.parseBoolean(val.trim());
    }

    public boolean isTbbBindSelected() {
        return strategyMode == STRATEGY_TBBBIND_2_5;
    }

    public String getEffectiveActiveModeLabel() {
        if (strategyMode == STRATEGY_TBBBIND_2_5) {
            return CpuArchitecture.isTbbBindActive()
                    ? "tbbbind_2_5 (Active)"
                    : "tbbbind_2_5 (Unavailable - OS Default)";
        }
        return CpuThreadScheduler.isSoftCoreFocusHintingAvailable()
                ? "Soft OS Focus (SetThreadSelectedCpuSets + Work-Steal)"
                : (CpuArchitecture.isTbbBindActive() ? "tbbbind_2_5 (Auto Fallback)" : "Unconstrained TBB");
    }

    public void applyToEngine() {
        strategyMode = (strategyMode == STRATEGY_TBBBIND_2_5) ? STRATEGY_TBBBIND_2_5 : STRATEGY_SOFT_OS_FOCUS;
        CpuThreadScheduler.setPreferTbbBindMode(strategyMode == STRATEGY_TBBBIND_2_5);
        TbbTaskArena.setPreferredWorkStrategy(strategyMode);
    }

    public void copyFrom(JZWorkStrategyConfig other) {
        if (other == null) return;
        this.strategyMode = other.strategyMode;
        this.adaptiveTickPriorityBoost = other.adaptiveTickPriorityBoost;
        this.hybridWorkStealing = other.hybridWorkStealing;
    }

    public JZWorkStrategyConfig snapshot() {
        JZWorkStrategyConfig snap = new JZWorkStrategyConfig(true);
        snap.copyFrom(this);
        return snap;
    }

    public void resetDefaults() {
        this.strategyMode = STRATEGY_SOFT_OS_FOCUS;
        this.adaptiveTickPriorityBoost = true;
        this.hybridWorkStealing = true;
    }

    public void load() {
        if (!Files.exists(CONFIG_PATH)) {
            return;
        }
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(CONFIG_PATH)) {
            p.load(in);
            strategyMode = parseInt(p.getProperty("strategyMode"), STRATEGY_SOFT_OS_FOCUS, 0, 1);
            adaptiveTickPriorityBoost = parseBool(p.getProperty("adaptiveTickPriorityBoost"), true);
            hybridWorkStealing = parseBool(p.getProperty("hybridWorkStealing"), true);
        } catch (IOException ignored) {
        }
    }

    public void save() {
        applyToEngine();
        try {
            Files.createDirectories(CONFIG_PATH.getParent());
            Properties p = new Properties();
            p.setProperty("strategyMode", Integer.toString(strategyMode));
            p.setProperty("adaptiveTickPriorityBoost", Boolean.toString(adaptiveTickPriorityBoost));
            p.setProperty("hybridWorkStealing", Boolean.toString(hybridWorkStealing));
            try (OutputStream out = Files.newOutputStream(CONFIG_PATH)) {
                p.store(out, "JingZero CPU Work Strategy & Thread Scheduling Configuration");
            }
        } catch (IOException ignored) {
        }
    }
}
