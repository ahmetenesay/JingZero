package net.chiretallyn.jing_zero.forge.mixin;

import com.mojang.blaze3d.platform.VideoMode;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.JsonOps;
import com.google.gson.JsonElement;
import com.google.gson.JsonParser;
import net.chiretallyn.jing_zero.config.JZUnifiedXmlConfig;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.OptionInstance;
import net.minecraft.client.Options;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.io.BufferedReader;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;

/**
 * Redirects Minecraft's {@code options.txt} load/save lifecycle into the {@code <minecraft>}
 * section of JingZero's unified {@code config/jing_zero.xml}.
 *
 * <p>{@code options.txt} is never created or overwritten. If {@code <minecraft>} does not yet
 * exist in {@code config/jing_zero.xml} and a legacy {@code options.txt} is present, it is
 * imported once into XML.</p>
 */
@Mixin(value = Options.class, remap = false)
public abstract class OptionsMixin {

    private static final Logger JZ_LOGGER = LogManager.getLogger("JingZero-OptionsXml");
    private static final String XML_SECTION = "minecraft";
    @Shadow
    protected Minecraft minecraft;
    @Shadow
    @Final
    private File optionsFile;
    @Shadow
    private String fullscreenVideoModeString;

    private static Map<String, String> jz$readLegacyOptionsTxt(Path path) {
        Map<String, String> map = new LinkedHashMap<>();
        try (BufferedReader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            String line;
            while ((line = reader.readLine()) != null) {
                int idx = line.indexOf(':');
                if (idx <= 0) {
                    continue;
                }
                String key = line.substring(0, idx).trim();
                String value = line.substring(idx + 1);
                if (!key.isEmpty() && !"version".equals(key)) {
                    map.put(key, value);
                }
            }
        } catch (Throwable t) {
            JZ_LOGGER.warn("[JingZero-OptionsXml] Failed reading legacy options.txt: {}", t.getMessage());
        }
        return map;
    }

    @Shadow
    protected abstract void processOptions(Options.FieldAccess fieldAccess);

    @Shadow
    public abstract void broadcastOptions();

    @Inject(method = "load(Z)V", at = @At("HEAD"), cancellable = true)
    private void jz$loadFromUnifiedXml(boolean limited, CallbackInfo ci) {
        ci.cancel();
        try {
            Map<String, String> entries = JZUnifiedXmlConfig.readSection(XML_SECTION);
            boolean migratedFromLegacy = false;
            if (entries.isEmpty() && this.optionsFile != null && this.optionsFile.isFile()) {
                entries = jz$readLegacyOptionsTxt(this.optionsFile.toPath());
                migratedFromLegacy = !entries.isEmpty();
            }
            if (entries.isEmpty()) {
                return;
            }
            final Map<String, String> loaded = entries;
            String fsMode = loaded.get("fullscreenResolution");
            if (fsMode != null && !fsMode.isBlank()) {
                this.fullscreenVideoModeString = fsMode;
            }
            this.processOptions(new XmlLoadFieldAccess(loaded));
            if (migratedFromLegacy) {
                Map<String, String> attrs = new LinkedHashMap<>();
                attrs.put("dataVersion", Integer.toString(
                        SharedConstants.getCurrentVersion().getDataVersion().getVersion()));
                JZUnifiedXmlConfig.writeSection(XML_SECTION, loaded, attrs);
                JZ_LOGGER.info("[JingZero-OptionsXml] Migrated legacy options.txt into {} <minecraft> ({} options).",
                        JZUnifiedXmlConfig.getConfigPath(), loaded.size());
            }
        } catch (Throwable t) {
            JZ_LOGGER.warn("[JingZero-OptionsXml] Failed loading <minecraft> from {}: {}",
                    JZUnifiedXmlConfig.getConfigPath(), t.getMessage());
        }
    }

    @Inject(method = {"save()V", "m_92146_()V"}, at = @At("HEAD"), cancellable = true, require = 0)
    private void jz$saveToUnifiedXml(CallbackInfo ci) {
        ci.cancel();
        try {
            Map<String, String> entries = new LinkedHashMap<>();
            this.processOptions(new XmlSaveFieldAccess(entries));
            if (this.minecraft != null && this.minecraft.getWindow() != null) {
                Optional<VideoMode> preferred = this.minecraft.getWindow().getPreferredFullscreenVideoMode();
                preferred.ifPresent(mode -> entries.put("fullscreenResolution", mode.write()));
            }
            Map<String, String> attrs = new LinkedHashMap<>();
            attrs.put("dataVersion", Integer.toString(
                    SharedConstants.getCurrentVersion().getDataVersion().getVersion()));
            JZUnifiedXmlConfig.writeSection(XML_SECTION, entries, attrs);
            this.broadcastOptions();
        } catch (Throwable t) {
            JZ_LOGGER.warn("[JingZero-OptionsXml] Failed saving <minecraft> to {}: {}",
                    JZUnifiedXmlConfig.getConfigPath(), t.getMessage());
        }
    }

    private record XmlLoadFieldAccess(Map<String, String> map) implements Options.FieldAccess {

        @Override
            public <T> void process(String key, OptionInstance<T> option) {
                String raw = map.get(key);
                if (raw == null) {
                    return;
                }
                try {
                    JsonElement json = JsonParser.parseString(raw);
                    DataResult<T> result = option.codec().parse(JsonOps.INSTANCE, json);
                    result.error().ifPresent(err -> JZ_LOGGER.warn(
                            "[JingZero-OptionsXml] Invalid option '{}': {}", key, err.message()));
                    result.result().ifPresent(option::set);
                } catch (Throwable t) {
                    JZ_LOGGER.warn("[JingZero-OptionsXml] Could not parse option '{}' ({}): {}", key, raw, t.getMessage());
                }
            }

            @Override
            public int process(String key, int current) {
                String raw = map.get(key);
                if (raw == null || raw.isBlank()) {
                    return current;
                }
                try {
                    return Integer.parseInt(raw.trim());
                } catch (NumberFormatException e) {
                    return current;
                }
            }

            @Override
            public boolean process(String key, boolean current) {
                String raw = map.get(key);
                if (raw == null || raw.isBlank()) {
                    return current;
                }
                return "true".equalsIgnoreCase(raw.trim());
            }

            @Override
            public String process(String key, String current) {
                String raw = map.get(key);
                return raw != null ? raw : current;
            }

            @Override
            public float process(String key, float current) {
                String raw = map.get(key);
                if (raw == null || raw.isBlank()) {
                    return current;
                }
                try {
                    float v = Float.parseFloat(raw.trim());
                    return Float.isNaN(v) ? current : v;
                } catch (NumberFormatException e) {
                    return current;
                }
            }

            @Override
            public <T> T process(String key, T current, Function<String, T> reader, Function<T, String> writer) {
                String raw = map.get(key);
                if (raw == null) {
                    return current;
                }
                try {
                    T parsed = reader.apply(raw);
                    return parsed != null ? parsed : current;
                } catch (Throwable t) {
                    return current;
                }
            }
        }

    private record XmlSaveFieldAccess(Map<String, String> map) implements Options.FieldAccess {

        @Override
            public <T> void process(String key, OptionInstance<T> option) {
                try {
                    DataResult<JsonElement> encoded = option.codec().encodeStart(JsonOps.INSTANCE, option.get());
                    encoded.result().ifPresent(json -> map.put(key, json.toString()));
                } catch (Throwable t) {
                    JZ_LOGGER.warn("[JingZero-OptionsXml] Could not encode option '{}': {}", key, t.getMessage());
                }
            }

            @Override
            public int process(String key, int value) {
                map.put(key, Integer.toString(value));
                return value;
            }

            @Override
            public boolean process(String key, boolean value) {
                map.put(key, Boolean.toString(value));
                return value;
            }

            @Override
            public String process(String key, String value) {
                if (value != null) {
                    map.put(key, value);
                }
                return value;
            }

            @Override
            public float process(String key, float value) {
                map.put(key, Float.toString(value));
                return value;
            }

            @Override
            public <T> T process(String key, T value, Function<String, T> reader, Function<T, String> writer) {
                try {
                    String encoded = writer.apply(value);
                    if (encoded != null) {
                        map.put(key, encoded);
                    }
                } catch (Throwable t) {
                    JZ_LOGGER.warn("[JingZero-OptionsXml] Could not serialize option '{}': {}", key, t.getMessage());
                }
                return value;
            }
        }
}
