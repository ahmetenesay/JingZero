#ifndef SKREGION_H
#define SKREGION_H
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

typedef void* SkRegion_handle;
SK_C_API bool SkRegion_set(void* self, void* src);
SK_C_API void SkRegion_swap(void* self, void* other);
SK_C_API bool SkRegion_isEmpty(void* self);
SK_C_API bool SkRegion_isRect(void* self);
SK_C_API bool SkRegion_isComplex(void* self);
SK_C_API void* SkRegion_getBounds(void* self);
SK_C_API int32_t SkRegion_computeRegionComplexity(void* self);
SK_C_API bool SkRegion_addBoundaryPath(void* self, void* arg0);
SK_C_API void* SkRegion_getBoundaryPath(void* self);
SK_C_API bool SkRegion_setEmpty(void* self);
SK_C_API bool SkRegion_setRect(void* self, void* rect);
SK_C_API bool SkRegion_setRects(void* self, void* rects, int32_t count);
SK_C_API bool SkRegion_setRegion(void* self, void* region);
SK_C_API bool SkRegion_setPath(void* self, void* path, void* clip);
SK_C_API bool SkRegion_intersects(void* self, void* rect);
SK_C_API bool SkRegion_intersects_2(void* self, void* other);
SK_C_API bool SkRegion_contains(void* self, int32_t x, int32_t y);
SK_C_API bool SkRegion_contains_2(void* self, void* other);
SK_C_API bool SkRegion_contains_3(void* self, void* other);
SK_C_API bool SkRegion_quickContains(void* self, void* r);
SK_C_API bool SkRegion_quickReject(void* self, void* rect);
SK_C_API bool SkRegion_quickReject_2(void* self, void* rgn);
SK_C_API void SkRegion_translate(void* self, int32_t dx, int32_t dy);
SK_C_API void SkRegion_translate_2(void* self, int32_t dx, int32_t dy, void* dst);
SK_C_API bool SkRegion_op(void* self, void* rect, int32_t op);
SK_C_API bool SkRegion_op_2(void* self, void* rgn, int32_t op);
SK_C_API bool SkRegion_op_3(void* self, void* rect, void* rgn, int32_t op);
SK_C_API bool SkRegion_op_4(void* self, void* rgn, void* rect, int32_t op);
SK_C_API bool SkRegion_op_5(void* self, void* rgna, void* rgnb, int32_t op);
SK_C_API uint64_t SkRegion_writeToMemory(void* self, void* buffer);
SK_C_API uint64_t SkRegion_readFromMemory(void* self, void* buffer, uint64_t length);

#ifdef __cplusplus
}
#endif
#endif // SKREGION_H