package net.chiretallyn.jing_zero.internal.profiling;

import net.chiretallyn.advisor.Advisor;
import net.chiretallyn.advisor.AdvisorLoader;
import net.chiretallyn.advisor.advisor_h;
import net.chiretallyn.advisor.annotations.AdvisorCollectionDisabled;
import net.chiretallyn.advisor.annotations.AdvisorLock;
import net.chiretallyn.advisor.annotations.AdvisorMemoryAccess;
import net.chiretallyn.advisor.annotations.AdvisorSite;
import net.chiretallyn.advisor.annotations.AdvisorTask;
import net.chiretallyn.advisor.annotations.AdvisorVectorize;
import net.chiretallyn.advisor.callbacks.__annotate_site_beginA_t;
import net.chiretallyn.advisor.exceptions.AdvisorAnnotationException;
import net.chiretallyn.advisor.exceptions.AdvisorCollectorException;
import net.chiretallyn.advisor.exceptions.AdvisorException;
import net.chiretallyn.advisor.exceptions.AdvisorMemoryModelException;
import net.chiretallyn.advisor.exceptions.AdvisorSiteException;
import net.chiretallyn.advisor.exceptions.AdvisorTaskException;
import net.chiretallyn.advisor.types.__annotate_routines;
import net.chiretallyn.jing_zero.exceptions.JingZeroException;
import net.chiretallyn.nvtx.Nvtx;
import net.chiretallyn.nvtx.NvtxLoader;
import net.chiretallyn.nvtx.nvtx_h;
import net.chiretallyn.nvtx.annotations.NvtxCategory;
import net.chiretallyn.nvtx.annotations.NvtxCounter;
import net.chiretallyn.nvtx.annotations.NvtxDomain;
import net.chiretallyn.nvtx.annotations.NvtxMark;
import net.chiretallyn.nvtx.annotations.NvtxPayload;
import net.chiretallyn.nvtx.annotations.NvtxRange;
import net.chiretallyn.nvtx.callbacks.NvtxFunctionPointer;
import net.chiretallyn.nvtx.callbacks.nvtxTimerSource$timestampProviderFn;
import net.chiretallyn.nvtx.exceptions.NvtxCounterException;
import net.chiretallyn.nvtx.exceptions.NvtxDomainException;
import net.chiretallyn.nvtx.exceptions.NvtxException;
import net.chiretallyn.nvtx.exceptions.NvtxInitializationException;
import net.chiretallyn.nvtx.exceptions.NvtxPayloadException;
import net.chiretallyn.nvtx.exceptions.NvtxRangeException;
import net.chiretallyn.nvtx.types.nvtxEventAttributes_t;
import net.chiretallyn.nvtx.types.nvtxEventAttributes_v2;
import net.chiretallyn.nvtx.types.nvtxMessageValue_t;
import net.chiretallyn.vtune.VTune;
import net.chiretallyn.vtune.VtuneLoader;
import net.chiretallyn.vtune.vtune_h;
import net.chiretallyn.vtune.annotations.IttMetadata;
import net.chiretallyn.vtune.annotations.VtuneCounter;
import net.chiretallyn.vtune.annotations.VtuneDomain;
import net.chiretallyn.vtune.annotations.VtuneFrame;
import net.chiretallyn.vtune.annotations.VtuneTask;
import net.chiretallyn.vtune.annotations.VtuneThreadSafe;
import net.chiretallyn.vtune.callbacks.__itt_get_clock_info_fn;
import net.chiretallyn.vtune.exceptions.VtuneCollectorException;
import net.chiretallyn.vtune.exceptions.VtuneCounterException;
import net.chiretallyn.vtune.exceptions.VtuneDomainException;
import net.chiretallyn.vtune.exceptions.VtuneException;
import net.chiretallyn.vtune.exceptions.VtuneJitNotifyException;
import net.chiretallyn.vtune.exceptions.VtuneTaskException;
import net.chiretallyn.vtune.types.__itt_domain;
import net.chiretallyn.vtune.types.__itt_id;

import java.lang.annotation.Documented;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.foreign.Arena;
import java.lang.foreign.MemorySegment;
import java.nio.file.Files;
import java.util.List;

/**
 * Verification suite for VTune, Advisor, and NVTX module organization,
 * annotations, exception hierarchies, native FFM loaders, and JVM flag controls.
 */
@VtuneDomain("JingZeroTest")
@NvtxDomain("JingZeroTest")
public final class ProfilingModulesVerificationTest {

    private static int passed = 0;
    private static int failed = 0;

    static void main(String[] args) {
        if (args.length > 0 && "--probe".equals(args[0])) {
            runChildProbe();
            return;
        }

        System.out.println("================================================================================");
        System.out.println("  JingZero VTune / Advisor / NVTX Organization & JVM Flag Verification Suite");
        System.out.println("================================================================================");

        test("Default JVM Flag Disabled State (No-Op Loaders)", ProfilingModulesVerificationTest::testDefaultDisabledBehavior);
        test("JVM Flag Evaluation Matrix & Precedence", ProfilingModulesVerificationTest::testFlagEvaluationMatrix);
        test("Subprocess Real JVM Flags (-Djz.profile & -Djingzero.*)", ProfilingModulesVerificationTest::testSubprocessJvmFlags);
        test("Runtime Annotations Retention & Contracts", ProfilingModulesVerificationTest::testAnnotations);
        test("Exception Hierarchies & Native Status Checks", ProfilingModulesVerificationTest::testExceptions);
        test("Types & Callbacks Subpackage Structs/Upcalls", ProfilingModulesVerificationTest::testTypesAndCallbacks);
        test("Force-Load Native Binaries & FFM Downcalls", ProfilingModulesVerificationTest::testNativeForceLoadAndDowncalls);

        System.out.println("================================================================================");
        System.out.printf("  PROFILING SUITE RESULTS: Passed: %d | Failed: %d%n", passed, failed);
        System.out.println("================================================================================");

        if (failed > 0) {
            throw new RuntimeException("ProfilingModulesVerificationTest failed with " + failed + " failure(s)!");
        }
    }

    private static void runChildProbe() {
        boolean vEn = VtuneLoader.isEnabled();
        boolean aEn = AdvisorLoader.isEnabled();
        boolean nEn = NvtxLoader.isEnabled();
        VtuneLoader.load();
        AdvisorLoader.load();
        NvtxLoader.load();
        System.out.println("PROBE:" + vEn + ":" + aEn + ":" + nEn
                + ":" + VtuneLoader.isLoaded() + ":" + AdvisorLoader.isLoaded() + ":" + NvtxLoader.isLoaded()
                + ":" + VtuneLoader.isActive() + ":" + AdvisorLoader.isActive() + ":" + NvtxLoader.isActive());
        if (NvtxLoader.isActive()) {
            try (Arena arena = Arena.ofConfined()) {
                MemorySegment dom = Nvtx.nvtxDomainCreateA(arena.allocateFrom("JingZeroChildProbe"));
                Nvtx.nvtxDomainIsEnabled(dom);
                Nvtx.nvtxRangePushA(arena.allocateFrom("ChildProbeRange"));
                Nvtx.nvtxRangePop();
                Nvtx.nvtxDomainDestroy(dom);
            }
        }
        if (VtuneLoader.isActive()) {
            VTune.__itt_get_timestamp();
        }
        if (AdvisorLoader.isActive()) {
            Advisor.__itt_get_timestamp();
        }
    }

    private static void testDefaultDisabledBehavior() {
        assertFalse(VtuneLoader.isEnabled(), "VtuneLoader should be disabled by default");
        assertFalse(AdvisorLoader.isEnabled(), "AdvisorLoader should be disabled by default");
        assertFalse(NvtxLoader.isEnabled(), "NvtxLoader should be disabled by default");

        VtuneLoader.load();
        VtuneLoader.ensureLoaded();
        VtuneLoader.initialize();
        AdvisorLoader.load();
        AdvisorLoader.ensureLoaded();
        AdvisorLoader.initialize();
        NvtxLoader.load();
        NvtxLoader.ensureLoaded();
        NvtxLoader.initialize();

        assertFalse(VtuneLoader.isLoaded(), "VtuneLoader must not load when disabled");
        assertFalse(AdvisorLoader.isLoaded(), "AdvisorLoader must not load when disabled");
        assertFalse(NvtxLoader.isLoaded(), "NvtxLoader must not load when disabled");

        assertFalse(VtuneLoader.isActive(), "VtuneLoader must not be active when disabled");
        assertFalse(AdvisorLoader.isActive(), "AdvisorLoader must not be active when disabled");
        assertFalse(NvtxLoader.isActive(), "NvtxLoader must not be active when disabled");

        assertFalse(VtuneLoader.isAvailable(), "VtuneLoader.isAvailable() must be false when disabled");
        assertFalse(AdvisorLoader.isAvailable(), "AdvisorLoader.isAvailable() must be false when disabled");
        assertFalse(NvtxLoader.isAvailable(), "NvtxLoader.isAvailable() must be false when disabled");
    }

    private static void testFlagEvaluationMatrix() {
        // Unset
        assertFalse(VtuneLoader.evaluateFlag(null, null), "vtune null/null");
        assertFalse(AdvisorLoader.evaluateFlag(null, null), "advisor null/null");
        assertFalse(NvtxLoader.evaluateFlag(null, null), "nvtx null/null");

        // Bare -D flags (empty string)
        assertTrue(VtuneLoader.evaluateFlag("", null), "vtune bare module flag");
        assertTrue(AdvisorLoader.evaluateFlag(null, ""), "advisor bare profile flag");

        // Truthy & falsy toggles
        for (String t : List.of("true", "TRUE", "1", "yes", "on", "all", "enabled", " true ")) {
            assertTrue(VtuneLoader.evaluateFlag(t, null), "vtune truthy: " + t);
            assertTrue(NvtxLoader.evaluateFlag(null, t), "nvtx master truthy: " + t);
        }
        for (String f : List.of("false", "FALSE", "0", "no", "off", "none", "disabled", "bogus")) {
            assertFalse(VtuneLoader.evaluateFlag(f, null), "vtune falsy: " + f);
            assertFalse(AdvisorLoader.evaluateFlag(null, f), "advisor master falsy: " + f);
        }

        // Selective comma/semicolon/space lists & exclusions in jz.profile
        assertTrue(VtuneLoader.evaluateFlag(null, "vtune,nvtx"), "vtune in vtune,nvtx");
        assertFalse(AdvisorLoader.evaluateFlag(null, "vtune,nvtx"), "advisor not in vtune,nvtx");
        assertTrue(NvtxLoader.evaluateFlag(null, "vtune,nvtx"), "nvtx in vtune,nvtx");
        assertTrue(AdvisorLoader.evaluateFlag(null, "advisor; vtune"), "advisor in semi list");
        assertTrue(VtuneLoader.evaluateFlag(null, "all,-advisor"), "vtune in all,-advisor");
        assertFalse(AdvisorLoader.evaluateFlag(null, "all,-advisor"), "advisor excluded by all,-advisor");
        assertTrue(NvtxLoader.evaluateFlag(null, "all,-advisor"), "nvtx in all,-advisor");
        assertFalse(VtuneLoader.evaluateFlag(null, "vtune,nvtx,-vtune"), "vtune excluded after enable");
        assertFalse(VtuneLoader.evaluateFlag(null, "all,!vtune"), "vtune excluded with !");

        // Module override precedence over master profile
        assertFalse(AdvisorLoader.evaluateFlag("false", "true"), "module false overrides master true");
        assertTrue(VtuneLoader.evaluateFlag("true", "false"), "module true overrides master false");
    }

    private static void testSubprocessJvmFlags() {
        String javaExe = ProcessHandle.current().info().command()
                .orElse("C:\\Program Files\\Java\\jdk-25\\bin\\java.exe");
        String cp = System.getProperty("java.class.path");

        String outAll = runProbe(javaExe, cp, "-Djz.profile=true");
        assertEquals("PROBE:true:true:true:true:true:true:true:true:true", outAll, "jz.profile=true probe");

        String outSelective = runProbe(javaExe, cp, "-Djz.profile=vtune,nvtx", "-Djingzero.vtune=false");
        assertEquals("PROBE:false:false:true:false:false:true:false:false:true", outSelective, "selective + override probe");

        String outSingle = runProbe(javaExe, cp, "-Djingzero.advisor.enabled=true");
        assertEquals("PROBE:false:true:false:false:true:false:false:true:false", outSingle, "advisor-only probe");

        String outExcluded = runProbe(javaExe, cp, "-Djz.profile=all,-advisor", "-Djz.vtune.enabled=false");
        assertEquals("PROBE:false:false:true:false:false:true:false:false:true", outExcluded, "all,-advisor + jz.vtune.enabled=false probe");

        String outProfileEnabled = runProbe(javaExe, cp, "-Djz.profile.enabled=true", "-Djz.nvtx.enabled=false");
        assertEquals("PROBE:true:true:false:true:true:false:true:true:false", outProfileEnabled, "jz.profile.enabled + jz.nvtx.enabled=false probe");
    }

    private static String runProbe(String javaExe, String cp, String... jvmProps) {
        try {
            var cmd = new java.util.ArrayList<String>();
            cmd.add(javaExe);
            cmd.add("--enable-preview");
            cmd.add("--enable-native-access=ALL-UNNAMED");
            cmd.addAll(List.of(jvmProps));
            cmd.add("-cp");
            cmd.add(cp);
            cmd.add(ProfilingModulesVerificationTest.class.getName());
            cmd.add("--probe");

            Process proc = new ProcessBuilder(cmd).redirectErrorStream(true).start();
            String output = new String(proc.getInputStream().readAllBytes()).trim();
            int exit = proc.waitFor();
            if (exit != 0) {
                throw new AssertionError("Child JVM exited with " + exit + ":\n" + output);
            }
            for (String line : output.split("\\R")) {
                if (line.startsWith("PROBE:")) {
                    return line.trim();
                }
            }
            throw new AssertionError("Missing PROBE line in child output:\n" + output);
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    @VtuneTask(name = "AnnotationCheck")
    @VtuneFrame
    @VtuneCounter(name = "Checks")
    @VtuneThreadSafe
    @IttMetadata(key = "suite")
    @AdvisorSite(name = "SiteCheck")
    @AdvisorTask(name = "TaskCheck")
    @AdvisorLock
    @AdvisorMemoryAccess
    @AdvisorVectorize
    @AdvisorCollectionDisabled
    @NvtxRange(name = "RangeCheck")
    @NvtxMark(message = "MarkCheck")
    @NvtxCategory(id = 1, name = "Test")
    @NvtxPayload(schemaId = 42L)
    @NvtxCounter(name = "CounterCheck")
    private static void testAnnotations() {
        List<Class<? extends java.lang.annotation.Annotation>> anns = List.of(
                VtuneDomain.class, VtuneTask.class, VtuneFrame.class, VtuneCounter.class, VtuneThreadSafe.class, IttMetadata.class,
                AdvisorSite.class, AdvisorTask.class, AdvisorLock.class, AdvisorMemoryAccess.class, AdvisorVectorize.class, AdvisorCollectionDisabled.class,
                NvtxDomain.class, NvtxRange.class, NvtxMark.class, NvtxCategory.class, NvtxPayload.class, NvtxCounter.class
        );
        for (Class<? extends java.lang.annotation.Annotation> ann : anns) {
            Retention r = ann.getAnnotation(Retention.class);
            assertTrue(r != null && r.value() == RetentionPolicy.RUNTIME, ann.getSimpleName() + " must have RUNTIME retention");
            assertTrue(ann.isAnnotationPresent(Documented.class), ann.getSimpleName() + " must be @Documented");
        }
        assertTrue(ProfilingModulesVerificationTest.class.isAnnotationPresent(VtuneDomain.class), "VtuneDomain present");
        assertTrue(ProfilingModulesVerificationTest.class.isAnnotationPresent(NvtxDomain.class), "NvtxDomain present");
    }

    private static void testExceptions() {
        assertTrue(new VtuneCollectorException("c") instanceof JingZeroException, "VtuneCollectorException base");
        assertTrue(new VtuneTaskException("t") instanceof VtuneException, "VtuneTaskException base");
        assertTrue(new VtuneCounterException("cnt") instanceof VtuneException, "VtuneCounterException base");
        assertTrue(new VtuneJitNotifyException("jit") instanceof VtuneException, "VtuneJitNotifyException base");

        assertTrue(new AdvisorTaskException("t") instanceof AdvisorException, "AdvisorTaskException base");
        assertTrue(new AdvisorAnnotationException("a") instanceof AdvisorException, "AdvisorAnnotationException base");
        assertTrue(new AdvisorCollectorException("c") instanceof AdvisorException, "AdvisorCollectorException base");
        assertTrue(new AdvisorMemoryModelException("m") instanceof AdvisorException, "AdvisorMemoryModelException base");

        NvtxException nvtxBase = new NvtxException("fail");
        assertTrue(nvtxBase.getNativeErrorCode() == Nvtx.NVTX_FAIL(), "NvtxException default code must be NVTX_FAIL (1), not NVTX_SUCCESS (0)");
        assertTrue(new NvtxPayloadException("p") instanceof NvtxException, "NvtxPayloadException base");
        assertTrue(new NvtxCounterException("c") instanceof NvtxException, "NvtxCounterException base");

        VtuneException.checkCollectionState(VTune.__itt_collection_init_successful(), "ok");
        AdvisorException.checkCollectionState(Advisor.__itt_collection_collector_exists(), "ok");
        NvtxException.checkInit(Nvtx.NVTX_SUCCESS(), "ok");

        expectThrows(VtuneDomainException.class, () -> VtuneException.checkDomain(MemorySegment.NULL, "d"));
        expectThrows(VtuneTaskException.class, () -> VtuneException.checkTaskHandle(MemorySegment.NULL, "t"));
        expectThrows(VtuneCollectorException.class, () -> VtuneException.checkCollectionState(VTune.__itt_collection_init_fail(), "fail"));

        expectThrows(AdvisorSiteException.class, () -> AdvisorException.checkSite(MemorySegment.NULL, "s"));
        expectThrows(AdvisorAnnotationException.class, () -> AdvisorException.checkAnnotationRoutines(MemorySegment.NULL, "r"));
        expectThrows(AdvisorCollectorException.class, () -> AdvisorException.checkCollectionState(Advisor.__itt_collection_collector_absent(), "absent"));

        expectThrows(NvtxDomainException.class, () -> NvtxException.checkDomain(MemorySegment.NULL, "d"));
        expectThrows(NvtxRangeException.class, () -> NvtxException.checkRangeId(0L, "r"));
        expectThrows(NvtxInitializationException.class, () -> NvtxException.checkInit(Nvtx.NVTX_ERR_NO_INJECTION_LIBRARY_AVAILABLE(), "no_inj"));
    }

    private static void testTypesAndCallbacks() {
        assertTrue(__itt_domain.layout().byteSize() > 0, "__itt_domain layout");
        assertTrue(__annotate_routines.layout().byteSize() > 0, "__annotate_routines layout");
        assertTrue(nvtxEventAttributes_t.layout().byteSize() == nvtxEventAttributes_v2.layout().byteSize(), "nvtxEventAttributes layout");
        try (Arena arena = Arena.ofConfined()) {
            MemorySegment cb1 = __itt_get_clock_info_fn.allocate((info, data) -> {
            }, arena);
            assertTrue(cb1.address() != 0L, "__itt_get_clock_info_fn stub");

            MemorySegment cb2 = __annotate_site_beginA_t.allocate(name -> {
            }, arena);
            assertTrue(cb2.address() != 0L, "__annotate_site_beginA_t stub");

            MemorySegment cb3 = NvtxFunctionPointer.allocate(() -> {
            }, arena);
            assertTrue(cb3.address() != 0L, "NvtxFunctionPointer stub");

            MemorySegment cb4 = nvtxTimerSource$timestampProviderFn.allocate(() -> 123L, arena);
            assertTrue(cb4.address() != 0L, "nvtxTimerSource$timestampProviderFn stub");
        }
    }

    private static void testNativeForceLoadAndDowncalls() {
        VtuneLoader.forceLoad();
        AdvisorLoader.forceLoad();
        NvtxLoader.forceLoad();

        assertTrue(VtuneLoader.isLoaded(), "VtuneLoader.isLoaded after forceLoad");
        assertTrue(AdvisorLoader.isLoaded(), "AdvisorLoader.isLoaded after forceLoad");
        assertTrue(NvtxLoader.isLoaded(), "NvtxLoader.isLoaded after forceLoad");

        assertTrue(VtuneLoader.getLoadedPath() != null && Files.isRegularFile(VtuneLoader.getLoadedPath()), "vtune path exists");
        assertTrue(AdvisorLoader.getLoadedPath() != null && Files.isRegularFile(AdvisorLoader.getLoadedPath()), "advisor path exists");
        assertTrue(NvtxLoader.getLoadedPath() != null && Files.isRegularFile(NvtxLoader.getLoadedPath()), "nvtx path exists");

        try (Arena arena = Arena.ofConfined()) {
            // VTune ITT + JIT downcalls (returns NULL/no-op when VTune collector is not attached)
            MemorySegment vDomain = vtune_h.__itt_domain_createA(arena.allocateFrom("JingZeroVTuneTest"));
            MemorySegment vTask = VTune.__itt_string_handle_createA(arena.allocateFrom("VerifyTask"));
            MemorySegment nullId = __itt_id.allocate(arena);
            VTune.__itt_task_begin(vDomain, nullId, nullId, vTask);
            VTune.__itt_task_end(vDomain);
            VTune.__itt_counter_createA(arena.allocateFrom("VerifyCounter"), arena.allocateFrom("JingZeroVTuneTest"));
            VTune.__itt_get_timestamp();
            VTune.__itt_get_collection_state();
            VTune.iJIT_IsProfilingActive();
            assertTrue(VTune.iJIT_GetNewMethodID() > 0, "iJIT_GetNewMethodID must return positive id");
            assertTrue(VtuneException.isNativeAvailable(), "VtuneException.isNativeAvailable");
            assertTrue(AdvisorException.isNativeAvailable(), "AdvisorException.isNativeAvailable");
            assertTrue(NvtxException.isNativeAvailable(), "NvtxException.isNativeAvailable");

            // Advisor ITT downcalls
            advisor_h.__itt_domain_createA(arena.allocateFrom("JingZeroAdvisorTest"));
            Advisor.__itt_get_timestamp();
            Advisor.__itt_get_collection_state();

            // NVTX3 downcalls (returns NULL/no-op when Nsight collector is not attached)
            MemorySegment nDomain = nvtx_h.nvtxDomainCreateA(arena.allocateFrom("JingZeroNvtxTest"));
            Nvtx.nvtxDomainIsEnabled(nDomain);
            Nvtx.nvtxRangePushA(arena.allocateFrom("VerifyRange"));
            Nvtx.nvtxMarkA(arena.allocateFrom("VerifyMark"));
            Nvtx.nvtxRangePop();

            MemorySegment attrs = nvtxEventAttributes_v2.allocate(arena);
            nvtxEventAttributes_v2.version(attrs, (short) Nvtx.NVTX_VERSION());
            nvtxEventAttributes_v2.size(attrs, (short) nvtxEventAttributes_v2.layout().byteSize());
            nvtxEventAttributes_v2.colorType(attrs, Nvtx.NVTX_COLOR_ARGB());
            nvtxEventAttributes_v2.color(attrs, 0xFF76B900);
            nvtxEventAttributes_v2.messageType(attrs, Nvtx.NVTX_MESSAGE_TYPE_ASCII());
            nvtxMessageValue_t.ascii(nvtxEventAttributes_v2.message(attrs), arena.allocateFrom("VerifyExRange"));
            Nvtx.nvtxRangePushEx(attrs);
            Nvtx.nvtxMarkEx(attrs);
            Nvtx.nvtxRangePop();

            Nvtx.nvtxDomainDestroy(nDomain);
        }
    }

    private static void test(String name, Runnable r) {
        try {
            r.run();
            System.out.println("  [PASS] " + name);
            passed++;
        } catch (Throwable t) {
            System.err.println("  [FAIL] " + name + " -> " + t);
            t.printStackTrace(System.err);
            failed++;
        }
    }

    private static void assertTrue(boolean cond, String msg) {
        if (!cond) throw new AssertionError("Expected true: " + msg);
    }

    private static void assertFalse(boolean cond, String msg) {
        if (cond) throw new AssertionError("Expected false: " + msg);
    }

    private static void assertEquals(String expected, String actual, String msg) {
        if (!expected.equals(actual)) {
            throw new AssertionError(msg + " -> expected=[" + expected + "] actual=[" + actual + "]");
        }
    }

    private static void expectThrows(Class<? extends Throwable> type, Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            if (type.isInstance(t)) return;
            throw new AssertionError("Expected " + type.getSimpleName() + " but got " + t.getClass().getSimpleName(), t);
        }
        throw new AssertionError("Expected " + type.getSimpleName() + " to be thrown, but nothing was thrown");
    }
}
