#ifndef SKCONTOURMEASURE_H
#define SKCONTOURMEASURE_H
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

typedef void* SkContourMeasure_handle;
SK_C_API float SkContourMeasure_length(void* self);
SK_C_API bool SkContourMeasure_getPosTan(void* self, float distance, void* position, void* tangent);
SK_C_API bool SkContourMeasure_getMatrix(void* self, float distance, void* matrix, int32_t flags);
SK_C_API bool SkContourMeasure_getSegment(void* self, float startD, float stopD, void* dst, bool startWithMoveTo);
SK_C_API bool SkContourMeasure_isClosed(void* self);
SK_C_API void* SkContourMeasure_begin(void* self);
SK_C_API void* SkContourMeasure_end(void* self);
typedef void* SkContourMeasureIter_handle;
SK_C_API void* SkContourMeasureIter_next(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKCONTOURMEASURE_H