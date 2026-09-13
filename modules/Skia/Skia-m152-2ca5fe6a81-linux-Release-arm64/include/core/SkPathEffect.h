#ifndef SKPATHEFFECT_H
#define SKPATHEFFECT_H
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

typedef void* SkPathEffect_handle;
SK_C_API void* SkPathEffect_MakeSum(void* first, void* second);
SK_C_API void* SkPathEffect_MakeCompose(void* outer, void* inner);
SK_C_API int32_t SkPathEffect_GetFlattenableType();
SK_C_API bool SkPathEffect_filterPath(void* self, void* dst, void* src, void* arg2, void* cullR, void* ctm);
SK_C_API bool SkPathEffect_filterPath_2(void* self, void* dst, void* src, void* arg2);
SK_C_API bool SkPathEffect_needsCTM(void* self);
SK_C_API void* SkPathEffect_Deserialize(void* data, uint64_t size, void* procs);

#ifdef __cplusplus
}
#endif
#endif // SKPATHEFFECT_H