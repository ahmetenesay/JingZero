/*
 * JZ Native JVM Manipulator — Pure Cross-Platform C++20 JVMTI Agent
 *
 * Loads at HotSpot startup (Agent_OnLoad) before Forge, ModLauncher, and Mixin:
 *   1. Replaces Forge's fmlearlydisplay DisplayWindow via JVMTI ClassFileLoadHook.
 *   2. Enforces runtime anti-tamper / retransform protection on JingZero's core security & AMSI classes.
 *   3. Inspects anonymous/in-memory defineClass bytecode buffers via Windows AMSI (amsi.dll) & C++20 heuristics.
 *   4. Monitors untrusted 3rd-party JNI NativeMethodBind registrations.
 */

#ifndef JZ_NATIVE_JVM_MANIPULATOR_HPP
#define JZ_NATIVE_JVM_MANIPULATOR_HPP

#include <jni.h>

extern "C" {
JNIEXPORT jint JNICALL Agent_OnLoad(JavaVM* vm, char* options, void* reserved);
JNIEXPORT jint JNICALL Agent_OnAttach(JavaVM* vm, char* options, void* reserved);
JNIEXPORT void JNICALL Agent_OnUnload(JavaVM* vm);

JNIEXPORT jboolean JNICALL Java_net_chiretallyn_jing_1zero_safety_security_RuntimeExecutionGuard_isJvmtiShieldActive(
    JNIEnv* env, jclass clazz);
JNIEXPORT jobjectArray JNICALL Java_net_chiretallyn_jing_1zero_safety_security_RuntimeExecutionGuard_pollNativeSecurityEvents(
    JNIEnv* env, jclass clazz);
}

#endif // JZ_NATIVE_JVM_MANIPULATOR_HPP
