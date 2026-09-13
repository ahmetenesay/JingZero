#ifndef SKCPURECORDER_H
#define SKCPURECORDER_H
#include <stdint.h>
#include <stdbool.h>
#include <stddef.h>
#ifdef _WIN32
  #define SK_C_API __declspec(dllexport)
#else
  #define SK_C_API __attribute__((visibility("default")))
#endif
#ifdef __cplusplus
extern "C" {
#endif

typedef void* skcpu_Recorder_handle;
SK_C_API int32_t skcpu_Recorder_type(void* self);
SK_C_API void* skcpu_Recorder_cpuRecorder(void* self);
SK_C_API void* skcpu_AsRecorder(void* recorder);

#ifdef __cplusplus
}
#endif
#endif // SKCPURECORDER_H