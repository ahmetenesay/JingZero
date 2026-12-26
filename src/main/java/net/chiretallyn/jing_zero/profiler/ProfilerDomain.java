package net.chiretallyn.jing_zero.profiler;

/**
 * Unified profiling domain catalog spanning both JingZero native/Vulkan/TBB subsystems
 * and Minecraft client/server/world/I/O hot paths.
 * <p>
 * Each domain maps 1:1 to:
 * <ul>
 *   <li>An Intel VTune {@code __itt_domain}</li>
 *   <li>An Intel Advisor {@code __itt_domain}</li>
 *   <li>An NVIDIA NVTX v3 {@code nvtxDomainHandle_t} with distinct ARGB timeline color</li>
 *   <li>A category label in JingZero's Perfetto / Chrome-Trace JSON companion capture</li>
 * </ul>
 */
public enum ProfilerDomain {

    MC_CLIENT("Minecraft::Client", 0xFF4CAF50),
    MC_RENDER("Minecraft::Render", 0xFF2196F3),
    MC_SERVER_TICK("Minecraft::ServerTick", 0xFFFF9800),
    MC_WORLD_IO("Minecraft::WorldIO", 0xFF795548),

    JZ_VULKAN("JingZero::Vulkan", 0xFFE91E63),
    JZ_RAYTRACING("JingZero::HWRT", 0xFF9C27B0),
    JZ_MESHLET("JingZero::Meshlet", 0xFF00BCD4),
    JZ_TERRAIN_DH("JingZero::TerrainDH", 0xFF009688),
    JZ_TBB_TICK("JingZero::TbbTick", 0xFFFF5722),
    JZ_PHYSICS("JingZero::Physics", 0xFFCDDC39),
    JZ_AUDIO("JingZero::Audio", 0xFF3F51B5),
    JZ_UI_SKIA("JingZero::SkiaUI", 0xFFFFC107),
    JZ_STORAGE("JingZero::Storage", 0xFF607D8B),
    JZ_ENTITY_ITEM("JingZero::EntityItem", 0xFF8BC34A),

    /**
     * Special NVIDIA Nsight Systems NVTX capture-range control domain.
     * Pushing range {@code JZ_CAPTURE_SESSION} in domain {@code JZ_CAPTURE} triggers
     * {@code nsys --capture-range=nvtx --nvtx-capture="JZ_CAPTURE_SESSION@JZ_CAPTURE"}.
     */
    JZ_CAPTURE("JZ_CAPTURE", 0xFF76B900);

    public static final ProfilerDomain[] VALUES = values();

    private final String domainName;
    private final int argbColor;

    ProfilerDomain(String domainName, int argbColor) {
        this.domainName = domainName;
        this.argbColor = argbColor;
    }

    public String domainName() {
        return domainName;
    }

    public int argbColor() {
        return argbColor;
    }
}
