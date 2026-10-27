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

// TBB headers — mandatory dependency, always available
#include <oneapi/tbb/task_arena.h>
#include <oneapi/tbb/global_control.h>
#include <oneapi/tbb/scalable_allocator.h>

// === JVMTI Error Check Macro (for Agent_OnLoad/OnAttach which return jint) ===
// Usage: JVMTI_ERROR_CHECK(jvmti->SomeCall(...))
// Note: Inlined in Agent_OnLoad/OnAttach since macro 'return' doesn't work in lambdas

// === Opaque implementation structs ===

struct JZManipulatorContext {
    JavaVM* jvm = nullptr;
    jvmtiEnv* jvmti = nullptr;
    std::mutex lock;

    // TBB thread reshaping
    jint pCores = 0;
    jint eCores = 0;
    std::unique_ptr<oneapi::tbb::task_arena> pCoreArena;
    std::unique_ptr<oneapi::tbb::task_arena> eCoreArena;

    // Telemetry
    std::atomic<bool> telemetryRunning{false};
    std::thread telemetryThread;
    jlong telemetryIntervalMs = 10;

    // Bytecode transformer
    std::vector<std::string> classPatterns;
    std::atomic<bool> transformerActive{false};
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
OnThreadStart(jvmtiEnv* jvmti, JNIEnv* jni, jthread thread) {
    // New JVM thread started — can be reshaped into TBB arena
    // (Deferred to VMInit for batch processing)
}

static void JNICALL
OnThreadEnd(jvmtiEnv* jvmti, JNIEnv* jni, jthread thread) {
    // JVM thread ended — cleanup if needed
}

static void JNICALL
OnClassLoad(jvmtiEnv* jvmti, JNIEnv* jni, jobject loader, jclass klass) {
    if (!gContext || !gContext->transformerActive.load()) return;

    // Get class name and check against patterns
    char* className = nullptr;
    jvmtiError err = jvmti->GetClassSignature(klass, &className, nullptr);
    if (err != JVMTI_ERROR_NONE || className == nullptr) return;

    // Transform if pattern matches (implementation in JZBytecodeTransformer)
    // Note: ClassLoad is called before class is linked; for transformation,
    // use ClassFileLoadHook capability instead
    jvmti->Deallocate((unsigned char*)className);
}

static void JNICALL
OnGarbageCollectionFinish(jvmtiEnv* jvmti) {
    // GC finished — can sync TBB threads at safepoint
    if (gContext) {
        JZTBBThreadReshaper::syncAtSafepoint(gContext.get(), jvmti);
    }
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
    callbacks.ThreadStart = OnThreadStart;
    callbacks.ThreadEnd = OnThreadEnd;
    callbacks.ClassLoad = OnClassLoad;
    callbacks.GarbageCollectionFinish = OnGarbageCollectionFinish;
    {
        jvmtiError err = jvmti->SetEventCallbacks(&callbacks, (jint)sizeof(callbacks));
        if (err != JVMTI_ERROR_NONE) {
            return err;
        }
    }

    // Enable events
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_VM_INIT, nullptr);
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_THREAD_START, nullptr);
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_THREAD_END, nullptr);
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_CLASS_LOAD, nullptr);
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_GARBAGE_COLLECTION_FINISH, nullptr);

    gContext->jvmti = jvmti;

    // Parse options (if any)
    if (options != nullptr && strlen(options) > 0) {
        // Format: "pCores=6,eCores=8,telemetry=10"
        char* optStr = strdup(options);
        char* token = strtok(optStr, ",");
        while (token) {
            char* eq = strchr(token, '=');
            if (eq) {
                *eq = '\0';
                const char* key = token;
                const char* value = eq + 1;

                if (strcmp(key, "pCores") == 0) {
                    gContext->pCores = atoi(value);
                } else if (strcmp(key, "eCores") == 0) {
                    gContext->eCores = atoi(value);
                } else if (strcmp(key, "telemetry") == 0) {
                    gContext->telemetryIntervalMs = atol(value);
                }
            }
            token = strtok(nullptr, ",");
        }
        free(optStr);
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
  (JNIEnv* env, jclass clazz, jint pCores, jint eCores) {
    if (!gContext) return;

    gContext->pCores = pCores;
    gContext->eCores = eCores;

    // Create TBB task arenas for P-cores and E-cores
    if (pCores > 0) {
        gContext->pCoreArena = std::make_unique<oneapi::tbb::task_arena>(pCores);
    }
    if (eCores > 0) {
        gContext->eCoreArena = std::make_unique<oneapi::tbb::task_arena>(eCores);
    }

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

    // Tag JVM threads for TBB arena assignment
    for (int i = 0; i < threadCount; i++) {
        jthread thread = threads[i];

        // Get thread info to determine type (GetThreadName is not available in JVMTI)
        // Using GetThreadInfo instead
        jvmtiThreadInfo threadInfo;
        jvmtiError err = jvmti->GetThreadInfo(thread, &threadInfo);
        if (err == JVMTI_ERROR_NONE && threadInfo.name != nullptr) {
            // P-cores for heavy threads (GC, JIT compiler)
            // E-cores for light threads (signal dispatcher, finalizer)
            bool isHeavy = (strstr(threadInfo.name, "GC") != nullptr ||
                           strstr(threadInfo.name, "Compiler") != nullptr ||
                           strstr(threadInfo.name, "C1") != nullptr ||
                           strstr(threadInfo.name, "C2") != nullptr);
            jvmti->Deallocate((unsigned char*)threadInfo.name);
        }
        jvmti->Deallocate((unsigned char*)&threadInfo);

        // In a full implementation, we would set thread affinity here
        // using platform-specific APIs (Windows: SetThreadAffinityMask)
        // For now, we just tag the thread for TBB task assignment
    }

    jvmti->Deallocate((unsigned char*)threads);
}

void JZTBBThreadReshaper::syncAtSafepoint(JZManipulatorContext* ctx, jvmtiEnv* jvmti) {
    // At safepoint, all JVM threads are stopped.
    // This is the ideal time to sync TBB tasks and reassign threads.
    // Implementation: barrier synchronization with TBB task arenas
}

void JZTBBThreadReshaper::setThreadPriority(JZManipulatorContext* ctx, jlong threadId, jint priority) {
    // Platform-specific thread priority setting
    // Windows: SetThreadPriority()
    // Linux: setpriority() or sched_setscheduler()
#ifdef _WIN32
    HANDLE handle = OpenThread(THREAD_SET_INFORMATION, FALSE, (DWORD)threadId);
    if (handle) {
        // Map Java priority (1-10) to Windows priority
        int winPriority = THREAD_PRIORITY_NORMAL;
        if (priority > 7) winPriority = THREAD_PRIORITY_HIGHEST;
        else if (priority > 4) winPriority = THREAD_PRIORITY_ABOVE_NORMAL;
        else if (priority < 3) winPriority = THREAD_PRIORITY_BELOW_NORMAL;
        SetThreadPriority(handle, winPriority);
        CloseHandle(handle);
    }
#endif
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

    // Enable ClassFileLoadHook for transformation
    jvmtiEventCallbacks callbacks;
    memset(&callbacks, 0, sizeof(callbacks));
    // ClassFileLoadHook would be registered here for actual transformation
    jvmti->SetEventCallbacks(&callbacks, (jint)sizeof(callbacks));
    jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_CLASS_FILE_LOAD_HOOK, nullptr);
}

void JZBytecodeTransformer::remove(JZManipulatorContext* ctx, jvmtiEnv* jvmti) {
    std::lock_guard<std::mutex> lock(ctx->lock);
    ctx->classPatterns.clear();
    ctx->transformerActive.store(false);

    jvmti->SetEventNotificationMode(JVMTI_DISABLE, JVMTI_EVENT_CLASS_FILE_LOAD_HOOK, nullptr);
}

bool JZBytecodeTransformer::shouldTransform(const char* className, JZManipulatorContext* ctx) {
    std::lock_guard<std::mutex> lock(ctx->lock);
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
            // Telemetry sampling loop — 10ms intervals
            // Collect CPU, memory, thread, GC metrics via JVMTI
            // Store in atomic variables for snapshot() to read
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
    // Return array: [cpuLoad, heapUsed, heapMax, threadCount, gcCount, gcTime, compiledMethodCount]
    jlong data[7];
    memset(data, 0, sizeof(data));

    // CPU load (via JVMTI — not directly available, use OS-specific API)
    // Placeholder: 0

    // Heap usage — use Java Management API via JNI instead of JVMTI
    // Placeholder: 0
    data[1] = 0; // heapUsed
    data[2] = 0; // heapMax

    // Thread count
    jint threadCount = 0;
    jthread* threads = nullptr;
    if (jvmti->GetAllThreads(&threadCount, &threads) == JVMTI_ERROR_NONE) {
        data[3] = threadCount;
        jvmti->Deallocate((unsigned char*)threads);
    }

    // GC info (placeholder — requires GC event callbacks)
    data[4] = 0; // gcCount
    data[5] = 0; // gcTime

    // Compiled methods — not available in JVMTI, use placeholder
    data[6] = 0; // compiledMethodCount

    jlongArray result = jni->NewLongArray(7);
    jni->SetLongArrayRegion(result, 0, 7, data);
    return result;
}
