/*
 * JZ Native JVM Manipulator — Opaque Handler-Only Header
 *
 * Exposes only the JNI method signatures and JVMTI agent entry points.
 * All implementation details are hidden in the .cpp file.
 */

#ifndef JZ_NATIVE_JVM_MANIPULATOR_HPP
#define JZ_NATIVE_JVM_MANIPULATOR_HPP

#include <jni.h>

// === Opaque forward declarations ===
struct JZManipulatorContext;
struct JZTBBThreadReshaper;
struct JZBytecodeTransformer;
struct JZTelemetryCollector;

// === JVMTI Agent Entry Points ===
// Must use extern "C" to match jvmti.h linkage requirements
extern "C" {
// Called when JVM loads the agent via -agentlib:jz_jvm_manipulator
JNIEXPORT jint JNICALL Agent_OnLoad(JavaVM* vm, char* options, void* reserved);

// Called when agent is attached at runtime via VirtualMachine.attach()
JNIEXPORT jint JNICALL Agent_OnAttach(JavaVM* vm, char* options, void* reserved);

// Called when agent is unloaded
JNIEXPORT void JNICALL Agent_OnUnload(JavaVM* vm);
}

// === JNI Methods — TBB Thread Reshaping ===
JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_threading_TbbThreadingBridge_initNativeTBB
  (JNIEnv* env, jclass clazz, jint pCores, jint eCores);

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_threading_TbbThreadingBridge_syncTBBAtSafepoint
  (JNIEnv* env, jclass clazz);

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_threading_TbbThreadingBridge_setThreadPriority
  (JNIEnv* env, jclass clazz, jlong threadId, jint priority);

// === JNI Methods — Bytecode Transformation ===
JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_JingZero_installBytecodeTransformer
  (JNIEnv* env, jclass clazz, jobjectArray classPatterns);

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_JingZero_removeBytecodeTransformer
  (JNIEnv* env, jclass clazz);

// === JNI Methods — JVM Telemetry ===
JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_JingZero_startTelemetry
  (JNIEnv* env, jclass clazz, jlong intervalMs);

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_JingZero_stopTelemetry
  (JNIEnv* env, jclass clazz);

JNIEXPORT jlongArray JNICALL
Java_net_chiretallyn_jing_zero_JingZero_getTelemetrySnapshot
  (JNIEnv* env, jclass clazz);

// === JNI Methods — Off-Heap Memory ===
JNIEXPORT jlong JNICALL
Java_net_chiretallyn_jing_zero_memory_JZMemoryEngine_allocateOffHeap
  (JNIEnv* env, jclass clazz, jlong size);

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_memory_JZMemoryEngine_freeOffHeap
  (JNIEnv* env, jclass clazz, jlong pointer);

JNIEXPORT void JNICALL
Java_net_chiretallyn_jing_zero_memory_JZMemoryEngine_trackDirectBuffer
  (JNIEnv* env, jclass clazz, jobject buffer, jlong size);

#endif // JZ_NATIVE_JVM_MANIPULATOR_HPP
