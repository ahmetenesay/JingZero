/*
 * JZ Native JVM Manipulator — Pure JVMTI Class Replacement Agent
 *
 * Loads at HotSpot startup (Agent_OnLoad) before Forge, ModLauncher, and Mixin.
 * Replaces target classes such as Forge's fmlearlydisplay DisplayWindow via
 * JVMTI ClassFileLoadHook with zero Mixin or TBB dependencies.
 */

#ifndef JZ_NATIVE_JVM_MANIPULATOR_HPP
#define JZ_NATIVE_JVM_MANIPULATOR_HPP

#include <jni.h>

extern "C" {
JNIEXPORT jint JNICALL Agent_OnLoad(JavaVM* vm, char* options, void* reserved);
JNIEXPORT jint JNICALL Agent_OnAttach(JavaVM* vm, char* options, void* reserved);
JNIEXPORT void JNICALL Agent_OnUnload(JavaVM* vm);
}

#endif // JZ_NATIVE_JVM_MANIPULATOR_HPP
