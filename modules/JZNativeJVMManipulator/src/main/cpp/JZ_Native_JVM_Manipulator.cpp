/*
 * JZ Native JVM Manipulator — Pure Cross-Platform C++20 JVMTI Agent & Anti-Tamper Shield
 *
 * 1. Replaces Forge's fmlearlydisplay DisplayWindow via JVMTI ClassFileLoadHook before ModLauncher/Mixin.
 * 2. Protects JingZero's security & AMSI classes against runtime Mixin/ASM/Instrumentation retransformation.
 * 3. Scans dynamic/anonymous in-memory defineClass payloads via Windows System32\amsi.dll (AmsiScanBuffer)
 *    and cross-platform C++20 constant-pool dropper signatures before the JVM links them.
 * 4. Audits unexpected 3rd-party JNI NativeMethodBind targets.
 *
 * Zero external library dependencies (standard C++20 + JDK jni.h / jvmti.h + dynamic System32 amsi.dll on Windows).
 */

#include "JZ_Native_JVM_Manipulator.hpp"

#include <jvmti.h>

#include <algorithm>
#include <atomic>
#include <cctype>
#include <cstdint>
#include <cstdio>
#include <cstring>
#include <ctime>
#include <filesystem>
#include <fstream>
#include <memory>
#include <mutex>
#include <string>
#include <string_view>
#include <unordered_map>
#include <unordered_set>
#include <vector>

#ifdef _WIN32
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#ifndef NOMINMAX
#define NOMINMAX
#endif
#include <windows.h>
#else
#include <csignal>
#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>
#endif

namespace {

constexpr const char* kEarlyDisplayInternalName = "net/minecraftforge/fml/earlydisplay/DisplayWindow";
constexpr size_t kMaxQueuedSecurityEvents = 64;

#ifdef _WIN32
using PFN_AmsiInitialize = HRESULT(WINAPI*)(LPCWSTR appName, void** amsiContext);
using PFN_AmsiUninitialize = void(WINAPI*)(void* amsiContext);
using PFN_AmsiScanBuffer = HRESULT(WINAPI*)(
    void* amsiContext, const void* buffer, ULONG length, LPCWSTR contentName, void* session, int* result);

struct NativeWinAmsi {
    HMODULE moduleHandle = nullptr;
    void* context = nullptr;
    PFN_AmsiInitialize fnInit = nullptr;
    PFN_AmsiUninitialize fnUninit = nullptr;
    PFN_AmsiScanBuffer fnScanBuffer = nullptr;
    std::mutex mutex;
    bool ready = false;

    void init() {
        std::lock_guard<std::mutex> lock(mutex);
        if (ready || moduleHandle != nullptr) {
            return;
        }
        // Load strictly from %SystemRoot%\System32 to defeat DLL search-order hijacking
        moduleHandle = LoadLibraryExW(L"amsi.dll", nullptr, LOAD_LIBRARY_SEARCH_SYSTEM32);
        if (moduleHandle == nullptr) {
            return;
        }
        fnInit = reinterpret_cast<PFN_AmsiInitialize>(
            reinterpret_cast<void*>(GetProcAddress(moduleHandle, "AmsiInitialize")));
        fnUninit = reinterpret_cast<PFN_AmsiUninitialize>(
            reinterpret_cast<void*>(GetProcAddress(moduleHandle, "AmsiUninitialize")));
        fnScanBuffer = reinterpret_cast<PFN_AmsiScanBuffer>(
            reinterpret_cast<void*>(GetProcAddress(moduleHandle, "AmsiScanBuffer")));
        if (fnInit != nullptr && fnScanBuffer != nullptr) {
            void* ctx = nullptr;
            HRESULT hr = fnInit(L"JingZero JVMTI C++20 Shield", &ctx);
            if (SUCCEEDED(hr) && ctx != nullptr) {
                context = ctx;
                ready = true;
            }
        }
    }

    int scanBuffer(const unsigned char* data, size_t len) {
        if (!ready || data == nullptr || len == 0 || len > 16 * 1024 * 1024) {
            return 0;
        }
        std::lock_guard<std::mutex> lock(mutex);
        if (!ready || context == nullptr || fnScanBuffer == nullptr) {
            return 0;
        }
        int amsiResult = 0;
        HRESULT hr = fnScanBuffer(
            context, data, static_cast<ULONG>(len), L"JVMTI_ClassFileLoadHook", nullptr, &amsiResult);
        return SUCCEEDED(hr) ? amsiResult : 0;
    }

    void shutdown() {
        std::lock_guard<std::mutex> lock(mutex);
        if (ready && context != nullptr && fnUninit != nullptr) {
            fnUninit(context);
        }
        context = nullptr;
        ready = false;
        if (moduleHandle != nullptr) {
            FreeLibrary(moduleHandle);
            moduleHandle = nullptr;
        }
    }
};
#endif

struct JZAgentState {
    std::vector<unsigned char> earlyDisplayClassBytes;
    std::mutex securityMutex;
    std::unordered_map<std::string, std::vector<unsigned char>> protectedClassSnapshots;
    std::unordered_set<std::string> sealedMixinTargets;
    std::unordered_map<std::string, std::vector<unsigned char>> sealedMixinSnapshots;
    std::atomic<int> blockedMixinTamperCount{0};
    std::vector<std::string> pendingSecurityEvents;
    char quarantineRoot[512]{};
    bool hardKillOnCritical = true;
    bool mixinSealEnabled = true;
#ifdef _WIN32
    NativeWinAmsi winAmsi;
#endif

    void pushSecurityEvent(const std::string& severity,
                           const std::string& source,
                           const std::string& summary,
                           const std::string& detail) {
        std::lock_guard<std::mutex> lock(securityMutex);
        if (pendingSecurityEvents.size() >= kMaxQueuedSecurityEvents) {
            return;
        }
        pendingSecurityEvents.push_back(severity + "|" + source + "|" + summary + "|" + detail);
    }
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

std::string parseOptionValue(const char* options, std::string_view wantedKey) {
    if (options == nullptr || *options == '\0') return {};
    std::string opts(options);
    size_t start = 0;
    while (start < opts.size()) {
        size_t comma = opts.find(',', start);
        if (comma == std::string::npos) comma = opts.size();
        std::string token = opts.substr(start, comma - start);
        size_t eq = token.find('=');
        if (eq != std::string::npos) {
            std::string_view key(token.data(), eq);
            if (key == wantedKey) {
                return token.substr(eq + 1);
            }
        }
        start = comma + 1;
    }
    return {};
}

bool startsWith(std::string_view s, std::string_view prefix) {
    return s.size() >= prefix.size() && s.compare(0, prefix.size(), prefix) == 0;
}

bool isProtectedJingZeroSecurityClass(std::string_view name) {
    return startsWith(name, "net/chiretallyn/jing_zero/safety/security/")
        || startsWith(name, "net/chiretallyn/amsi/")
        || startsWith(name, "net/chiretallyn/jing_zero/ui/security/")
        || name == "net/chiretallyn/jing_zero/safety/NaNForbidEngine";
}

bool isSealedJingZeroEngineOrMixinClass(std::string_view name) {
    return startsWith(name, "net/chiretallyn/");
}

bool isBootstrapCorePrefix(std::string_view name) {
    return startsWith(name, "java/")
        || startsWith(name, "javax/")
        || startsWith(name, "jdk/")
        || startsWith(name, "sun/")
        || startsWith(name, "com/sun/");
}

bool containsCaseInsensitiveAscii(const unsigned char* buf, size_t len, std::string_view needleLower) {
    if (buf == nullptr || needleLower.empty() || len < needleLower.size()) {
        return false;
    }
    const size_t limit = len - needleLower.size();
    const unsigned char first = static_cast<unsigned char>(needleLower[0]);
    for (size_t i = 0; i <= limit; ++i) {
        unsigned char c0 = buf[i];
        if (c0 >= 'A' && c0 <= 'Z') {
            c0 = static_cast<unsigned char>(c0 + ('a' - 'A'));
        }
        if (c0 != first) {
            continue;
        }
        bool match = true;
        for (size_t j = 1; j < needleLower.size(); ++j) {
            unsigned char cj = buf[i + j];
            if (cj >= 'A' && cj <= 'Z') {
                cj = static_cast<unsigned char>(cj + ('a' - 'A'));
            }
            if (cj != static_cast<unsigned char>(needleLower[j])) {
                match = false;
                break;
            }
        }
        if (match) {
            return true;
        }
    }
    return false;
}

bool hasSuspiciousDropperIndicators(const unsigned char* data, size_t len, std::string& outReason) {
    if (data == nullptr || len < 32) {
        return false;
    }
    const bool hasExecOrNetApi = containsCaseInsensitiveAscii(data, len, "java/lang/runtime")
                              || containsCaseInsensitiveAscii(data, len, "java/lang/processbuilder")
                              || containsCaseInsensitiveAscii(data, len, "java/net/url")
                              || containsCaseInsensitiveAscii(data, len, "java/net/socket")
                              || containsCaseInsensitiveAscii(data, len, "httpurlconnection")
                              || containsCaseInsensitiveAscii(data, len, "httpclient")
                              || containsCaseInsensitiveAscii(data, len, "defineclass");

    const bool hasPs = containsCaseInsensitiveAscii(data, len, "powershell");
    const bool hasEnc = containsCaseInsensitiveAscii(data, len, "-enc")
                     || containsCaseInsensitiveAscii(data, len, "frombase64string")
                     || containsCaseInsensitiveAscii(data, len, "downloadstring");
    if (hasPs && hasEnc && hasExecOrNetApi) {
        outReason = "Encoded PowerShell dropper in dynamic bytecode";
        return true;
    }

    const bool hasAmsi = containsCaseInsensitiveAscii(data, len, "amsiscanbuffer");
    const bool hasVProt = containsCaseInsensitiveAscii(data, len, "virtualprotect");
    const bool hasNativeBridge = containsCaseInsensitiveAscii(data, len, "symbollookup")
                              || containsCaseInsensitiveAscii(data, len, "loadlibrary")
                              || containsCaseInsensitiveAscii(data, len, "downcallhandle")
                              || containsCaseInsensitiveAscii(data, len, "sun/misc/unsafe");
    if (hasAmsi && hasVProt && hasNativeBridge) {
        outReason = "AMSI memory-patch bypass attempt in bytecode";
        return true;
    }

    const bool hasWebhook = containsCaseInsensitiveAscii(data, len, "discord.com/api/webhooks/");
    const bool hasTokenStore = containsCaseInsensitiveAscii(data, len, "leveldb")
                            || containsCaseInsensitiveAscii(data, len, "launcher_accounts.json");
    if (hasWebhook && hasTokenStore && hasExecOrNetApi) {
        outReason = "Credential/token webhook exfiltration in dynamic bytecode";
        return true;
    }
    return false;
}

uint16_t readBeU2(const unsigned char* data, size_t off) {
    return static_cast<uint16_t>((static_cast<uint16_t>(data[off]) << 8U) | static_cast<uint16_t>(data[off + 1]));
}

uint32_t readBeU4(const unsigned char* data, size_t off) {
    return (static_cast<uint32_t>(data[off]) << 24U)
         | (static_cast<uint32_t>(data[off + 1]) << 16U)
         | (static_cast<uint32_t>(data[off + 2]) << 8U)
         | static_cast<uint32_t>(data[off + 3]);
}

void writeBeU2(std::vector<unsigned char>& out, uint16_t v) {
    out.push_back(static_cast<unsigned char>((v >> 8U) & 0xFFU));
    out.push_back(static_cast<unsigned char>(v & 0xFFU));
}

void writeBeU4(std::vector<unsigned char>& out, uint32_t v) {
    out.push_back(static_cast<unsigned char>((v >> 24U) & 0xFFU));
    out.push_back(static_cast<unsigned char>((v >> 16U) & 0xFFU));
    out.push_back(static_cast<unsigned char>((v >> 8U) & 0xFFU));
    out.push_back(static_cast<unsigned char>(v & 0xFFU));
}

void writeCpUtf8(std::vector<unsigned char>& out, std::string_view text) {
    const size_t clampedLen = std::min<size_t>(text.size(), 240U);
    out.push_back(1U); // CONSTANT_Utf8
    writeBeU2(out, static_cast<uint16_t>(clampedLen));
    out.insert(out.end(),
               reinterpret_cast<const unsigned char*>(text.data()),
               reinterpret_cast<const unsigned char*>(text.data()) + clampedLen);
}

bool extractClassNameAndFlags(const unsigned char* data, size_t len, std::string& outName, uint16_t& outFlags) {
    if (data == nullptr || len < 16 || readBeU4(data, 0) != 0xCAFEBABEU) {
        return false;
    }
    const uint16_t cpCount = readBeU2(data, 8);
    if (cpCount < 2) {
        return false;
    }
    std::vector<std::string_view> utf8(cpCount);
    std::vector<uint16_t> classNameIdx(cpCount, 0);
    size_t pos = 10;
    for (uint16_t i = 1; i < cpCount; ++i) {
        if (pos >= len) {
            return false;
        }
        const unsigned char tag = data[pos++];
        switch (tag) {
            case 1: { // CONSTANT_Utf8
                if (pos + 2 > len) return false;
                const uint16_t slen = readBeU2(data, pos);
                pos += 2;
                if (pos + slen > len) return false;
                utf8[i] = std::string_view(reinterpret_cast<const char*>(data + pos), slen);
                pos += slen;
                break;
            }
            case 3: case 4: case 9: case 10: case 11: case 12: case 17: case 18:
                if (pos + 4 > len) return false;
                pos += 4;
                break;
            case 5: case 6:
                if (pos + 8 > len) return false;
                pos += 8;
                ++i;
                break;
            case 7: // CONSTANT_Class
                if (pos + 2 > len) return false;
                classNameIdx[i] = readBeU2(data, pos);
                pos += 2;
                break;
            case 8: case 16: case 19: case 20:
                if (pos + 2 > len) return false;
                pos += 2;
                break;
            case 15:
                if (pos + 3 > len) return false;
                pos += 3;
                break;
            default:
                return false;
        }
    }
    if (pos + 4 > len) {
        return false;
    }
    outFlags = readBeU2(data, pos);
    const uint16_t thisClass = readBeU2(data, pos + 2);
    if (thisClass >= 1 && thisClass < cpCount) {
        const uint16_t nameIdx = classNameIdx[thisClass];
        if (nameIdx >= 1 && nameIdx < cpCount && !utf8[nameIdx].empty()) {
            outName.assign(utf8[nameIdx]);
            return true;
        }
    }
    return false;
}

/**
 * Generates a minimal, verifier-valid Java 8 (major 52) classfile stub with the exact target
 * internal name whose {@code <clinit>} immediately throws {@code java.lang.SecurityException},
 * preventing any instruction of a detected malicious payload from executing.
 */
std::vector<unsigned char> buildSecurityBlockStubClass(std::string_view internalName,
                                                       bool isInterface,
                                                       std::string_view message) {
    std::vector<unsigned char> out;
    out.reserve(256 + internalName.size() + message.size());

    writeBeU4(out, 0xCAFEBABEU);
    writeBeU2(out, 0U);  // minor_version
    writeBeU2(out, 52U); // major_version (Java 8: valid across JDK 8..25, no StackMapTable needed)
    writeBeU2(out, 16U); // constant_pool_count (indices 1..15)

    // #1 Utf8 thisClassName, #2 Class -> #1
    writeCpUtf8(out, internalName);
    out.push_back(7U); writeBeU2(out, 1U);

    // #3 Utf8 "java/lang/Object", #4 Class -> #3
    writeCpUtf8(out, "java/lang/Object");
    out.push_back(7U); writeBeU2(out, 3U);

    // #5 Utf8 "java/lang/SecurityException", #6 Class -> #5
    writeCpUtf8(out, "java/lang/SecurityException");
    out.push_back(7U); writeBeU2(out, 5U);

    // #7 Utf8 "<init>", #8 Utf8 "(Ljava/lang/String;)V", #9 NameAndType -> #7:#8, #10 Methodref -> #6.#9
    writeCpUtf8(out, "<init>");
    writeCpUtf8(out, "(Ljava/lang/String;)V");
    out.push_back(12U); writeBeU2(out, 7U); writeBeU2(out, 8U);
    out.push_back(10U); writeBeU2(out, 6U); writeBeU2(out, 9U);

    // #11 Utf8 message, #12 String -> #11
    writeCpUtf8(out, message);
    out.push_back(8U); writeBeU2(out, 11U);

    // #13 Utf8 "<clinit>", #14 Utf8 "()V", #15 Utf8 "Code"
    writeCpUtf8(out, "<clinit>");
    writeCpUtf8(out, "()V");
    writeCpUtf8(out, "Code");

    // access_flags, this_class, super_class, interfaces_count, fields_count, methods_count
    writeBeU2(out, isInterface ? 0x0601U : 0x0021U);
    writeBeU2(out, 2U); // this_class
    writeBeU2(out, 4U); // super_class (java/lang/Object)
    writeBeU2(out, 0U); // interfaces_count
    writeBeU2(out, 0U); // fields_count
    writeBeU2(out, 1U); // methods_count

    // Method: static void <clinit>() { throw new SecurityException(message); }
    writeBeU2(out, 0x0008U); // ACC_STATIC
    writeBeU2(out, 13U);     // name_index ("<clinit>")
    writeBeU2(out, 14U);     // descriptor_index ("()V")
    writeBeU2(out, 1U);      // attributes_count

    // Code attribute (length = 22: max_stack[2] + max_locals[2] + code_len[4] + code[10] + exc[2] + attr[2])
    writeBeU2(out, 15U); // attribute_name_index ("Code")
    writeBeU4(out, 22U); // attribute_length
    writeBeU2(out, 3U);  // max_stack
    writeBeU2(out, 0U);  // max_locals
    writeBeU4(out, 10U); // code_length

    out.push_back(0xBBU); writeBeU2(out, 6U);  // new java/lang/SecurityException
    out.push_back(0x59U);                      // dup
    out.push_back(0x12U); out.push_back(12U);  // ldc #12 (message)
    out.push_back(0xB7U); writeBeU2(out, 10U); // invokespecial SecurityException.<init>(String)V
    out.push_back(0xBFU);                      // athrow

    writeBeU2(out, 0U); // exception_table_length
    writeBeU2(out, 0U); // code attributes_count
    writeBeU2(out, 0U); // class attributes_count
    return out;
}

std::string makeIncidentTimestamp() {
    const std::time_t now = std::time(nullptr);
    std::tm tmBuf{};
#ifdef _WIN32
    localtime_s(&tmBuf, &now);
#else
    localtime_r(&now, &tmBuf);
#endif
    char buf[32]{};
    std::strftime(buf, sizeof(buf), "%Y%m%d_%H%M%S", &tmBuf);
    return std::string(buf);
}

unsigned long long currentProcessId() {
#ifdef _WIN32
    return static_cast<unsigned long long>(GetCurrentProcessId());
#else
    return static_cast<unsigned long long>(getpid());
#endif
}

#ifdef _WIN32
DWORD WINAPI HardKillWatchdogProc(LPVOID /*param*/) {
    Sleep(3000);
    TerminateProcess(GetCurrentProcess(), 0xDEAD5EC0U);
    ExitProcess(0xDEAD5EC0U);
    return 0;
}
#endif

void armHardKillWatchdog() {
#ifdef _WIN32
    HANDLE hThread = CreateThread(nullptr, 0, HardKillWatchdogProc, nullptr, 0, nullptr);
    if (hThread != nullptr) {
        CloseHandle(hThread);
    }
#else
    signal(SIGALRM, SIG_DFL);
    alarm(3);
#endif
}

struct RawFileHandle {
#ifdef _WIN32
    HANDLE h = INVALID_HANDLE_VALUE;
    bool isOpen() const { return h != INVALID_HANDLE_VALUE; }
    bool openWrite(const char* path) {
        h = CreateFileA(path, GENERIC_WRITE, FILE_SHARE_READ, nullptr, CREATE_ALWAYS, FILE_ATTRIBUTE_NORMAL, nullptr);
        return isOpen();
    }
    void writeBytes(const void* data, size_t len) {
        if (!isOpen() || data == nullptr || len == 0) return;
        const char* p = static_cast<const char*>(data);
        size_t rem = len;
        while (rem > 0) {
            DWORD chunk = static_cast<DWORD>(rem > 1048576U ? 1048576U : rem);
            DWORD written = 0;
            if (!WriteFile(h, p, chunk, &written, nullptr) || written == 0) break;
            p += written;
            rem -= written;
        }
    }
    void close() {
        if (isOpen()) {
            CloseHandle(h);
            h = INVALID_HANDLE_VALUE;
        }
    }
#else
    int fd = -1;
    bool isOpen() const { return fd >= 0; }
    bool openWrite(const char* path) {
        fd = ::open(path, O_WRONLY | O_CREAT | O_TRUNC, 0600);
        return isOpen();
    }
    void writeBytes(const void* data, size_t len) {
        if (!isOpen() || data == nullptr || len == 0) return;
        const char* p = static_cast<const char*>(data);
        size_t rem = len;
        while (rem > 0) {
            size_t chunk = rem > 1048576U ? 1048576U : rem;
            ssize_t w = ::write(fd, p, chunk);
            if (w <= 0) break;
            p += static_cast<size_t>(w);
            rem -= static_cast<size_t>(w);
        }
    }
    void close() {
        if (isOpen()) {
            ::close(fd);
            fd = -1;
        }
    }
#endif
    void writeCStr(const char* s) {
        if (s != nullptr) {
            writeBytes(s, std::strlen(s));
        }
    }
    void writeView(std::string_view sv) {
        if (!sv.empty()) {
            writeBytes(sv.data(), sv.size());
        }
    }
    void writeUInt(unsigned long long v) {
        char tmp[32];
        int i = 0;
        if (v == 0) {
            tmp[i++] = '0';
        } else {
            char rev[32];
            int r = 0;
            while (v > 0 && r < 30) {
                rev[r++] = static_cast<char>('0' + (v % 10ULL));
                v /= 10ULL;
            }
            while (r > 0) tmp[i++] = rev[--r];
        }
        writeBytes(tmp, static_cast<size_t>(i));
    }
    void writeInt(int v) {
        if (v < 0) {
            writeCStr("-");
            writeUInt(static_cast<unsigned long long>(-static_cast<long long>(v)));
        } else {
            writeUInt(static_cast<unsigned long long>(v));
        }
    }
};

void rawWriteStderr(const char* s, size_t len) {
#ifdef _WIN32
    HANDLE hErr = GetStdHandle(STD_ERROR_HANDLE);
    if (hErr != nullptr && hErr != INVALID_HANDLE_VALUE) {
        DWORD w = 0;
        WriteFile(hErr, s, static_cast<DWORD>(len), &w, nullptr);
    }
#else
    (void)::write(STDERR_FILENO, s, len);
#endif
}

void rawCreateDir(const char* path) {
#ifdef _WIN32
    CreateDirectoryA(path, nullptr);
#else
    ::mkdir(path, 0700);
#endif
}

void writePathJoin(char* dst, size_t cap, const char* dir, const char* leaf) {
    size_t dLen = std::strlen(dir);
    size_t lLen = std::strlen(leaf);
    size_t pos = 0;
    for (size_t i = 0; i < dLen && pos + 1 < cap; ++i) dst[pos++] = dir[i];
    if (pos > 0 && dst[pos - 1] != '/' && dst[pos - 1] != '\\' && pos + 1 < cap) {
#ifdef _WIN32
        dst[pos++] = '\\';
#else
        dst[pos++] = '/';
#endif
    }
    for (size_t i = 0; i < lLen && pos + 1 < cap; ++i) dst[pos++] = leaf[i];
    dst[pos] = '\0';
}

void writeStackTracesRaw(jvmtiEnv* jvmti, RawFileHandle& out) {
    if (jvmti == nullptr || !out.isOpen()) {
        return;
    }
    jvmtiStackInfo* stackInfos = nullptr;
    jint threadCount = 0;
    if (jvmti->GetAllStackTraces(24, &stackInfos, &threadCount) != JVMTI_ERROR_NONE || stackInfos == nullptr) {
        out.writeCStr("(GetAllStackTraces unavailable in current JVM phase)\n");
        return;
    }
    for (jint t = 0; t < threadCount; ++t) {
        const jvmtiStackInfo& info = stackInfos[t];
        jvmtiThreadInfo tInfo{};
        if (info.thread != nullptr && jvmti->GetThreadInfo(info.thread, &tInfo) == JVMTI_ERROR_NONE && tInfo.name != nullptr) {
            out.writeCStr("Thread: ");
            out.writeCStr(tInfo.name);
            out.writeCStr("\n");
            jvmti->Deallocate(reinterpret_cast<unsigned char*>(tInfo.name));
        } else {
            out.writeCStr("Thread #");
            out.writeInt(static_cast<int>(t));
            out.writeCStr("\n");
        }
        for (jint f = 0; f < info.frame_count; ++f) {
            jmethodID mid = info.frame_buffer[f].method;
            if (mid == nullptr) continue;
            jclass owner = nullptr;
            char* classSig = nullptr;
            char* methodName = nullptr;
            char* methodSig = nullptr;
            if (jvmti->GetMethodDeclaringClass(mid, &owner) == JVMTI_ERROR_NONE && owner != nullptr) {
                jvmti->GetClassSignature(owner, &classSig, nullptr);
            }
            jvmti->GetMethodName(mid, &methodName, &methodSig, nullptr);
            out.writeCStr("    at ");
            out.writeCStr(classSig != nullptr ? classSig : "?");
            out.writeCStr(".");
            out.writeCStr(methodName != nullptr ? methodName : "?");
            out.writeCStr(methodSig != nullptr ? methodSig : "");
            out.writeCStr("\n");
            if (classSig != nullptr) jvmti->Deallocate(reinterpret_cast<unsigned char*>(classSig));
            if (methodName != nullptr) jvmti->Deallocate(reinterpret_cast<unsigned char*>(methodName));
            if (methodSig != nullptr) jvmti->Deallocate(reinterpret_cast<unsigned char*>(methodSig));
        }
        out.writeCStr("\n");
    }
    jvmti->Deallocate(reinterpret_cast<unsigned char*>(stackInfos));
}

void freezeOtherThreadsBeforeDump(jvmtiEnv* jvmti, JNIEnv* jni) {
    if (jvmti == nullptr || jni == nullptr) {
        return;
    }
    jthread selfThread = nullptr;
    if (jvmti->GetCurrentThread(&selfThread) != JVMTI_ERROR_NONE || selfThread == nullptr) {
        return;
    }
    jint threadCount = 0;
    jthread* allThreads = nullptr;
    if (jvmti->GetAllThreads(&threadCount, &allThreads) != JVMTI_ERROR_NONE || allThreads == nullptr) {
        return;
    }
    // Zero-heap fixed stack array so we never block on CRT malloc locks during suspension
    jthread toFreeze[256];
    jvmtiError freezeRes[256];
    jint freezeCount = 0;
    for (jint i = 0; i < threadCount && freezeCount < 256; ++i) {
        if (allThreads[i] != nullptr && jni->IsSameObject(selfThread, allThreads[i]) == JNI_FALSE) {
            toFreeze[freezeCount++] = allThreads[i];
        }
    }
    if (freezeCount > 0) {
        jvmti->SuspendThreadList(freezeCount, toFreeze, freezeRes);
    }
    jvmti->Deallocate(reinterpret_cast<unsigned char*>(allThreads));
}

/**
 * Arms a 3-second kernel hard-kill watchdog, freezes all sibling JVM threads using zero-heap
 * stack arrays, writes a forensic incident bundle using raw OS file descriptors (never CRT stdio
 * or C++ heap streams, eliminating post-freeze malloc/stdio deadlocks), then immediately kills the
 * JVM process bypassing all Java catch/finally/ShutdownHooks.
 */
[[noreturn]] void dumpForensicIncidentAndHardKill(
    jvmtiEnv* jvmti,
    JNIEnv* jni,
    std::string_view classLabel,
    std::string_view reason,
    std::string_view detail,
    const unsigned char* rawData,
    size_t rawLen,
    int amsiResult) {
    // 1. Guarantee process termination within 3s even if a suspended thread holds a HotSpot lock
    armHardKillWatchdog();

    // 2. Capture timestamp & PID strictly into stack buffers before freezing sibling threads
    char stamp[32]{};
    {
        const std::time_t now = std::time(nullptr);
        std::tm tmBuf{};
#ifdef _WIN32
        localtime_s(&tmBuf, &now);
#else
        localtime_r(&now, &tmBuf);
#endif
        std::strftime(stamp, sizeof(stamp), "%Y%m%d_%H%M%S", &tmBuf);
    }
    const unsigned long long pid = currentProcessId();

    char leafName[96]{};
    std::snprintf(leafName, sizeof(leafName), "incident_%s_pid%llu", stamp, pid);

    char baseRoot[512]{};
    if (gState && gState->quarantineRoot[0] != '\0') {
        std::strncpy(baseRoot, gState->quarantineRoot, sizeof(baseRoot) - 1);
    } else {
        std::strncpy(baseRoot, "jingzero_security_quarantine", sizeof(baseRoot) - 1);
    }
    char dirPath[640]{};
    writePathJoin(dirPath, sizeof(dirPath), baseRoot, leafName);

    // 3. Freeze sibling threads (zero heap allocation)
    freezeOtherThreadsBeforeDump(jvmti, jni);

    // 4. Write forensic bundle via raw OS file I/O (zero std::ofstream / malloc)
    rawCreateDir(baseRoot);
    rawCreateDir(dirPath);

    char filePath[700]{};
    writePathJoin(filePath, sizeof(filePath), dirPath, "incident.txt");
    RawFileHandle meta;
    if (meta.openWrite(filePath)) {
        meta.writeCStr("JingZero C++20 JVMTI Shield — CRITICAL FAIL-CLOSED TERMINATION\nTimestamp   : ");
        meta.writeCStr(stamp);
        meta.writeCStr("\nPID         : ");
        meta.writeUInt(pid);
        meta.writeCStr("\nClass       : ");
        meta.writeView(classLabel);
        meta.writeCStr("\nAMSI_RESULT : ");
        meta.writeInt(amsiResult);
        meta.writeCStr("\nReason      : ");
        meta.writeView(reason);
        meta.writeCStr("\nDetail      : ");
        meta.writeView(detail);
        meta.writeCStr("\nPayloadSize : ");
        meta.writeUInt(static_cast<unsigned long long>(rawLen));
        meta.writeCStr(" bytes\nAction      : HARD_KILL (zero-heap raw I/O + 3s watchdog)\n");
        meta.close();
    }

    if (rawData != nullptr && rawLen > 0) {
        const size_t dumpLen = rawLen > (16U * 1024U * 1024U) ? (16U * 1024U * 1024U) : rawLen;
        writePathJoin(filePath, sizeof(filePath), dirPath, "payload.bin.quarantined");
        RawFileHandle bin;
        if (bin.openWrite(filePath)) {
            bin.writeBytes(rawData, dumpLen);
            bin.close();
        }
    }

    writePathJoin(filePath, sizeof(filePath), dirPath, "stacktrace.txt");
    RawFileHandle stackOut;
    if (stackOut.openWrite(filePath)) {
        writeStackTracesRaw(jvmti, stackOut);
        stackOut.close();
    }

    static constexpr const char kHdr[] = "\n[JingZero-JVMTI-Shield] CRITICAL THREAT — HARD KILLING JVM! DumpDir: ";
    rawWriteStderr(kHdr, sizeof(kHdr) - 1);
    rawWriteStderr(dirPath, std::strlen(dirPath));
    rawWriteStderr("\n", 1);

#ifdef _WIN32
    TerminateProcess(GetCurrentProcess(), 0xDEAD5EC0U);
    ExitProcess(0xDEAD5EC0U);
#else
    _exit(137);
#endif
}

void JNICALL OnClassFileLoadHook(
    jvmtiEnv* jvmti,
    JNIEnv* jni,
    jclass class_being_redefined,
    jobject loader,
    const char* name,
    jobject /*protection_domain*/,
    jint class_data_len,
    const unsigned char* class_data,
    jint* new_class_data_len,
    unsigned char** new_class_data) {
    if (!gState || class_data == nullptr || class_data_len <= 0) {
        return;
    }

    // 1. Forge fmlearlydisplay DisplayWindow replacement
    if (name != nullptr && !gState->earlyDisplayClassBytes.empty()
            && std::strcmp(name, kEarlyDisplayInternalName) == 0) {
        const jint len = static_cast<jint>(gState->earlyDisplayClassBytes.size());
        unsigned char* buf = nullptr;
        if (jvmti->Allocate(len, &buf) == JVMTI_ERROR_NONE && buf != nullptr) {
            std::memcpy(buf, gState->earlyDisplayClassBytes.data(), static_cast<size_t>(len));
            *new_class_data_len = len;
            *new_class_data = buf;
        }
        return;
    }

    // 2. Anti-Tamper & Retransform Protection for JingZero Core Security & AMSI Classes
    if (name != nullptr) {
        std::string_view svName(name);
        if (isProtectedJingZeroSecurityClass(svName)) {
            std::string key(svName);
            std::vector<unsigned char> canonicalCopy;
            bool tamperDetected = false;
            {
                std::lock_guard<std::mutex> lock(gState->securityMutex);
                auto it = gState->protectedClassSnapshots.find(key);
                if (it == gState->protectedClassSnapshots.end() && class_being_redefined == nullptr) {
                    gState->protectedClassSnapshots.emplace(
                        key, std::vector<unsigned char>(class_data, class_data + class_data_len));
                } else if (it != gState->protectedClassSnapshots.end()) {
                    const auto& orig = it->second;
                    if (class_being_redefined != nullptr
                            || orig.size() != static_cast<size_t>(class_data_len)
                            || std::memcmp(orig.data(), class_data, orig.size()) != 0) {
                        canonicalCopy = orig;
                        tamperDetected = true;
                    }
                }
            }
            if (tamperDetected && !canonicalCopy.empty()) {
                if (gState->hardKillOnCritical) {
                    dumpForensicIncidentAndHardKill(
                        jvmti, jni, key,
                        "Runtime Mixin/ASM/JVMTI tamper attempt on protected JingZero security class",
                        "class_being_redefined or bytecode mismatch detected at ClassFileLoadHook",
                        class_data, static_cast<size_t>(class_data_len), 0);
                }
                unsigned char* restored = nullptr;
                const jint origLen = static_cast<jint>(canonicalCopy.size());
                if (jvmti->Allocate(origLen, &restored) == JVMTI_ERROR_NONE && restored != nullptr) {
                    std::memcpy(restored, canonicalCopy.data(), canonicalCopy.size());
                    *new_class_data_len = origLen;
                    *new_class_data = restored;
                }
                gState->pushSecurityEvent(
                    "CRITICAL",
                    key,
                    "Blocked runtime Mixin/ASM/JVMTI tamper attempt on JingZero security class",
                    "JVMTI ClassFileLoadHook restored canonical verified bytecode.");
            }
            return;
        }

        // 2b. JZNJVMM Mixin Sealing: lock JingZero mixin/engine classes AND registered patched vanilla targets.
        // Any post-load retransformation, late ASM agent, or unauthorized bytecode swap is restored cleanly
        // to JingZero's canonical bytecode snapshot without crashing benign mods.
        if (gState->mixinSealEnabled) {
            bool shouldSeal = isSealedJingZeroEngineOrMixinClass(svName);
            std::vector<unsigned char> canonicalMixinCopy;
            bool mixinTamper = false;
            std::string sealKey(svName);
            {
                std::lock_guard<std::mutex> lock(gState->securityMutex);
                if (!shouldSeal && gState->sealedMixinTargets.find(sealKey) != gState->sealedMixinTargets.end()) {
                    shouldSeal = true;
                }
                if (shouldSeal) {
                    auto it = gState->sealedMixinSnapshots.find(sealKey);
                    if (it == gState->sealedMixinSnapshots.end() && class_being_redefined == nullptr) {
                        gState->sealedMixinSnapshots.emplace(
                            sealKey, std::vector<unsigned char>(class_data, class_data + class_data_len));
                    } else if (it != gState->sealedMixinSnapshots.end()) {
                        const auto& orig = it->second;
                        if (class_being_redefined != nullptr
                                || orig.size() != static_cast<size_t>(class_data_len)
                                || std::memcmp(orig.data(), class_data, orig.size()) != 0) {
                            canonicalMixinCopy = orig;
                            mixinTamper = true;
                        }
                    }
                }
            }
            if (mixinTamper && !canonicalMixinCopy.empty()) {
                unsigned char* restored = nullptr;
                const jint origLen = static_cast<jint>(canonicalMixinCopy.size());
                if (jvmti->Allocate(origLen, &restored) == JVMTI_ERROR_NONE && restored != nullptr) {
                    std::memcpy(restored, canonicalMixinCopy.data(), canonicalMixinCopy.size());
                    *new_class_data_len = origLen;
                    *new_class_data = restored;
                }
                const int totalBlocked = gState->blockedMixinTamperCount.fetch_add(1, std::memory_order_relaxed) + 1;
                gState->pushSecurityEvent(
                    "HIGH",
                    sealKey,
                    "JZNJVMM Mixin Seal blocked retransformation/overwrite on sealed class",
                    "Restored canonical JingZero-patched bytecode (totalBlocked=" + std::to_string(totalBlocked) + ").");
            }
            if (shouldSeal) {
                return;
            }
        }

        // Skip only genuine JDK bootstrap classes (loader == nullptr); spoofed net/minecraft/* or org/apache/*
        // loaded by non-bootstrap classloaders still go through fast dropper/AMSI inspection!
        if (loader == nullptr && isBootstrapCorePrefix(svName)) {
            return;
        }
    }

    // 3. Anonymous / Dynamic In-Memory defineClass & Untrusted Dropper Inspection (incl. spoofed package names)
    const size_t uLen = static_cast<size_t>(class_data_len);
    const std::string classLabel = (name != nullptr) ? std::string(name) : "<anonymous-defineClass>";
    std::string heuristicReason;
    const bool heurHit = hasSuspiciousDropperIndicators(class_data, uLen, heuristicReason);

    if (name == nullptr || heurHit) {
        int amsiRes = 0;
        bool amsiScanned = false;
#ifdef _WIN32
        amsiScanned = gState->winAmsi.ready;
        amsiRes = gState->winAmsi.scanBuffer(class_data, uLen);
#endif
        if (amsiRes >= 32768) {
            if (gState->hardKillOnCritical) {
                dumpForensicIncidentAndHardKill(
                    jvmti, jni, classLabel,
                    "Windows AMSI detected malware in dynamic defineClass bytecode",
                    "AMSI_RESULT=" + std::to_string(amsiRes),
                    class_data, uLen, amsiRes);
            }
            std::string targetInternal = (name != nullptr) ? std::string(name) : std::string();
            uint16_t origFlags = 0;
            std::string parsedName;
            const bool parsedOk = extractClassNameAndFlags(class_data, uLen, parsedName, origFlags);
            if (targetInternal.empty() && parsedOk) {
                targetInternal = parsedName;
            }
            if (!targetInternal.empty()) {
                const bool isInterface = (origFlags & 0x0200U) != 0U;
                const std::string blockMsg = "Blocked by JingZero JVMTI AMSI Shield (AMSI_RESULT="
                                           + std::to_string(amsiRes) + "): " + classLabel;
                const std::vector<unsigned char> stub =
                    buildSecurityBlockStubClass(targetInternal, isInterface, blockMsg);
                unsigned char* outBuf = nullptr;
                const jint stubLen = static_cast<jint>(stub.size());
                if (jvmti->Allocate(stubLen, &outBuf) == JVMTI_ERROR_NONE && outBuf != nullptr) {
                    std::memcpy(outBuf, stub.data(), stub.size());
                    *new_class_data_len = stubLen;
                    *new_class_data = outBuf;
                }
            }
            gState->pushSecurityEvent(
                "CRITICAL",
                classLabel,
                "JVMTI C++20 AMSI neutralized malicious defineClass with SecurityException stub",
                "AMSI_RESULT=" + std::to_string(amsiRes));
        } else if (heurHit) {
            const bool criticalBypass = (heuristicReason.find("AMSI memory-patch") != std::string::npos)
                                     || (heuristicReason.find("webhook exfiltration") != std::string::npos);
            if (criticalBypass) {
                // Only hard-kill on heuristic-alone when AMSI did NOT confirm clean (reduces false-positives on security tools);
                // otherwise ALWAYS neutralize execution with the SecurityException stub and raise a CRITICAL alert.
                if (gState->hardKillOnCritical && !amsiScanned) {
                    dumpForensicIncidentAndHardKill(
                        jvmti, jni, classLabel,
                        heuristicReason,
                        "Critical dropper/bypass API+string combination detected prior to execution",
                        class_data, uLen, amsiRes);
                }
                std::string targetInternal = (name != nullptr) ? std::string(name) : std::string();
                uint16_t origFlags = 0;
                std::string parsedName;
                const bool parsedOk = extractClassNameAndFlags(class_data, uLen, parsedName, origFlags);
                if (targetInternal.empty() && parsedOk) {
                    targetInternal = parsedName;
                }
                if (!targetInternal.empty()) {
                    const bool isInterface = (origFlags & 0x0200U) != 0U;
                    const std::string blockMsg = "Blocked by JingZero JVMTI Shield: " + heuristicReason;
                    const std::vector<unsigned char> stub =
                        buildSecurityBlockStubClass(targetInternal, isInterface, blockMsg);
                    unsigned char* outBuf = nullptr;
                    const jint stubLen = static_cast<jint>(stub.size());
                    if (jvmti->Allocate(stubLen, &outBuf) == JVMTI_ERROR_NONE && outBuf != nullptr) {
                        std::memcpy(outBuf, stub.data(), stub.size());
                        *new_class_data_len = stubLen;
                        *new_class_data = outBuf;
                    }
                }
                gState->pushSecurityEvent(
                    "CRITICAL",
                    classLabel,
                    "JVMTI C++20 Shield neutralized critical bytecode with SecurityException stub",
                    heuristicReason);
            } else {
                gState->pushSecurityEvent(
                    "HIGH",
                    classLabel,
                    heuristicReason,
                    "Detected at C++20 JVMTI ClassFileLoadHook prior to class execution");
            }
        }
    }
}

void JNICALL OnNativeMethodBind(
    jvmtiEnv* jvmti,
    JNIEnv* /*jni*/,
    jthread /*thread*/,
    jmethodID method,
    void* address,
    void** /*new_address_ptr*/) {
    if (!gState || jvmti == nullptr || method == nullptr || address == nullptr) {
        return;
    }
    jclass declaringClass = nullptr;
    if (jvmti->GetMethodDeclaringClass(method, &declaringClass) != JVMTI_ERROR_NONE || declaringClass == nullptr) {
        return;
    }
    char* classSig = nullptr;
    if (jvmti->GetClassSignature(declaringClass, &classSig, nullptr) == JVMTI_ERROR_NONE && classSig != nullptr) {
        std::string_view sig(classSig);
        if (sig.size() > 2 && sig.front() == 'L' && sig.back() == ';') {
            std::string_view internalName = sig.substr(1, sig.size() - 2);
            if (isProtectedJingZeroSecurityClass(internalName)
                    && internalName != "net/chiretallyn/jing_zero/safety/security/RuntimeExecutionGuard") {
                gState->pushSecurityEvent(
                    "HIGH",
                    std::string(internalName),
                    "Unexpected JNI native method bind on protected JingZero security class",
                    "Audited by JVMTI OnNativeMethodBind");
            }
        }
        jvmti->Deallocate(reinterpret_cast<unsigned char*>(classSig));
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
    state->hardKillOnCritical = (parseOptionValue(options, "hardkill") != "off");
    state->mixinSealEnabled = (parseOptionValue(options, "mixinseal") != "off");
    std::string gameDirOpt = parseOptionValue(options, "gamedir");
    if (!gameDirOpt.empty()) {
        writePathJoin(state->quarantineRoot, sizeof(state->quarantineRoot), gameDirOpt.c_str(), "jingzero_security_quarantine");
    } else {
        std::strncpy(state->quarantineRoot, "jingzero_security_quarantine", sizeof(state->quarantineRoot) - 1);
    }
    std::error_code mkEc;
    std::filesystem::create_directories(state->quarantineRoot, mkEc);
    std::string explicitPath = parseOptionValue(options, "earlydisplay");
    if (!loadClassFile(explicitPath, state->earlyDisplayClassBytes)) {
        if (!loadClassFile("natives/jz_early_display.class", state->earlyDisplayClassBytes)) {
            loadClassFile("jz_early_display.class", state->earlyDisplayClassBytes);
        }
    }
#ifdef _WIN32
    if (parseOptionValue(options, "amsi") != "off") {
        state->winAmsi.init();
    }
#endif
    gState = std::move(state);

    jvmtiCapabilities caps{};
    caps.can_generate_all_class_hook_events = 1;
    jvmtiError err = jvmti->AddCapabilities(&caps);
    if (err != JVMTI_ERROR_NONE) {
        return err;
    }

    // Best-effort optional NativeMethodBind & SuspendThread capabilities
    jvmtiCapabilities optCaps{};
    optCaps.can_generate_native_method_bind_events = 1;
    const bool hasNativeBindCap = (jvmti->AddCapabilities(&optCaps) == JVMTI_ERROR_NONE);

    jvmtiCapabilities suspendCaps{};
    suspendCaps.can_suspend = 1;
    jvmti->AddCapabilities(&suspendCaps);

    jvmtiEventCallbacks callbacks{};
    callbacks.ClassFileLoadHook = OnClassFileLoadHook;
    if (hasNativeBindCap) {
        callbacks.NativeMethodBind = OnNativeMethodBind;
    }
    err = jvmti->SetEventCallbacks(&callbacks, static_cast<jint>(sizeof(callbacks)));
    if (err != JVMTI_ERROR_NONE) {
        return err;
    }

    err = jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_CLASS_FILE_LOAD_HOOK, nullptr);
    if (err != JVMTI_ERROR_NONE) {
        return err;
    }
    if (hasNativeBindCap) {
        jvmti->SetEventNotificationMode(JVMTI_ENABLE, JVMTI_EVENT_NATIVE_METHOD_BIND, nullptr);
    }
    return JVMTI_ERROR_NONE;
}

JNIEXPORT jint JNICALL Agent_OnAttach(JavaVM* vm, char* options, void* reserved) {
    return Agent_OnLoad(vm, options, reserved);
}

JNIEXPORT void JNICALL Agent_OnUnload(JavaVM* /*vm*/) {
    if (gState) {
#ifdef _WIN32
        gState->winAmsi.shutdown();
#endif
        gState.reset();
    }
}

JNIEXPORT jboolean JNICALL Java_net_chiretallyn_jing_1zero_safety_security_RuntimeExecutionGuard_isJvmtiShieldActive(
    JNIEnv* /*env*/, jclass /*clazz*/) {
    return gState != nullptr ? JNI_TRUE : JNI_FALSE;
}

JNIEXPORT jobjectArray JNICALL Java_net_chiretallyn_jing_1zero_safety_security_RuntimeExecutionGuard_pollNativeSecurityEvents(
    JNIEnv* env, jclass /*clazz*/) {
    if (env == nullptr) {
        return nullptr;
    }
    jclass stringClass = env->FindClass("java/lang/String");
    if (stringClass == nullptr) {
        return nullptr;
    }
    std::vector<std::string> drained;
    if (gState) {
        std::lock_guard<std::mutex> lock(gState->securityMutex);
        drained.swap(gState->pendingSecurityEvents);
    }
    jobjectArray arr = env->NewObjectArray(static_cast<jsize>(drained.size()), stringClass, nullptr);
    if (arr == nullptr) {
        return nullptr;
    }
    for (size_t i = 0; i < drained.size(); ++i) {
        jstring jStr = env->NewStringUTF(drained[i].c_str());
        if (jStr != nullptr) {
            env->SetObjectArrayElement(arr, static_cast<jsize>(i), jStr);
            env->DeleteLocalRef(jStr);
        }
    }
    return arr;
}

JNIEXPORT void JNICALL Java_net_chiretallyn_jing_1zero_safety_security_RuntimeExecutionGuard_registerSealedMixinTarget(
    JNIEnv* env, jclass /*clazz*/, jstring internalClassName) {
    if (!gState || env == nullptr || internalClassName == nullptr) {
        return;
    }
    const char* utf = env->GetStringUTFChars(internalClassName, nullptr);
    if (utf == nullptr) {
        return;
    }
    std::string normalized(utf);
    env->ReleaseStringUTFChars(internalClassName, utf);
    if (normalized.empty()) {
        return;
    }
    std::replace(normalized.begin(), normalized.end(), '.', '/');
    std::lock_guard<std::mutex> lock(gState->securityMutex);
    gState->sealedMixinTargets.insert(std::move(normalized));
}

JNIEXPORT jint JNICALL Java_net_chiretallyn_jing_1zero_safety_security_RuntimeExecutionGuard_getSealedMixinClassCount(
    JNIEnv* /*env*/, jclass /*clazz*/) {
    if (!gState) {
        return 0;
    }
    std::lock_guard<std::mutex> lock(gState->securityMutex);
    return static_cast<jint>(gState->sealedMixinSnapshots.size() + gState->protectedClassSnapshots.size());
}

JNIEXPORT jint JNICALL Java_net_chiretallyn_jing_1zero_safety_security_RuntimeExecutionGuard_getBlockedMixinTamperCount(
    JNIEnv* /*env*/, jclass /*clazz*/) {
    if (!gState) {
        return 0;
    }
    return static_cast<jint>(gState->blockedMixinTamperCount.load(std::memory_order_relaxed));
}

} // extern "C"
