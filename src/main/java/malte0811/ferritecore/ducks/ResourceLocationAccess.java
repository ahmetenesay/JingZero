package malte0811.ferritecore.ducks;

/**
 * Direct duck accessor for {@link net.minecraft.resources.ResourceLocation} strings.
 */
public interface ResourceLocationAccess {
    void ferritecore$setNamespace(String newNamespace);

    void ferritecore$setPath(String newPath);
}
