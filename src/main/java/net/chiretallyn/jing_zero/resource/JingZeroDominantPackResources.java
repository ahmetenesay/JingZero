package net.chiretallyn.jing_zero.resource;

import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.PathPackResources;
import net.minecraftforge.fml.ModList;
import net.minecraftforge.forgespi.language.IModFileInfo;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.nio.file.Path;

/**
 * Unconditionally dominant built-in {@link PathPackResources} backed directly by
 * JingZero's own mod resources root (works in both exploded dev trees and packed JARs).
 * <p>
 * Appended at the very end (highest priority) of {@code MultiPackResourceManager} so no
 * user resource pack priority change or third-party mod can ever override JingZero assets or data.
 */
public final class JingZeroDominantPackResources extends PathPackResources {

    public static final String PACK_ID = "jing_zero_dominant_builtin";
    private static final Logger LOGGER = LogManager.getLogger("JingZero-ResourceDominance");

    public JingZeroDominantPackResources(Path rootPath) {
        super(PACK_ID, rootPath, true);
    }

    /**
     * Creates a dominant pack instance pointing at JingZero's own mod file root, or {@code null}
     * if {@link ModList} has not registered {@code jing_zero} yet.
     */
    public static JingZeroDominantPackResources createOrNull(PackType type) {
        try {
            ModList modList = ModList.get();
            if (modList == null) {
                return null;
            }
            IModFileInfo fileInfo = modList.getModFileById("jing_zero");
            if (fileInfo == null || fileInfo.getFile() == null || fileInfo.getFile().getSecureJar() == null) {
                return null;
            }
            Path root = fileInfo.getFile().getSecureJar().getRootPath();
            if (root == null) {
                return null;
            }
            LOGGER.debug("[JingZeroDominantPackResources] Enforced absolute top priority for {} ({}).", type, root);
            return new JingZeroDominantPackResources(root);
        } catch (Throwable t) {
            LOGGER.warn("[JingZeroDominantPackResources] Could not resolve jing_zero root for {}: {}", type, t.getMessage());
            return null;
        }
    }
}
