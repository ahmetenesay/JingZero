#ifndef SKREFCNT_H
#define SKREFCNT_H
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

typedef void* SkRefCntBase_handle;
SK_C_API bool SkRefCntBase_unique(void* self);
SK_C_API void SkRefCntBase_ref(void* self);
SK_C_API void SkRefCntBase_unref(void* self);
typedef void* SkRefCnt_handle;

#ifdef __cplusplus
}
#endif
#endif // SKREFCNT_H