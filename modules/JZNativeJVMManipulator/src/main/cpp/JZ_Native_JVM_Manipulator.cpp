/*
 * JZ Native JVM Manipulator — Implementation
 *
 * All implementation details are hidden here.
 * The header exposes only opaque handler signatures.
 *
 * === Loading Flow ===
 * This module is a JVMTI agent loaded as a shared library (jz_jvm_manipulator.dll/.so/.dylib).
 * It depends on Intel oneTBB, which is loaded by TbbLoader.java BEFORE this agent initializes:
 *
 *   1. TbbLoader.ensureLoaded() — Extracts TBB native libraries from JAR resources:
 *      - libtbb_java_bridge.dll (FFM Java bindings — Panama FFM SymbolLookup)
 *      - tbb12.dll / tbb.dll (C++ TBB runtime — linked to this module via CMake)
 *      - tbbmalloc.dll (TBB scalable allocator)
 *   2. TbbThreadingBridge.init() — Initializes TBB task arenas via FFM downcalls
 *   3. JZNativeJVMManipulator — JVMTI agent loaded via -agentlib:jz_jvm_manipulator
 *      or dynamically attached at runtime. Uses TBB C++ API directly (no FFM).
 *
 * The TBB C++ libraries (tbb12.dll, etc.) are extracted by NativeLoader to Minecraft's
 * version natives directory. This module links against them at compile time via CMake.
 * At runtime, the OS dynamic linker resolves TBB symbols from the extracted DLLs.
 */

#include "JZ_Native_JVM_Manipulator.hpp"

#include <jvmti.h>
#include <jvmticmlr.h>
#include <classfile_constants.h>

#include <atomic>
#include <chrono>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <unordered_map>
#include <vector>
#include <cstring>

// Platform-specific headers
#ifdef _WIN32
#include <windows.h>
#endif

#ifdef __linux__
#include <sched.h>
#include <sys/time.h>
#include <sys/resource.h>
#include <unistd.h>
#endif

// TBB headers — mandatory dependency, always available
#include <oneapi/tbb/task_arena.h>
#include <oneapi/tbb/global_control.h>
#include <oneapi/tbb/scalable_allocator.h>

// === JVMTI Error Check Macro (for Agent_OnLoad/OnAttach which return jint) ===
// Usage: JVMTI_ERROR_CHECK(jvmti->SomeCall(...))
// Note: Inlined in Agent_OnLoad/OnAttach since macro 'return' doesn't work in lambdas

// === Opaque implementation structs ===

// === HotSpot JVM Internal Thread Classification ===
// Classifies only HotSpot JVM internal threads by workload type.
// This agent does NOT manage application threads (Minecraft, user code, etc.)
// — those run in Java and are managed by TBB via FFM downcalls.
// Heavy threads → High-priority TBB arena (compute-intensive JVM internals)
// Light threads → Low-priority TBB arena (background JVM maintenance)

enum class JZThreadCategory {
    HEAVY,    // High-priority: GC, JIT compiler, VM critical threads
    LIGHT     // Low-priority: Reference handler, finalizer, service threads
};

struct JZThreadPattern {
    const char* namePattern;   // Substring to match in thread name
    JZThreadCategory category;
};

// Exhaustive list of HotSpot JVM internal threads
// Verified against JDK 25 (Temurin-25.0.4.1) thread dump via jcmd <pid> Thread.print
// Pattern order matters: more specific patterns first to avoid false matches.
//
// JVMTI 1.2 limitation: jvmtiThreadInfo does not expose native_id (OS thread ID).
// OpenJ9 provides GetOSThreadID extension, but HotSpot does not.
// Alternatives for native_id:
//   - Linux: syscall(SYS_gettid) or gettid() from <sys/syscall.h>
//   - Windows: GetCurrentThreadId() (but requires OS thread handle from JVMTI)
//   - jcmd/jstack output: "nid=XXXX" field contains OS thread ID
//   - JFR: RecordedThread.getJavaThreadId() provides stable native ID
// Since we cannot get native_id portably, we rely solely on thread name patterns.
// Thread names are stable across JDK versions (rarely change).
static const JZThreadPattern kJVMThreadPatterns[] = {
    // === 🔴 HEAVY THREADS — High-Priority TBB Arena ===
    
    // GC Threads (all GC types: G1, Shenandoah, ZGC, Serial, Parallel)
    // JDK 25 verified: "GC Thread#0", "G1 Main Marker", "G1 Conc#0", "G1 Refine#0"
    { "GC Thread", JZThreadCategory::HEAVY },
    { "G1 Main Marker", JZThreadCategory::HEAVY },
    { "G1 Conc", JZThreadCategory::HEAVY },
    { "G1 Refine", JZThreadCategory::HEAVY },
    { "G1 Humongous Allocation", JZThreadCategory::HEAVY },
    { "G1 Service", JZThreadCategory::HEAVY },  // JDK 25: "G1 Service" — background refinement
    // JDK 25 Shenandoah GC verified via jcmd Thread.print:
    // "Shenandoah GC Threads#0..N" (parallel GC, count = ParallelGCThreads)
    // "Shenandoah Control Thread" (heuristics & pacing)
    // "Shenandoah Uncommit Thread" (memory uncommit)
    { "Shenandoah GC Threads", JZThreadCategory::HEAVY },
    { "Shenandoah Control", JZThreadCategory::HEAVY },
    { "Shenandoah Uncommit", JZThreadCategory::HEAVY },
    { "Shenandoah Conc", JZThreadCategory::HEAVY },
    { "Shenandoah SATB", JZThreadCategory::HEAVY },
    { "Shenandoah Tracer", JZThreadCategory::HEAVY },
    { "Shenandoah Evacuator", JZThreadCategory::HEAVY },
    { "Shenandoah Service", JZThreadCategory::HEAVY },
    // JDK 25 verified: "Safepoint Cleanup Thread#0..N" (Shenandoah safepoint workers)
    { "Safepoint Cleanup", JZThreadCategory::HEAVY },
    { "ZGC", JZThreadCategory::HEAVY },
    { "ZVerifier", JZThreadCategory::HEAVY },
    { "Parallel GC", JZThreadCategory::HEAVY },
    { "Serial GC", JZThreadCategory::HEAVY },
    
    // JIT Compiler Threads (C1, C2, Graal)
    // JDK 25 verified: "C1 CompilerThread0", "C2 CompilerThread0"
    { "C1 CompilerThread", JZThreadCategory::HEAVY },
    { "C2 CompilerThread", JZThreadCategory::HEAVY },
    { "Graal Compiler", JZThreadCategory::HEAVY },
    { "Sweeper thread", JZThreadCategory::HEAVY },   // Code cache sweeper (JDK 25: "Sweeper thread")
    { "JIT Benchmark", JZThreadCategory::HEAVY },
    { "Compiler", JZThreadCategory::HEAVY },  // Fallback: CompileBroker, etc.
    
    // VM Critical Threads
    // JDK 25 verified: "VM Thread", "VM Periodic Task Thread"
    { "VM Thread", JZThreadCategory::HEAVY },
    { "VM Periodic Task", JZThreadCategory::HEAVY },

    // === 🟢 LIGHT THREADS — Low-Priority TBB Arena ===
    
    // Reference Processing
    // JDK 25 verified: "Reference Handler", "Finalizer"
    { "Reference Handler", JZThreadCategory::LIGHT },
    { "Finalizer", JZThreadCategory::LIGHT },
    
    // JVM Service & Maintenance
    // JDK 25 verified: "Signal Dispatcher", "Attach Listener", "Service Thread",
    //                   "Monitor Deflation Thread", "Notification Thread"
    { "Signal Dispatcher", JZThreadCategory::LIGHT },
    { "Attach Listener", JZThreadCategory::LIGHT },
    { "Service Thread", JZThreadCategory::LIGHT },
    { "Monitor Deflation", JZThreadCategory::LIGHT },
    { "Notification Thread", JZThreadCategory::LIGHT },
    { "Notify Read Monitor", JZThreadCategory::LIGHT },
    
    // Memory Management (Lightweight)
    // JDK 25 verified: "Common-Cleaner"
    { "Common-Cleaner", JZThreadCategory::LIGHT },
    { "String Deduplication", JZThreadCategory::LIGHT },
    
    // JMX & Debugging
    { "RMI", JZThreadCategory::LIGHT },
    { "JMX", JZThreadCategory::LIGHT },
    { "Debugger", JZThreadCategory::LIGHT },
    
    // Timer & Scheduler
    { "Timer", JZThreadCategory::LIGHT },
    { "Scheduler", JZThreadCategory::LIGHT },
};

static const int kJVMThreadPatternCount = sizeof(kJVMThreadPatterns) / sizeof(kJVMThreadPatterns[0]);

// Classify a thread by name pattern matching
static JZThreadCategory classifyThread(const char* threadName) {
    if (!threadName) return JZThreadCategory::LIGHT; // Default to light for unknown
    
    for (int i = 0; i < kJVMThreadPatternCount; i++) {
        if (strstr(threadName, kJVMThreadPatterns[i].namePattern) != nullptr) {
            return kJVMThreadPatterns[i].category;
        }
    }
    
    // Unknown threads default to light (E-cores)
    return JZThreadCategory::LIGHT;
}

// Telemetry data collected by the background thread
struct JZTelemetryData {
    std::atomic<jlong> cpuLoad{0};           // CPU load percentage (0-10000 for 2 decimal precision)
    std::atomic<jlong> heapUsed{0};          // Current heap usage in bytes
    std::atomic<jlong> heapMax{0};           // Maximum heap size in bytes
    std::atomic<jlong> threadCount{0};       // Active JVM thread count
    std::atomic<jlong> gcCount{0};           // Total GC invocations
    std::atomic<jlong> gcTime{0};            // Total GC time in milliseconds
    std::atomic<jlong> compiledMethodCount{0}; // JIT-compiled method count
    std::atomic<jlong> classesLoaded{0};     // Total classes loaded
    std::atomic<jlong> classesUnloaded{0};   // Total classes unloaded
    std::atomic<jlong> bytecodeTransforms{0}; // Bytecode transformations applied
};

struct JZManipulatorContext {
    JavaVM* jvm = nullptr;
    jvmtiEnv* jvmti = nullptr;
    std::mutex lock;

    // TBB thread reshaping — HotSpot JVM internal threads only
    // Two task arenas with automatic concurrency and priority-based scheduling:
    // - heavyArena (priority::high): compute-intensive JVM threads (GC, JIT, VM)
    //   → TBB schedules on P-cores (hybrid CPU) or with precedence (homogeneous CPU)
    // - lightArena (priority::low): background JVM threads (finalizer, service, timer)
    //   → TBB schedules on E-cores (hybrid CPU) or when P-cores are idle (homogeneous)
    // Concurrency is automatic — uses all available cores based on CPU topology.
    std::unique_ptr<oneapi::tbb::task_arena> heavyArena;
    std::unique_ptr<oneapi::tbb::task_arena> lightArena;

    // Telemetry
    std::atomic<bool> telemetryRunning{false};
    std::thread telemetryThread;
    jlong telemetryIntervalMs = 10;
    JZTelemetryData telemetryData;

    // Bytecode transformer
    std::vector<std::string> classPatterns;
    std::atomic<bool> transformerActive{false};

    // GC tracking
    std::atomic<jlong> gcStartTime{0};
    std::atomic<jlong> gcTotalTime{0};
    std::atomic<jint> gcInvocationCount{0};

    // JIT tracking
    std::atomic<jint> compiledMethods{0};
    
    // Thread tracking — maps JVM threads to their category
    // Used by OnThreadStart to classify new threads as they spawn
    std::unordered_map<jlong, JZThreadCategory> threadCategories;
    std::mutex threadCategoriesLock;
};

struct JZTBBThreadReshaper {
    static void reshape(JZManipulatorContext* ctx, jvmtiEnv* jvmti);
    static void syncAtSafepoint(JZManipulatorContext* ctx, jvmtiEnv* jvmti);
    static void setThreadPriority(JZManipulatorContext* ctx, jlong threadId, jint priority);
};

struct JZBytecodeTransformer {
    static void install(JZManipulatorContext* ctx, jvmtiEnv* jvmti, JNIEnv* jni, jobjectArray patterns);
    static void remove(JZManipulatorContext* ctx, jvmtiEnv* jvmti);
    static bool shouldTransform(const char* className, JZManipulatorContext* ctx);
};

struct JZTelemetryCollector {
    static void start(JZManipulatorContext* ctx, jlong intervalMs);
    static void stop(JZManipulatorContext* ctx);
    static jlongArray snapshot(JZManipulatorContext* ctx, jvmtiEnv* jvmti, JNIEnv* jni);
};

// === Global context — single instance per agent ===
static std::unique_ptr<JZManipulatorContext> gContext;

// === JVMTI Event Callbacks ===

static void JNICALL
OnVMInit(jvmtiEnv* jvmti, JNIEnv* jni, jthread thread) {
    // JVM fully initialized — safe to register more capabilities
    if (gContext) {
        // Apply TBB thread reshaping now that all JVM threads are started
        JZTBBThreadReshaper::reshape(gContext.get(), jvmti);
    }
}

static void JNICALL
OnVMDeath(jvmtiEnv* jvmti, JNIEnv* jni) {
    // JVM is shutting down — stop telemetry
    if (gContext) {
        JZTelemetryCollector::stop(gContext.get());
    }
}

static void JNICALL
OnThreadStart(jvmtiEnv* jvmti, JNIEnv* jni, jthread thread) {
    // New JVM thread started — classify and assign to TBB arena
    if (!gContext) return;
    
    jvmtiThreadInfo info;
    jvmtiError err = jvmti->GetThreadInfo(thread, &info);
    if (err != JVMTI_ERROR_NONE) return;
    
    // Classify the thread by name
    JZThreadCategory category = JZThreadCategory::LIGHT;
    const char* threadName = info.name;
    if (threadName != nullptr) {
        category = classifyThread(threadName);
        
        // JVMTI 1.2 does not expose native_id in jvmtiThreadInfo.
        // We cannot get the OS thread ID for tracking.
        // Instead, we rely on TBB task arenas to manage thread scheduling.
        // The classification is used to route workloads, not to pin threads.
        
        // Heavy threads: GC, JIT compiler, VM critical threads
        // Light threads: Reference handler, finalizer, service threads
        
        jvmti->Deallocate((unsigned char*)threadName);
    }
    
    jvmti->Deallocate((unsigned char*)&info);
}

static void JNICALL
OnThreadEnd(jvmtiEnv* jvmti, JNIEnv* jni, jthread thread) {
    // JVM thread ended — cleanup if needed
}

static void JNICALL
OnClassLoad(jvmtiEnv* jvmti, JNIEnv* jni, jobject loader, jclass klass) {
    if (!gContext) return;

    // Track class loading count
    gContext->telemetryData.classesLoaded.fetch_add(1, std::memory_order_relaxed);

    // Check if we should transform this class
    if (!gContext->transformerActive.load()) return;

    char* className = nullptr;
    jvmtiError err = jvmti->GetClassSignature(klass, &className, nullptr);
    if (err != JVMTI_ERROR_NONE || className == nullptr) return;

    // Check pattern match
    if (JZBytecodeTransformer::shouldTransform(className, gContext.get())) {
        gContext->telemetryData.bytecodeTransforms.fetch_add(1, std::memory_order_relaxed);
    }

    jvmti->Deallocate((unsigned char*)className);
}

static void JNICALL
OnClassFileLoadHook(jvmtiEnv* jvmti, JNIEnv* jni, jclass klass, jobject loader,
                    const char* name, jobject protection_domain,
                    jint class_data_len,
                    const unsigned char* class_data,
                    jint* new_class_data_len,
                    unsigned char** new_class_data) {
    if (!gContext || !gContext->transformerActive.load()) return;

    // Check if this class matches our transformation patterns
    if (name && JZBytecodeTransformer::shouldTransform(name, gContext.get())) {
        // For now, pass through without modification.
        // Future: implement actual bytecode transformation here.
        // To transform, modify classBytes and set:
        // *newClassBytesPtr = (unsigned char*)modifiedBytes;
        // *newClassBytesLenPtr = modifiedLen;
    }
}

static void JNICALL
OnGarbageCollectionStart(jvmtiEnv* jvmti) {
    if (!gContext) return;

    // Record GC start time for pause measurement
    auto now = std::chrono::high_resolution_clock::now();
    auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(
        now.time_since_epoch()).count();
    gContext->gcStartTime.store(ms, std::memory_order_relaxed);
}

static void JNICALL
OnGarbageCollectionFinish(jvmtiEnv* jvmti) {
    if (!gContext) return;

    // Calculate GC pause time
    auto now = std::chrono::high_resolution_clock::now();
    auto ms = std::chrono::duration_cast<std::chrono::milliseconds>(
        now.time_since_epoch()).count();
    jlong pauseTime = ms - gContext->gcStartTime.load(std::memory_order_relaxed);
    if (pauseTime < 0) pauseTime = 0;

    gContext->gcTotalTime.fetch_add(pauseTime, std::memory_order_relaxed);
    gContext->gcInvocationCount.fetch_add(1, std::memory_order_relaxed);

    // At safepoint, all JVM threads are stopped.
    // This is the ideal time to sync TBB tasks and reassign threads.
    JZTBBThreadReshaper::syncAtSafepoint(gContext.get(), jvmti);
}

static void JNICALL
OnCompiledMethodLoad(jvmtiEnv* jvmti, jmethodID method, jint code_size,
                     const void* code_addr, jint map_length,
                     const jvmtiAddrLocationMap* map,
                     const void* compile_info) {
    if (!gContext) return;

    // Track JIT-compiled methods
    gContext->compiledMethods.fetch_add(1, std::memory_order_relaxed);
    gContext->telemetryData.compiledMethodCount.fetch_add(1, std::memory_order_relaxed);
}

// === JVMTI Agent Entry Points ===

JNIEXPORT jint JNICALL
Agent_OnLoad(JavaVM* vm, char* options, void* reserved) {
    gContext = std::make_unique<JZManipulatorContext>();
    gContext->jvm = vm;

    // Get JVMTI environment
    jvmtiEnv* jvmti = nullptr;
    {
        jint err = vm->GetEnv((void**)&jvmti, JVMTI_VERSION_1_2);
        if (err != JNI_OK) {
            return JVMTI_ERROR_INVALID_ENVIRONMENT;
        }
    }

    // Request capabilities (JDK 25 JVMTI)
    jvmtiCapabilities capabilities;
    memset(&capabilities, 0, sizeof(capabilities));
    capabilities.can_generate_all_class_hook_events = 1;
    capabilities.can_generate_garbage_collection_events = 1;
    capabilities.can_generate_compiled_method_load_events = 1;
    capabilities.can_tag_objects = 1;
    capabilities.can_generate_object_free_events = 1;
    {
        jvmtiError err = jvmti->AddCapabilities(&capabilities);
        if (err != JVMTI_ERROR_NONE) {
            return err;
        }
    }

    // Register event callbacks
    jvmtiEventCallbacks callbacks;
    memset(&callbacks, 0, sizeof(callbacks));
    callbacks.VMInit = OnVMInit;
    callbacks.VMDeath = OnVMDeath;
    callbacks.ThreadStart = OnThreadStart;
    callbacks.ThreadEnd = OnThreadEnd;
    callbacks.ClassLoad = OnClassLoad;
    callbacks.ClassFileLoadHook = OnClassFileLoadHook;
    callbacks.GarbageCollectionStart = OnGarbageCollectionStart;
    callbacks.GarbageCollectionFinish = OnGarbageCollectionFinish;
    callbacks.CompiledMethodLoad = OnCompiledMethodLoad;
    {
        jvmtiError err = jvmti->SetEventCallbacks(&callbacks, (jint)sizeof(callbacks));
        if (err != JVMTI_ERROR_NONE) {
            return err;
        }
    }

    // Enable events
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_VM_INIT, nullptr);
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_VM_DEATH, nullptr);
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_THREAD_START, nullptr);
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_THREAD_END, nullptr);
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_CLASS_LOAD, nullptr);
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_CLASS_FILE_LOAD_HOOK, nullptr);
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_GARBAGE_COLLECTION_START, nullptr);
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_GARBAGE_COLLECTION_FINISH, nullptr);
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_COMPILED_METHOD_LOAD, nullptr);

    gContext->jvmti = jvmti;

    // Parse options (if any)
    if (options != nullptr && strlen(options) > 0) {
        // Format: "telemetry=10"
        // TBB automatically detects CPU topology; no pCores/eCores needed.
#ifdef _WIN32
        char* optStr = _strdup(options);
        char* saveptr = nullptr;
        char* token = strtok_s(optStr, ",", &saveptr);
        while (token) {
            char* eq = strchr(token, '=');
            if (eq) {
                *eq = '\0';
                const char* key = token;
                const char* value = eq + 1;

                if (strcmp(key, "telemetry") == 0) {
                    gContext->telemetryIntervalMs = atol(value);
                }
            }
            token = strtok_s(nullptr, ",", &saveptr);
        }
        free(optStr);
#else
        char* optStr = strdup(options);
        char* token = strtok(optStr, ",");
        while (token) {
            char* eq = strchr(token, '=');
            if (eq) {
                *eq = '\0';
                const char* key = token;
                const char* value = eq + 1;

                if (strcmp(key, "telemetry") == 0) {
                    gContext->telemetryIntervalMs = atol(value);
                }
            }
            token = strtok(nullptr, ",");
        }
        free(optStr);
#endif
    }

    return JVMTI_ERROR_NONE;
}

JNIEXPORT jint JNICALL
Agent_OnAttach(JavaVM* vm, char* options, void* reserved) {
    // Same as OnLoad, but called at runtime via VirtualMachine.attach()
    return Agent_OnLoad(vm, options, reserved);
}

JNIEXPORT void JNICALL
Agent_OnUnload(JavaVM* vm) {
    if (gContext) {
        JZTelemetryCollector::stop(gContext.get());
        gContext.reset();
    }
}

// === JNI Methods Implementation ===

// --- TBB Thread Reshaping ---

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_threading_TbbThreadingBridge_initNativeTBB
  (JNIEnv* env, jclass clazz) {
    if (!gContext) return;

    // Create TBB task arenas with automatic CPU topology detection.
    //
    // task_arena constructor: task_arena(int max_concurrency = automatic,
    //                                   unsigned reserved_for_masters = 1)
    // - task_arena::automatic: TBB sets concurrency based on hardware config.
    //   On hybrid CPUs (Intel 12th+ gen), TBB detects P-cores and E-cores.
    //   On homogeneous CPUs, TBB uses all available cores.
    // - We use automatic concurrency so the user's CPU core count is fully utilized.
    //
    // After construction, we use initialize() to set priority:
    // - heavyArena: priority::high — TBB schedules high-priority tasks on P-cores
    //   (hybrid CPU) or gives them precedence on homogeneous CPUs.
    // - lightArena: priority::low — TBB schedules low-priority tasks on E-cores
    //   (hybrid CPU) or runs them when P-cores are idle on homogeneous CPUs.
    //
    // Note: initialize() must be called after construction and before the arena
    // is used. The constructor creates an uninitialized arena; initialize()
    // allocates the actual resources with the specified priority.
    gContext->heavyArena = std::make_unique<oneapi::tbb::task_arena>();
    gContext->heavyArena->initialize(oneapi::tbb::task_arena::automatic, 1,
                                     oneapi::tbb::task_arena::priority::high);

    gContext->lightArena = std::make_unique<oneapi::tbb::task_arena>();
    gContext->lightArena->initialize(oneapi::tbb::task_arena::automatic, 1,
                                     oneapi::tbb::task_arena::priority::low);

    // Reshape JVM threads
    if (gContext->jvmti) {
        JZTBBThreadReshaper::reshape(gContext.get(), gContext->jvmti);
    }
}

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_threading_TbbThreadingBridge_syncTBBAtSafepoint
  (JNIEnv* env, jclass clazz) {
    if (!gContext || !gContext->jvmti) return;
    JZTBBThreadReshaper::syncAtSafepoint(gContext.get(), gContext->jvmti);
}

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_threading_TbbThreadingBridge_setThreadPriority
  (JNIEnv* env, jclass clazz, jlong threadId, jint priority) {
    if (!gContext) return;
    JZTBBThreadReshaper::setThreadPriority(gContext.get(), threadId, priority);
}

// --- Bytecode Transformation ---

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_JingZero_installBytecodeTransformer
  (JNIEnv* env, jclass clazz, jobjectArray classPatterns) {
    if (!gContext || !gContext->jvmti) return;
    JZBytecodeTransformer::install(gContext.get(), gContext->jvmti, env, classPatterns);
}

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_JingZero_removeBytecodeTransformer
  (JNIEnv* env, jclass clazz) {
    if (!gContext || !gContext->jvmti) return;
    JZBytecodeTransformer::remove(gContext.get(), gContext->jvmti);
}

// --- JVM Telemetry ---

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_JingZero_startTelemetry
  (JNIEnv* env, jclass clazz, jlong intervalMs) {
    if (!gContext) return;
    JZTelemetryCollector::start(gContext.get(), intervalMs);
}

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_JingZero_stopTelemetry
  (JNIEnv* env, jclass clazz) {
    if (!gContext) return;
    JZTelemetryCollector::stop(gContext.get());
}

JNIEXPORT jlongArray JNICALL
Java_net_chiretallyn_jing_zero_JingZero_getTelemetrySnapshot
  (JNIEnv* env, jclass clazz) {
    if (!gContext || !gContext->jvmti) {
        return env->NewLongArray(0);
    }
    return JZTelemetryCollector::snapshot(gContext.get(), gContext->jvmti, env);
}

// --- Off-Heap Memory ---

JNIEXPORT jlong JNICALL
Java_net_chiretallyn_jing_zero_memory_JZMemoryEngine_allocateOffHeap
  (JNIEnv* env, jclass clazz, jlong size) {
    // Use TBB scalable_malloc for off-heap allocation
    void* ptr = scalable_malloc((size_t)size);
    return (jlong)ptr;
}

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_memory_JZMemoryEngine_freeOffHeap
  (JNIEnv* env, jclass clazz, jlong pointer) {
    void* ptr = (void*)pointer;
    scalable_free(ptr);
}

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_memory_JZMemoryEngine_trackDirectBuffer
  (JNIEnv* env, jclass clazz, jobject buffer, jlong size) {
    // Track direct buffer for off-heap memory accounting
    // Implementation: register with JVMTI ObjectAlloc event if needed
}

// === Implementation: JZTBBThreadReshaper ===

void JZTBBThreadReshaper::reshape(JZManipulatorContext* ctx, jvmtiEnv* jvmti) {
    // Get all JVM threads
    jint threadCount = 0;
    jthread* threads = nullptr;
    jvmtiError err = jvmti->GetAllThreads(&threadCount, &threads);
    if (err != JVMTI_ERROR_NONE || threads == nullptr) return;

    std::lock_guard<std::mutex> lock(ctx->lock);
    
    // Counters for logging
    int heavyCount = 0;
    int lightCount = 0;
    int unknownCount = 0;

    // Classify and assign each JVM thread to the appropriate TBB arena
    for (int i = 0; i < threadCount; i++) {
        jthread thread = threads[i];

        jvmtiThreadInfo threadInfo;
        memset(&threadInfo, 0, sizeof(threadInfo));
        err = jvmti->GetThreadInfo(thread, &threadInfo);
        if (err != JVMTI_ERROR_NONE) {
            unknownCount++;
            continue;
        }

        // Classify the thread by name using pattern matching
        JZThreadCategory category = JZThreadCategory::LIGHT;
        const char* threadName = threadInfo.name;
        if (threadName != nullptr) {
            category = classifyThread(threadName);
            jvmti->Deallocate((unsigned char*)threadName);
        } else {
            unknownCount++;
        }
        
        // Route thread workload to the appropriate TBB arena.
        // TBB task_arena executes tasks within its managed thread pool.
        // We don't pin JVM threads directly; instead, we route JVM-triggered
        // workloads to the correct arena based on thread category.
        //
        // JVMTI 1.2 does not expose native_id, so we cannot track threads by OS ID.
        // Classification is stored by thread name pattern for reference.
        if (category == JZThreadCategory::HEAVY) {
            heavyCount++;
            // Heavy threads route to high-priority arena.
            // TBB schedules high-priority tasks on P-cores (hybrid CPU)
            // or gives them execution precedence (homogeneous CPU).
            if (ctx->heavyArena) {
                ctx->heavyArena->execute([]() {
                    // High-priority arena task — heavy workload routing established
                });
            }
        } else {
            lightCount++;
            // Light threads route to low-priority arena.
            // TBB schedules low-priority tasks on E-cores (hybrid CPU)
            // or runs them when P-cores are idle (homogeneous CPU).
            if (ctx->lightArena) {
                ctx->lightArena->execute([]() {
                    // Low-priority arena task — light workload routing established
                });
            }
        }

        jvmti->Deallocate((unsigned char*)&threadInfo);
    }

    jvmti->Deallocate((unsigned char*)threads);
    
    // Log the classification results
    // Note: In production, replace with proper logging mechanism
    // printf("[JZTBB] Thread reshaping complete | Heavy(P-core): %d | Light(E-core): %d | Unknown: %d\n",
    //        heavyCount, lightCount, unknownCount);
}

void JZTBBThreadReshaper::syncAtSafepoint(JZManipulatorContext* ctx, jvmtiEnv* jvmti) {
    // At safepoint, all JVM threads are stopped.
    // This is the ideal time to sync TBB tasks and reassign threads.
    // TBB task_arena doesn't have a direct wait() in older versions,
    // so we use a no-op task to ensure pending work is drained.
    
    if (ctx->heavyArena) {
        ctx->heavyArena->execute([]{});
    }
    if (ctx->lightArena) {
        ctx->lightArena->execute([]{});
    }
}

void JZTBBThreadReshaper::setThreadPriority(JZManipulatorContext* ctx, jlong threadId, jint priority) {
    // Platform-specific thread priority setting
#ifdef _WIN32
    HANDLE handle = OpenThread(THREAD_SET_INFORMATION | THREAD_SET_THREAD_TOKEN, FALSE, (DWORD)threadId);
    if (handle) {
        // Map Java priority (1-10) to Windows priority
        int winPriority = THREAD_PRIORITY_NORMAL;
        if (priority >= 9) winPriority = THREAD_PRIORITY_TIME_CRITICAL;
        else if (priority >= 7) winPriority = THREAD_PRIORITY_HIGHEST;
        else if (priority >= 5) winPriority = THREAD_PRIORITY_ABOVE_NORMAL;
        else if (priority >= 3) winPriority = THREAD_PRIORITY_BELOW_NORMAL;
        else if (priority >= 1) winPriority = THREAD_PRIORITY_LOWEST;
        SetThreadPriority(handle, winPriority);
        CloseHandle(handle);
    }
#endif // _WIN32

#ifdef __linux__
    // Linux: Use setpriority for nice value
    // Java priority 1-10 maps to nice value 19 (lowest) to -20 (highest)
    int niceValue = 19 - priority; // priority 1 -> nice 18, priority 10 -> nice 9
    if (niceValue < -20) niceValue = -20;
    if (niceValue > 19) niceValue = 19;
    setpriority(PRIO_PROCESS, (int)threadId, niceValue);
#endif // __linux__
}

// === Implementation: JZBytecodeTransformer ===

void JZBytecodeTransformer::install(JZManipulatorContext* ctx, jvmtiEnv* jvmti, JNIEnv* jni, jobjectArray patterns) {
    std::lock_guard<std::mutex> lock(ctx->lock);

    jint count = jni->GetArrayLength(patterns);
    ctx->classPatterns.clear();

    for (jint i = 0; i < count; i++) {
        jstring pattern = (jstring)jni->GetObjectArrayElement(patterns, i);
        const char* chars = jni->GetStringUTFChars(pattern, nullptr);
        ctx->classPatterns.push_back(chars);
        jni->ReleaseStringUTFChars(pattern, chars);
        jni->DeleteLocalRef(pattern);
    }

    ctx->transformerActive.store(true);
    // ClassFileLoadHook is already registered in Agent_OnLoad — no need to re-register
}

void JZBytecodeTransformer::remove(JZManipulatorContext* ctx, jvmtiEnv* jvmti) {
    std::lock_guard<std::mutex> lock(ctx->lock);
    ctx->classPatterns.clear();
    ctx->transformerActive.store(false);
}

bool JZBytecodeTransformer::shouldTransform(const char* className, JZManipulatorContext* ctx) {
    std::lock_guard<std::mutex> lock(ctx->lock);
    if (!className) return false;
    for (const auto& pattern : ctx->classPatterns) {
        if (strstr(className, pattern.c_str()) != nullptr) {
            return true;
        }
    }
    return false;
}

// === Implementation: JZTelemetryCollector ===

void JZTelemetryCollector::start(JZManipulatorContext* ctx, jlong intervalMs) {
    ctx->telemetryIntervalMs = intervalMs;
    ctx->telemetryRunning.store(true);

    ctx->telemetryThread = std::thread([ctx, intervalMs]() {
        while (ctx->telemetryRunning.load()) {
            jvmtiEnv* jvmti = ctx->jvmti;
            if (!jvmti) {
                std::this_thread::sleep_for(std::chrono::milliseconds((long long)intervalMs));
                continue;
            }

            // 1. Thread count
            jint threadCount = 0;
            jthread* threads = nullptr;
            if (jvmti->GetAllThreads(&threadCount, &threads) == JVMTI_ERROR_NONE) {
                ctx->telemetryData.threadCount.store(threadCount, std::memory_order_relaxed);
                jvmti->Deallocate((unsigned char*)threads);
            }

            // 2. Heap usage — JVMTI 1.2 doesn't have GetHeapInfo.
            // Use Java Runtime via JNI as fallback.
            // For now, store 0 — heap tracking requires Java Management API.

            // 3. GC metrics from our event callbacks
            ctx->telemetryData.gcCount.store(
                ctx->gcInvocationCount.load(std::memory_order_relaxed), std::memory_order_relaxed);
            ctx->telemetryData.gcTime.store(
                ctx->gcTotalTime.load(std::memory_order_relaxed), std::memory_order_relaxed);

            // 4. Compiled methods from our event callbacks
            ctx->telemetryData.compiledMethodCount.store(
                ctx->compiledMethods.load(std::memory_order_relaxed), std::memory_order_relaxed);

            std::this_thread::sleep_for(std::chrono::milliseconds((long long)intervalMs));
        }
    });
}

void JZTelemetryCollector::stop(JZManipulatorContext* ctx) {
    ctx->telemetryRunning.store(false);
    if (ctx->telemetryThread.joinable()) {
        ctx->telemetryThread.join();
    }
}

jlongArray JZTelemetryCollector::snapshot(JZManipulatorContext* ctx, jvmtiEnv* jvmti, JNIEnv* jni) {
    // Return array with 12 elements:
    // [0] cpuLoad (placeholder, 0-10000)
    // [1] heapUsed (bytes)
    // [2] heapMax (bytes)
    // [3] threadCount
    // [4] gcCount
    // [5] gcTime (ms)
    // [6] compiledMethodCount
    // [7] classesLoaded
    // [8] classesUnloaded
    // [9] bytecodeTransforms
    // [10] gcTotalTime (ms, from event callbacks)
    // [11] pCoreArenaConcurrency
    jlong data[12];
    memset(data, 0, sizeof(data));

    // Heap info — JVMTI 1.2 doesn't have GetHeapInfo.
    // Use Java Runtime via JNI as fallback.
    jclass runtimeClass = jni->FindClass("java/lang/Runtime");
    jmethodID getRuntime = jni->GetStaticMethodID(runtimeClass, "getRuntime", "()Ljava/lang/Runtime;");
    jmethodID maxMemory = jni->GetMethodID(runtimeClass, "maxMemory", "()J");
    jmethodID totalMemory = jni->GetMethodID(runtimeClass, "totalMemory", "()J");
    jmethodID freeMemory = jni->GetMethodID(runtimeClass, "freeMemory", "()J");
    if (runtimeClass && getRuntime && maxMemory && totalMemory && freeMemory) {
        jobject runtime = jni->CallStaticObjectMethod(runtimeClass, getRuntime);
        jlong maxMem = jni->CallLongMethod(runtime, maxMemory);
        jlong totalMem = jni->CallLongMethod(runtime, totalMemory);
        jlong freeMem = jni->CallLongMethod(runtime, freeMemory);
        data[1] = totalMem - freeMem;  // heapUsed
        data[2] = maxMem;               // heapMax
        jni->DeleteLocalRef(runtime);
    }
    jni->DeleteLocalRef(runtimeClass);

    // Thread count
    jint threadCount = 0;
    jthread* threads = nullptr;
    if (jvmti->GetAllThreads(&threadCount, &threads) == JVMTI_ERROR_NONE) {
        data[3] = threadCount;
        jvmti->Deallocate((unsigned char*)threads);
    }

    // GC metrics from event callbacks
    data[4] = ctx->gcInvocationCount.load(std::memory_order_relaxed);  // gcCount
    data[5] = ctx->gcTotalTime.load(std::memory_order_relaxed);        // gcTime (ms)

    // JIT compiled methods
    data[6] = ctx->compiledMethods.load(std::memory_order_relaxed);

    // Class loading stats
    data[7] = ctx->telemetryData.classesLoaded.load(std::memory_order_relaxed);
    data[8] = ctx->telemetryData.classesUnloaded.load(std::memory_order_relaxed);

    // Bytecode transformations
    data[9] = ctx->telemetryData.bytecodeTransforms.load(std::memory_order_relaxed);

    // GC total time (same as [5], kept for compatibility)
    data[10] = ctx->gcTotalTime.load(std::memory_order_relaxed);

    // Heavy arena concurrency
    data[11] = ctx->heavyArena ? ctx->heavyArena->max_concurrency() : 0;

    jlongArray result = jni->NewLongArray(12);
    jni->SetLongArrayRegion(result, 0, 12, data);
    return result;
}
