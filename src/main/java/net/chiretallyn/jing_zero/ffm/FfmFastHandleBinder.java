package net.chiretallyn.jing_zero.ffm;

import java.lang.foreign.FunctionDescriptor;
import java.lang.foreign.Linker;
import java.lang.foreign.MemorySegment;
import java.lang.foreign.SymbolLookup;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.invoke.MutableCallSite;
import java.util.Objects;

/**
 * <h1>FfmFastHandleBinder</h1>
 * Unified Panama FFM Downcall &amp; {@link MutableCallSite} Binder enforcing the 15-Level
 * {@link FfmSafetyTier} safety contract across all 20 native libraries in JingZero.
 * <p>
 * Guarantees that:
 * <ul>
 *   <li>Tiers 1, 3, 4, 5, 6 automatically receive {@code Linker.Option.critical(false)} for
 *       zero-safepoint HotSpot C2 direct native invocation.</li>
 *   <li>Tier 2 receives {@code Linker.Option.critical(true)} strictly for bounded (&le; 4 KB)
 *       leaf primitive array accesses.</li>
 *   <li>Tiers 7–15 ALWAYS bind standard safepoint-enabled downcalls so upcalls, blocking waits,
 *       allocators, and OS event loops can never crash Panama FFM or stall Shenandoah GC.</li>
 * </ul>
 */
public final class FfmFastHandleBinder {

    private static final Linker LINKER = Linker.nativeLinker();

    private FfmFastHandleBinder() {
    }

    /**
     * Binds a fixed native symbol address with the exact {@link Linker.Option} policy of {@code tier}.
     */
    public static MethodHandle bind(MemorySegment address, FunctionDescriptor descriptor, FfmSafetyTier tier) {
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(tier, "tier");
        if (address == null || address.equals(MemorySegment.NULL) || address.address() == 0L) {
            throw new IllegalArgumentException("Null native symbol address for tier " + tier.name());
        }
        Linker.Option[] opts = tier.linkerOptions();
        return opts.length == 0
                ? LINKER.downcallHandle(address, descriptor)
                : LINKER.downcallHandle(address, descriptor, opts);
    }

    /**
     * Resolves {@code symbolName} in {@code lookup} and binds it under {@code tier}, returning
     * {@code null} cleanly if the symbol or library is absent on the current platform.
     */
    public static MethodHandle bindOrNull(
            SymbolLookup lookup,
            String symbolName,
            FunctionDescriptor descriptor,
            FfmSafetyTier tier) {
        if (lookup == null || symbolName == null || symbolName.isEmpty() || descriptor == null || tier == null) {
            return null;
        }
        try {
            MemorySegment sym = lookup.find(symbolName).orElse(MemorySegment.NULL);
            if (sym.equals(MemorySegment.NULL) || sym.address() == 0L) {
                return null;
            }
            return bind(sym, descriptor, tier);
        } catch (Throwable ignored) {
            return null;
        }
    }

    /**
     * Binds a dynamic-target downcall handle (first parameter is target {@link MemorySegment})
     * respecting {@code tier}'s exact critical/safepoint policy.
     */
    public static MethodHandle bindDynamic(FunctionDescriptor descriptor, FfmSafetyTier tier) {
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(tier, "tier");
        Linker.Option[] opts = tier.linkerOptions();
        return opts.length == 0
                ? LINKER.downcallHandle(descriptor)
                : LINKER.downcallHandle(descriptor, opts);
    }

    /**
     * Creates a C2-constant-foldable {@link DynamicProcSite} initialized to an unbound trap until
     * {@link DynamicProcSite#promote(MemorySegment)} binds the resolved ICD / library pointer and
     * calls {@link MutableCallSite#syncAll}.
     */
    public static DynamicProcSite createDynamicSite(
            String symbolName,
            FunctionDescriptor descriptor,
            FfmSafetyTier tier) {
        Objects.requireNonNull(symbolName, "symbolName");
        Objects.requireNonNull(descriptor, "descriptor");
        Objects.requireNonNull(tier, "tier");
        MethodType type = descriptor.toMethodType();
        MethodHandle thrower = MethodHandles.throwException(type.returnType(), IllegalStateException.class);
        MethodHandle boundTrap = MethodHandles.insertArguments(
                thrower, 0, new IllegalStateException("Native FFM proc not bound: " + symbolName));
        MethodHandle trap = MethodHandles.dropArguments(boundTrap, 0, type.parameterArray());
        return new DynamicProcSite(symbolName, descriptor, tier, new MutableCallSite(trap), trap);
    }

    /**
     * Holds a {@link MutableCallSite} and its {@code static final}-friendly {@code dynamicInvoker()}
     * for late-bound native pointers (Vulkan ICD, OpenVKL/Embree/Skia/SDL extensions) with full C2 inlining.
     */
    public static final class DynamicProcSite {
        private final String symbolName;
        private final FunctionDescriptor descriptor;
        private final FfmSafetyTier tier;
        private final MutableCallSite callSite;
        private final MethodHandle invoker;
        private final MethodHandle unboundTrap;
        private volatile boolean bound = false;

        private DynamicProcSite(
                String symbolName,
                FunctionDescriptor descriptor,
                FfmSafetyTier tier,
                MutableCallSite callSite,
                MethodHandle unboundTrap) {
            this.symbolName = symbolName;
            this.descriptor = descriptor;
            this.tier = tier;
            this.callSite = callSite;
            this.invoker = callSite.dynamicInvoker();
            this.unboundTrap = unboundTrap;
        }

        public boolean promote(MemorySegment nativeAddress) {
            if (nativeAddress == null || nativeAddress.equals(MemorySegment.NULL) || nativeAddress.address() == 0L) {
                return false;
            }
            MethodHandle target = bind(nativeAddress, descriptor, tier);
            callSite.setTarget(target);
            MutableCallSite.syncAll(new MutableCallSite[]{callSite});
            bound = true;
            return true;
        }

        public void reset() {
            callSite.setTarget(unboundTrap);
            MutableCallSite.syncAll(new MutableCallSite[]{callSite});
            bound = false;
        }

        public MethodHandle invoker() {
            return invoker;
        }

        public boolean isBound() {
            return bound;
        }

        public String symbolName() {
            return symbolName;
        }

        public FfmSafetyTier tier() {
            return tier;
        }
    }
}
