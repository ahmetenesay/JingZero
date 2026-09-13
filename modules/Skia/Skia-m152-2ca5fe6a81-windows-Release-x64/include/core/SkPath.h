#ifndef SKPATH_H
#define SKPATH_H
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

typedef void* SkPath_handle;
SK_C_API void* SkPath_Rect(void* arg0, int32_t arg1, int32_t arg2, uint32_t startIndex);
SK_C_API void* SkPath_Rect_2(void* r, int32_t direction, uint32_t startIndex);
SK_C_API void* SkPath_Oval(void* arg0, int32_t arg1);
SK_C_API void* SkPath_Oval_2(void* arg0, int32_t arg1, uint32_t startIndex);
SK_C_API void* SkPath_Circle(float center_x, float center_y, float radius, int32_t dir);
SK_C_API void* SkPath_RRect(void* bounds, float rx, float ry, int32_t dir);
SK_C_API void* SkPath_Line(void* a, void* b);
SK_C_API void* SkPath_snapshot(void* self);
SK_C_API bool SkPath_isInterpolatable(void* self, void* compare);
SK_C_API void* SkPath_makeInterpolate(void* self, void* ending, float weight);
SK_C_API bool SkPath_interpolate(void* self, void* ending, float weight, void* out);
SK_C_API int32_t SkPath_getFillType(void* self);
SK_C_API void* SkPath_makeFillType(void* self, int32_t newFillType);
SK_C_API bool SkPath_isInverseFillType(void* self);
SK_C_API void* SkPath_makeToggleInverseFillType(void* self);
SK_C_API bool SkPath_isConvex(void* self);
SK_C_API bool SkPath_isOval(void* self, void* bounds);
SK_C_API bool SkPath_isRRect(void* self, void* rrect);
SK_C_API bool SkPath_isEmpty(void* self);
SK_C_API bool SkPath_isLastContourClosed(void* self);
SK_C_API bool SkPath_isFinite(void* self);
SK_C_API bool SkPath_isVolatile(void* self);
SK_C_API void* SkPath_makeIsVolatile(void* self, bool isVolatile);
SK_C_API bool SkPath_IsLineDegenerate(void* p1, void* p2, bool exact);
SK_C_API bool SkPath_IsQuadDegenerate(void* p1, void* p2, void* p3, bool exact);
SK_C_API bool SkPath_IsCubicDegenerate(void* p1, void* p2, void* p3, void* p4, bool exact);
SK_C_API bool SkPath_isLine(void* self, void* line);
SK_C_API int32_t SkPath_countPoints(void* self);
SK_C_API int32_t SkPath_countVerbs(void* self);
SK_C_API void* SkPath_getPoint(void* self, int32_t index);
SK_C_API bool SkPath_getLastPt(void* self, void* lastPt);
SK_C_API uint64_t SkPath_approximateBytesUsed(void* self);
SK_C_API void* SkPath_getBounds(void* self);
SK_C_API void* SkPath_computeTightBounds(void* self);
SK_C_API bool SkPath_conservativelyContainsRect(void* self, void* rect);
SK_C_API int32_t SkPath_ConvertConicToQuads(void* p0, void* p1, void* p2, float w, void* pts, int32_t pow2);
SK_C_API bool SkPath_isRect(void* self, void* rect, void* isClosed, void* direction);
SK_C_API void* SkPath_makeTransform(void* self, void* matrix);
SK_C_API void* SkPath_makeOffset(void* self, float dx, float dy);
SK_C_API void* SkPath_makeScale(void* self, float sx, float sy);
SK_C_API uint32_t SkPath_getSegmentMasks(void* self);
SK_C_API void* SkPath_setIsVolatile(void* self, bool isVolatile);
SK_C_API void SkPath_swap(void* self, void* other);
SK_C_API void SkPath_setFillType(void* self, int32_t ft);
SK_C_API void SkPath_toggleInverseFillType(void* self);
SK_C_API void* SkPath_reset(void* self);
SK_C_API void* SkPath_iter(void* self);
SK_C_API bool SkPath_contains(void* self, void* point);
SK_C_API bool SkPath_contains_2(void* self, float x, float y);
SK_C_API void SkPath_dumpHex(void* self);
SK_C_API uint64_t SkPath_writeToMemory(void* self, void* buffer);
SK_C_API uint32_t SkPath_getGenerationID(void* self);
SK_C_API bool SkPath_isValid(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKPATH_H