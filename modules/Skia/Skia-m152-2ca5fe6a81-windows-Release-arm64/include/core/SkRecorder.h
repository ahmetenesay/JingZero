#ifndef SKRECORDER_H
#define SKRECORDER_H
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

typedef void* SkRecorder_handle;
SK_C_API int32_t SkRecorder_type(void* self);
SK_C_API void* SkRecorder_cpuRecorder(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKRECORDER_H