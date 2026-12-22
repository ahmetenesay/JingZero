package net.chiretallyn.jing_zero;

import com.velocitypowered.natives.compression.VelocityCompressor;
import com.velocitypowered.natives.util.Natives;
import me.steinborn.krypton.mod.shared.KryptonSharedInitializer;
import me.steinborn.krypton.mod.shared.network.util.VarIntUtil;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import org.embeddedt.modernfix.entity.AttributeInstanceTemplates;

public final class OptimizationPortsVerificationTest {
    private static int passed = 0;
    private static int failed = 0;

    private static void check(String name, boolean cond) {
        if (cond) {
            passed++;
            System.out.println("[PASS] " + name);
        } else {
            failed++;
            System.err.println("[FAIL] " + name);
        }
    }

    static void main(String[] args) throws Exception {
        // 1. LazyDFU mixin class loadable
        Class<?> lazyDfu = Class.forName("me.steinborn.lazydfu.mixin.SharedConstantsMixin");
        check("LazyDFU SharedConstantsMixin present", lazyDfu != null);

        // 2. Krypton VarIntUtil exact lengths
        check("Krypton VarIntUtil length(0) == 1", VarIntUtil.getVarIntLength(0) == 1);
        check("Krypton VarIntUtil length(127) == 1", VarIntUtil.getVarIntLength(127) == 1);
        check("Krypton VarIntUtil length(128) == 2", VarIntUtil.getVarIntLength(128) == 2);
        check("Krypton VarIntUtil length(16384) == 3", VarIntUtil.getVarIntLength(16384) == 3);
        check("Krypton VarIntUtil length(-1) == 5", VarIntUtil.getVarIntLength(-1) == 5);

        // 3. Krypton Velocity Natives + maxOrder init
        KryptonSharedInitializer.init();
        check("Krypton Netty maxOrder == 9", "9".equals(System.getProperty("io.netty.allocator.maxOrder")));
        try (VelocityCompressor compressor = Natives.compress.get().create(4)) {
            check("Krypton VelocityCompressor created (" + Natives.compress.getLoadedVariant() + ")", compressor != null);
        }
        check("Krypton VelocityCipher variant (" + Natives.cipher.getLoadedVariant() + ")", Natives.cipher.get() != null);

        // 4. ModernFix AttributeInstanceTemplates interning
        Attribute attr = new RangedAttribute("attribute.name.test", 1.0, 0.0, 100.0);
        AttributeInstance a1 = new AttributeInstance(attr, i -> {
        });
        AttributeInstance a2 = new AttributeInstance(attr, i -> {
        });
        AttributeInstance i1 = AttributeInstanceTemplates.intern(a1);
        AttributeInstance i2 = AttributeInstanceTemplates.intern(a2);
        check("ModernFix AttributeInstanceTemplates intern deduplicates equal instances", i1 == i2);

        // 5. ModernFix LazySearchTree class present
        Class<?> lazyTree = Class.forName("org.embeddedt.modernfix.searchtree.LazySearchTree");
        check("ModernFix LazySearchTree present", lazyTree != null);

        System.out.println("Passed: " + passed + " | Failed: " + failed);
        if (failed > 0) {
            System.exit(1);
        }
    }
}
