/*
 * JZ Native JVM Manipulator — Pure Cross-Platform JVMTI Agent
 *
 * Replaces Forge's fmlearlydisplay DisplayWindow via JVMTI ClassFileLoadHook
 * before Forge/ModLauncher/Mixin initialize. Zero external library dependencies
 * (standard C++20 + JDK jni.h / jvmti.h only).
 */

#include "JZ_Native_JVM_Manipulator.hpp"

#include <jvmti.h>

#include <cstring>
#include <fstream>
#include <memory>
#include <string>
#include <vector>

namespace {

constexpr const char* kEarlyDisplayInternalName = "net/minecraftforge/fml/earlydisplay/DisplayWindow";

struct JZAgentState {
    std::vector<unsigned char> earlyDisplayClassBytes;
};

std::unique_ptr<JZAgentState> gState;

bool loadClassFile(const std::string& path, std::vector<unsigned char>& out) {
    if (path.empty()) return false;
    std::ifstream file(path, std::ios::binary | std::ios::ate);
    if (!file.is_open()) return false;
    const std::streamsize size = file.tellg();
    if (size <= 0 || size > 16 * 1024 * 1024) return false;
    file.seekg(0, std::ios::beg);
    std::vector<unsigned char> buf(static_cast<size_t>(size));
    if (!file.read(reinterpret_cast<char*>(buf.data()), size)) return false;
    out = std::move(buf);
    return true;
}

std::string parseEarlyDisplayOption(const char* options) {
    if (options == nullptr || *options == '\0') return {};
    std::string opts(options);
    size_t start = 0;
    while (start < opts.size()) {
        size_t comma = opts.find(',', start);
        if (comma == std::string::npos) comma = opts.size();
        std::string token = opts.substr(start, comma - start);
        size_t eq = token.find('=');
        if (eq != std::string::npos) {
            std::string key = token.substr(0, eq);
            std::string val = token.substr(eq + 1);
            if (key == "earlydisplay") {
                return val;
            }
        }
        start = comma + 1;
    }
    return {};
}

void JNICALL OnClassFileLoadHook(
    jvmtiEnv* jvmti,
    JNIEnv* /*jni*/,
    jclass /*klass*/,
    jobject /*loader*/,
    const char* name,
    jobject /*protection_domain*/,
    jint /*class_data_len*/,
    const unsigned char* /*class_data*/,
    jint* new_class_data_len,
    unsigned char** new_class_data) {
    if (!gState || gState->earlyDisplayClassBytes.empty() || name == nullptr) {
        return;
    }
    if (std::strcmp(name, kEarlyDisplayInternalName) != 0) {
        return;
    }

    const jint len = static_cast<jint>(gState->earlyDisplayClassBytes.size());
    unsigned char* buf = nullptr;
    if (jvmti->Allocate(len, &buf) == JVMTI_ERROR_NONE && buf != nullptr) {
        std::memcpy(buf, gState->earlyDisplayClassBytes.data(), static_cast<size_t>(len));
        *new_class_data_len = len;
        *new_class_data = buf;
    }
}

} // namespace

extern "C" {

JNIEXPORT jint JNICALL Agent_OnLoad(JavaVM* vm, char* options, void* /*reserved*/) {
    if (vm == nullptr) return JNI_ERR;

    jvmtiEnv* jvmti = nullptr;
    if (vm->GetEnv(reinterpret_cast<void**>(&jvmti), JVMTI_VERSION_1_2) != JNI_OK || jvmti == nullptr) {
        return JVMTI_ERROR_INVALID_ENVIRONMENT;
    }

    auto state = std::make_unique<JZAgentState>();
    std::string explicitPath = parseEarlyDisplayOption(options);
    if (!loadClassFile(explicitPath, state->earlyDisplayClassBytes)) {
        if (!loadClassFile("natives/jz_early_display.class", state->earlyDisplayClassBytes)) {
            loadClassFile("jz_early_display.class", state->earlyDisplayClassBytes);
        }
    }
    gState = std::move(state);

    jvmtiCapabilities caps{};
    caps.can_generate_all_class_hook_events = 1;
    jvmtiError err = jvmti->AddCapabilities(&caps);
    if (err != JVMTI_ERROR_NONE) {
        return err;
    }

    jvmtiEventCallbacks callbacks{};
    callbacks.ClassFileLoadHook = OnClassFileLoadHook;
    err = jvmti->SetEventCallbacks(&callbacks, static_cast<jint>(sizeof(callbacks)));
    if (err != JVMTI_ERROR_NONE) {
        return err;
    }

    err = jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_CLASS_FILE_LOAD_HOOK, nullptr);
    return err;
}

JNIEXPORT jint JNICALL Agent_OnAttach(JavaVM* vm, char* options, void* reserved) {
    return Agent_OnLoad(vm, options, reserved);
}

JNIEXPORT void JNICALL Agent_OnUnload(JavaVM* /*vm*/) {
    gState.reset();
}

} // extern "C"
