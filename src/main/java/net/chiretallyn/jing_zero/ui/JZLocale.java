package net.chiretallyn.jing_zero.ui;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;
import net.minecraft.client.Minecraft;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Type;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 10-Language Localization Manager for JingZero UI Screens (Video, Audio, Chrome & Rich Tooltips).
 * <p>
 * Reads directly from {@code assets/jing_zero/lang/<lang>.json} with zero restart required when
 * the user switches Minecraft's active language, mapping regional dialects cleanly to one of the
 * 10 supported locales and falling back to {@code en_us} for missing entries.
 */
public final class JZLocale {

    public static final List<String> SUPPORTED_LANGUAGES = List.of(
            "en_us", "tr_tr", "de_de", "fr_fr", "es_es",
            "pt_br", "ru_ru", "ja_jp", "ko_kr", "zh_cn"
    );

    private static final Gson GSON = new Gson();
    private static final Type MAP_TYPE = new TypeToken<Map<String, String>>() {
    }.getType();
    private static final Map<String, Map<String, String>> CACHE = new ConcurrentHashMap<>();
    private static volatile String overrideLanguage = null;

    private JZLocale() {
    }

    public static void setOverrideLanguage(String langCode) {
        overrideLanguage = (langCode == null || langCode.isBlank()) ? null : normalizeLanguage(langCode);
    }

    public static String getActiveLanguage() {
        String ov = overrideLanguage;
        if (ov != null) {
            return ov;
        }
        try {
            Minecraft mc = Minecraft.getInstance();
            if (mc != null) {
                if (mc.getLanguageManager() != null) {
                    String selected = mc.getLanguageManager().getSelected();
                    if (selected != null && !selected.isBlank()) {
                        return normalizeLanguage(selected);
                    }
                }
                if (mc.options != null && mc.options.languageCode != null) {
                    return normalizeLanguage(mc.options.languageCode);
                }
            }
        } catch (Throwable ignored) {
        }
        return normalizeLanguage(Locale.getDefault().toString());
    }

    public static String normalizeLanguage(String raw) {
        if (raw == null || raw.isBlank()) {
            return "en_us";
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        if (SUPPORTED_LANGUAGES.contains(norm)) {
            return norm;
        }
        String prefix = norm.contains("_") ? norm.substring(0, norm.indexOf('_')) : norm;
        return switch (prefix) {
            case "tr" -> "tr_tr";
            case "de" -> "de_de";
            case "fr" -> "fr_fr";
            case "es" -> "es_es";
            case "pt" -> "pt_br";
            case "ru", "uk", "be", "kk" -> "ru_ru";
            case "ja", "jp" -> "ja_jp";
            case "ko", "kr" -> "ko_kr";
            case "zh" -> "zh_cn";
            default -> "en_us";
        };
    }

    public static String tr(String key, Object... args) {
        return trFor(getActiveLanguage(), key, args);
    }

    public static String trFor(String langCode, String key, Object... args) {
        if (key == null) {
            return "";
        }
        String norm = normalizeLanguage(langCode);
        String template = getDictionary(norm).get(key);
        if (template == null && !"en_us".equals(norm)) {
            template = getDictionary("en_us").get(key);
        }
        if (template == null) {
            template = key;
        }
        if (args == null || args.length == 0) {
            return template;
        }
        try {
            return String.format(Locale.ROOT, template, args);
        } catch (Throwable ignored) {
            return template;
        }
    }

    public static Map<String, String> getDictionary(String langCode) {
        String norm = normalizeLanguage(langCode);
        return CACHE.computeIfAbsent(norm, JZLocale::loadDictionary);
    }

    public static void clearCache() {
        CACHE.clear();
    }

    private static Map<String, String> loadDictionary(String norm) {
        String resPath = "/assets/jing_zero/lang/" + norm + ".json";
        Path devPath = Path.of("src", "main", "resources", "assets", "jing_zero", "lang", norm + ".json");
        if (Files.isRegularFile(devPath)) {
            try (var reader = Files.newBufferedReader(devPath, StandardCharsets.UTF_8)) {
                Map<String, String> parsed = GSON.fromJson(reader, MAP_TYPE);
                if (parsed != null) {
                    return Collections.unmodifiableMap(parsed);
                }
            } catch (Throwable ignored) {
            }
        }
        try (InputStream in = JZLocale.class.getResourceAsStream(resPath)) {
            if (in != null) {
                try (var reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    Map<String, String> parsed = GSON.fromJson(reader, MAP_TYPE);
                    if (parsed != null) {
                        return Collections.unmodifiableMap(parsed);
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return Collections.emptyMap();
    }
}
