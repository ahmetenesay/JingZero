package net.chiretallyn.jing_zero.audio;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.minecraft.resources.ResourceLocation;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Loads {@code assets/jing_zero/sounds.json.mcmeta} to apply per-sound decibel gain,
 * audible {@code max_distance}, and distance {@code rolloff} inside JingZero's Miniaudio engine.
 */
public final class JZSoundAcousticsRegistry {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-SoundAcoustics");
    private static final String MCMETA_PATH = "assets/jing_zero/sounds.json.mcmeta";
    private static final Map<String, SoundAcousticSpec> EXACT_RULES = new HashMap<>();
    private static final List<WildcardRule> WILDCARD_RULES = new ArrayList<>();
    private static volatile boolean loaded = false;
    private JZSoundAcousticsRegistry() {
    }

    public static void ensureLoaded() {
        if (loaded) return;
        synchronized (JZSoundAcousticsRegistry.class) {
            if (loaded) return;
            loadInternal();
            loaded = true;
        }
    }

    private static void loadInternal() {
        EXACT_RULES.clear();
        WILDCARD_RULES.clear();
        try (InputStream is = JZSoundAcousticsRegistry.class.getClassLoader().getResourceAsStream(MCMETA_PATH)) {
            if (is == null) {
                LOGGER.warn("[SoundAcoustics] {} not found on classpath; using defaults.", MCMETA_PATH);
                return;
            }
            JsonObject root = JsonParser.parseReader(new InputStreamReader(is, StandardCharsets.UTF_8)).getAsJsonObject();
            JsonObject block = root.has("jz_sound_acoustics") ? root.getAsJsonObject("jz_sound_acoustics") : root;
            if (!block.has("rules") || !block.get("rules").isJsonObject()) {
                return;
            }
            JsonObject rules = block.getAsJsonObject("rules");
            for (Map.Entry<String, JsonElement> e : rules.entrySet()) {
                if (!e.getValue().isJsonObject()) continue;
                JsonObject obj = e.getValue().getAsJsonObject();
                float db = obj.has("decibels") ? obj.get("decibels").getAsFloat() : 0.0f;
                float gain = (float) Math.pow(10.0, db / 20.0);
                float maxDist = obj.has("max_distance") ? obj.get("max_distance").getAsFloat() : -1.0f;
                float rolloff = obj.has("rolloff") ? obj.get("rolloff").getAsFloat() : -1.0f;
                SoundAcousticSpec spec = new SoundAcousticSpec(gain, maxDist, rolloff);
                String key = e.getKey().toLowerCase(Locale.ROOT);
                if (key.contains("*")) {
                    WILDCARD_RULES.add(new WildcardRule(key, spec));
                } else {
                    EXACT_RULES.put(key, spec);
                }
            }
            LOGGER.info("[SoundAcoustics] Loaded {} exact and {} wildcard rules from sounds.json.mcmeta.",
                    EXACT_RULES.size(), WILDCARD_RULES.size());
        } catch (Throwable t) {
            LOGGER.warn("[SoundAcoustics] Failed reading {}: {}", MCMETA_PATH, t.getMessage());
        }
    }

    public static SoundAcousticSpec resolve(ResourceLocation location) {
        if (location == null) return SoundAcousticSpec.DEFAULT;
        ensureLoaded();
        String id = location.toString().toLowerCase(Locale.ROOT);
        SoundAcousticSpec exact = EXACT_RULES.get(id);
        if (exact != null) return exact;
        for (int i = 0; i < WILDCARD_RULES.size(); i++) {
            WildcardRule rule = WILDCARD_RULES.get(i);
            if (rule.matches(id)) return rule.spec();
        }
        return SoundAcousticSpec.DEFAULT;
    }

    public record SoundAcousticSpec(float gainMultiplier, float maxDistance, float rolloff) {
        public static final SoundAcousticSpec DEFAULT = new SoundAcousticSpec(1.0f, -1.0f, -1.0f);
    }

    private record WildcardRule(String pattern, SoundAcousticSpec spec) {
        boolean matches(String id) {
            if ("*".equals(pattern)) return true;
            if (pattern.startsWith("*") && pattern.endsWith("*") && pattern.length() > 2) {
                return id.contains(pattern.substring(1, pattern.length() - 1));
            }
            if (pattern.endsWith("*")) {
                return id.startsWith(pattern.substring(0, pattern.length() - 1));
            }
            if (pattern.startsWith("*")) {
                return id.endsWith(pattern.substring(1));
            }
            // Support single internal '*' wildcard like "minecraft:block.*.step"
            int star = pattern.indexOf('*');
            if (star >= 0) {
                String prefix = pattern.substring(0, star);
                String suffix = pattern.substring(star + 1);
                return id.length() >= prefix.length() + suffix.length()
                        && id.startsWith(prefix) && id.endsWith(suffix);
            }
            return id.equals(pattern);
        }
    }
}
