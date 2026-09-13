#ifndef SKPATHMEASURE_H
#define SKPATHMEASURE_H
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

typedef void* SkPathMeasure_handle;
SK_C_API void SkPathMeasure_setPath(void* self, void* arg0, bool forceClosed);
SK_C_API float SkPathMeasure_getLength(void* self);
SK_C_API bool SkPathMeasure_getPosTan(void* self, float distance, void* position, void* tangent);
SK_C_API bool SkPathMeasure_getMatrix(void* self, float distance, void* matrix, int32_t flags);
SK_C_API bool SkPathMeasure_getSegment(void* self, float startD, float stopD, void* dst, bool startWithMoveTo);
SK_C_API bool SkPathMeasure_isClosed(void* self);
SK_C_API bool SkPathMeasure_nextContour(void* self);
SK_C_API void* SkPathMeasure_currentMeasure(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKPATHMEASURE_H