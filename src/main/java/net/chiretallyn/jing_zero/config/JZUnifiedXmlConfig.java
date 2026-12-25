package net.chiretallyn.jing_zero.config;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import javax.xml.XMLConstants;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.regex.Pattern;

/**
 * Unified, XXE-hardened standard-Java XML configuration store for JingZero.
 *
 * <p>Consolidates all end-user JingZero settings ({@code video}, {@code audio}, {@code input},
 * {@code physics}, {@code workStrategy}, {@code security}) and Minecraft client options
 * ({@code minecraft}, replacing {@code options.txt}) into a single human-readable XML file at
 * {@code config/jing_zero.xml}.</p>
 */
public final class JZUnifiedXmlConfig {

    private static final Logger LOGGER = LogManager.getLogger("JingZero-XmlConfig");
    private static final String ROOT_TAG = "jingZeroConfig";
    private static final String SCHEMA_VERSION = "1";
    private static final String ENTRY_TAG = "entry";
    private static final String KEY_ATTR = "key";
    private static final Pattern VALID_XML_TAG = Pattern.compile("^[A-Za-z_][A-Za-z0-9_.-]*$");

    private static final Object LOCK = new Object();
    private static final Map<String, SectionData> SECTIONS = new LinkedHashMap<>();
    private static volatile Path cachedConfigPath;
    private static volatile boolean loadedFromDisk = false;

    private JZUnifiedXmlConfig() {
    }

    public static Path getConfigPath() {
        Path p = cachedConfigPath;
        if (p != null) {
            return p;
        }
        synchronized (LOCK) {
            if (cachedConfigPath == null) {
                cachedConfigPath = resolveConfigDir().resolve("jing_zero.xml");
            }
            return cachedConfigPath;
        }
    }

    /**
     * Overrides the target XML path (intended for isolated headless unit tests).
     */
    public static void overrideConfigPathForTest(Path path) {
        synchronized (LOCK) {
            cachedConfigPath = path;
            SECTIONS.clear();
            loadedFromDisk = false;
        }
    }

    public static Path resolveConfigDir() {
        try {
            Path fmlCfg = net.minecraftforge.fml.loading.FMLPaths.CONFIGDIR.get();
            if (fmlCfg != null) {
                return fmlCfg;
            }
        } catch (Throwable ignored) {
        }
        return Path.of("config").toAbsolutePath().normalize();
    }

    public static boolean hasSection(String section) {
        synchronized (LOCK) {
            ensureLoadedLocked();
            SectionData data = SECTIONS.get(section);
            return data != null && (!data.entries.isEmpty() || !data.attributes.isEmpty());
        }
    }

    public static Map<String, String> readSection(String section) {
        synchronized (LOCK) {
            ensureLoadedLocked();
            SectionData data = SECTIONS.get(section);
            if (data == null) {
                return Collections.emptyMap();
            }
            return new LinkedHashMap<>(data.entries);
        }
    }

    public static Map<String, String> readSectionAttributes(String section) {
        synchronized (LOCK) {
            ensureLoadedLocked();
            SectionData data = SECTIONS.get(section);
            if (data == null) {
                return Collections.emptyMap();
            }
            return new LinkedHashMap<>(data.attributes);
        }
    }

    /**
     * Reads a configuration section from {@code config/jing_zero.xml}. If the section is absent
     * and {@code legacyPropertiesPath} exists, imports the legacy {@code .properties} file once
     * and persists the migrated section into {@code config/jing_zero.xml}.
     */
    public static Map<String, String> readSectionWithLegacyFallback(String section, Path legacyPropertiesPath) {
        synchronized (LOCK) {
            ensureLoadedLocked();
            SectionData existing = SECTIONS.get(section);
            if (existing != null && !existing.entries.isEmpty()) {
                return new LinkedHashMap<>(existing.entries);
            }
            if (legacyPropertiesPath != null && Files.isRegularFile(legacyPropertiesPath)) {
                Properties legacy = new Properties();
                try (InputStream in = Files.newInputStream(legacyPropertiesPath)) {
                    legacy.load(in);
                    Map<String, String> migrated = new LinkedHashMap<>();
                    for (String name : legacy.stringPropertyNames()) {
                        migrated.put(name, legacy.getProperty(name, ""));
                    }
                    if (!migrated.isEmpty()) {
                        SectionData sd = new SectionData();
                        sd.entries.putAll(migrated);
                        SECTIONS.put(section, sd);
                        writeDocumentLocked();
                        LOGGER.info("[JZXmlConfig] Migrated legacy {} -> {} <{}> ({} entries).",
                                legacyPropertiesPath, getConfigPath(), section, migrated.size());
                        return new LinkedHashMap<>(migrated);
                    }
                } catch (Throwable t) {
                    LOGGER.warn("[JZXmlConfig] Failed migrating legacy {}: {}", legacyPropertiesPath, t.getMessage());
                }
            }
            return Collections.emptyMap();
        }
    }

    public static void writeSection(String section, Map<String, String> entries) {
        writeSection(section, entries, Collections.emptyMap());
    }

    public static void writeSection(String section, Map<String, String> entries, Map<String, String> attributes) {
        if (!isValidElementName(section)) {
            throw new IllegalArgumentException("Invalid XML section name: " + section);
        }
        synchronized (LOCK) {
            ensureLoadedLocked();
            SectionData data = new SectionData();
            if (attributes != null) {
                for (Map.Entry<String, String> e : attributes.entrySet()) {
                    if (e.getKey() != null && isValidElementName(e.getKey()) && e.getValue() != null) {
                        data.attributes.put(e.getKey(), e.getValue());
                    }
                }
            }
            if (entries != null) {
                for (Map.Entry<String, String> e : entries.entrySet()) {
                    if (e.getKey() != null && e.getValue() != null) {
                        data.entries.put(e.getKey(), e.getValue());
                    }
                }
            }
            SECTIONS.put(section, data);
            writeDocumentLocked();
        }
    }

    public static void reload() {
        synchronized (LOCK) {
            loadedFromDisk = false;
            SECTIONS.clear();
            ensureLoadedLocked();
        }
    }

    public static Properties toProperties(Map<String, String> entries) {
        Properties p = new Properties();
        if (entries != null) {
            for (Map.Entry<String, String> e : entries.entrySet()) {
                if (e.getKey() != null && e.getValue() != null) {
                    p.setProperty(e.getKey(), e.getValue());
                }
            }
        }
        return p;
    }

    public static Map<String, String> fromProperties(Properties p) {
        Map<String, String> map = new LinkedHashMap<>();
        if (p != null) {
            for (String key : p.stringPropertyNames()) {
                map.put(key, p.getProperty(key, ""));
            }
        }
        return map;
    }

    private static void ensureLoadedLocked() {
        if (loadedFromDisk) {
            return;
        }
        loadedFromDisk = true;
        SECTIONS.clear();
        Path path = getConfigPath();
        if (!Files.isRegularFile(path)) {
            return;
        }
        try (InputStream in = Files.newInputStream(path)) {
            DocumentBuilder builder = createSecureDocumentBuilder();
            Document doc = builder.parse(in);
            Element root = doc.getDocumentElement();
            if (root == null || !ROOT_TAG.equals(root.getTagName())) {
                LOGGER.warn("[JZXmlConfig] Unexpected root element in {}: {}", path,
                        root != null ? root.getTagName() : "null");
                return;
            }
            NodeList sectionNodes = root.getChildNodes();
            for (int i = 0; i < sectionNodes.getLength(); i++) {
                Node node = sectionNodes.item(i);
                if (node.getNodeType() != Node.ELEMENT_NODE) {
                    continue;
                }
                Element sectionEl = (Element) node;
                SectionData sd = new SectionData();
                if (sectionEl.hasAttributes()) {
                    var attrs = sectionEl.getAttributes();
                    for (int a = 0; a < attrs.getLength(); a++) {
                        Node attr = attrs.item(a);
                        sd.attributes.put(attr.getNodeName(), attr.getNodeValue());
                    }
                }
                NodeList children = sectionEl.getChildNodes();
                for (int j = 0; j < children.getLength(); j++) {
                    Node child = children.item(j);
                    if (child.getNodeType() != Node.ELEMENT_NODE) {
                        continue;
                    }
                    Element el = (Element) child;
                    String tag = el.getTagName();
                    if (ENTRY_TAG.equals(tag) && el.hasAttribute(KEY_ATTR)) {
                        sd.entries.put(el.getAttribute(KEY_ATTR), el.getTextContent());
                    } else {
                        sd.entries.put(tag, el.getTextContent());
                    }
                }
                SECTIONS.put(sectionEl.getTagName(), sd);
            }
        } catch (Throwable t) {
            LOGGER.warn("[JZXmlConfig] Failed reading {} (XXE-hardened parser): {}", path, t.getMessage());
        }
    }

    private static void writeDocumentLocked() {
        Path path = getConfigPath();
        try {
            Path parent = path.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            DocumentBuilder builder = createSecureDocumentBuilder();
            Document doc = builder.newDocument();
            Element root = doc.createElement(ROOT_TAG);
            root.setAttribute("version", SCHEMA_VERSION);
            doc.appendChild(root);

            for (Map.Entry<String, SectionData> secEntry : SECTIONS.entrySet()) {
                Element sectionEl = doc.createElement(secEntry.getKey());
                SectionData sd = secEntry.getValue();
                for (Map.Entry<String, String> attr : sd.attributes.entrySet()) {
                    sectionEl.setAttribute(attr.getKey(), attr.getValue());
                }
                for (Map.Entry<String, String> kv : sd.entries.entrySet()) {
                    String key = kv.getKey();
                    String val = kv.getValue() != null ? kv.getValue() : "";
                    Element itemEl;
                    if (isValidElementName(key) && !ENTRY_TAG.equals(key)) {
                        itemEl = doc.createElement(key);
                    } else {
                        itemEl = doc.createElement(ENTRY_TAG);
                        itemEl.setAttribute(KEY_ATTR, key);
                    }
                    itemEl.setTextContent(val);
                    sectionEl.appendChild(itemEl);
                }
                root.appendChild(sectionEl);
            }

            TransformerFactory tf = TransformerFactory.newInstance();
            try {
                tf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
                tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_DTD, "");
                tf.setAttribute(XMLConstants.ACCESS_EXTERNAL_STYLESHEET, "");
            } catch (Throwable ignored) {
            }
            Transformer transformer = tf.newTransformer();
            transformer.setOutputProperty(OutputKeys.ENCODING, "UTF-8");
            transformer.setOutputProperty(OutputKeys.INDENT, "yes");
            transformer.setOutputProperty(OutputKeys.STANDALONE, "no");
            try {
                transformer.setOutputProperty("{http://xml.apache.org/xslt}indent-amount", "2");
            } catch (IllegalArgumentException ignored) {
            }

            Path tmp = path.resolveSibling(path.getFileName().toString() + ".tmp");
            try (OutputStream out = Files.newOutputStream(tmp)) {
                transformer.transform(new DOMSource(doc), new StreamResult(out));
            }
            try {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp, path, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException | RuntimeException e) {
            LOGGER.warn("[JZXmlConfig] Failed saving {}: {}", path, e.getMessage());
        } catch (Throwable t) {
            LOGGER.warn("[JZXmlConfig] XML serialization failed for {}: {}", path, t.getMessage());
        }
    }

    private static DocumentBuilder createSecureDocumentBuilder() throws Exception {
        DocumentBuilderFactory dbf = DocumentBuilderFactory.newInstance();
        dbf.setNamespaceAware(false);
        dbf.setXIncludeAware(false);
        dbf.setExpandEntityReferences(false);
        dbf.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        dbf.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        dbf.setFeature("http://xml.org/sax/features/external-general-entities", false);
        dbf.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        dbf.setFeature("http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        return dbf.newDocumentBuilder();
    }

    private static boolean isValidElementName(String name) {
        if (name == null || name.isEmpty()) {
            return false;
        }
        if (name.length() >= 3
                && Character.toLowerCase(name.charAt(0)) == 'x'
                && Character.toLowerCase(name.charAt(1)) == 'm'
                && Character.toLowerCase(name.charAt(2)) == 'l') {
            return false;
        }
        return VALID_XML_TAG.matcher(name).matches();
    }

    public static final class SectionData {
        public final Map<String, String> attributes = new LinkedHashMap<>();
        public final Map<String, String> entries = new LinkedHashMap<>();
    }
}
