#ifndef SKPATHBUILDER_H
#define SKPATHBUILDER_H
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

typedef void* SkPathBuilder_handle;
SK_C_API int32_t SkPathBuilder_fillType(void* self);
SK_C_API void* SkPathBuilder_computeBounds(void* self);
SK_C_API void* SkPathBuilder_snapshot(void* self, void* mx);
SK_C_API void* SkPathBuilder_detach(void* self, void* mx);
SK_C_API void* SkPathBuilder_setFillType(void* self, int32_t ft);
SK_C_API void* SkPathBuilder_setIsVolatile(void* self, bool isVolatile);
SK_C_API void* SkPathBuilder_reset(void* self);
SK_C_API void* SkPathBuilder_moveTo(void* self, void* point);
SK_C_API void* SkPathBuilder_moveTo_2(void* self, float x, float y);
SK_C_API void* SkPathBuilder_lineTo(void* self, void* pt);
SK_C_API void* SkPathBuilder_lineTo_2(void* self, float x, float y);
SK_C_API void* SkPathBuilder_quadTo(void* self, void* pt1, void* pt2);
SK_C_API void* SkPathBuilder_quadTo_2(void* self, float x1, float y1, float x2, float y2);
SK_C_API void* SkPathBuilder_quadTo_3(void* self, void* pts);
SK_C_API void* SkPathBuilder_conicTo(void* self, void* pt1, void* pt2, float w);
SK_C_API void* SkPathBuilder_conicTo_2(void* self, float x1, float y1, float x2, float y2, float w);
SK_C_API void* SkPathBuilder_conicTo_3(void* self, void* pts, float w);
SK_C_API void* SkPathBuilder_cubicTo(void* self, void* pt1, void* pt2, void* pt3);
SK_C_API void* SkPathBuilder_cubicTo_2(void* self, float x1, float y1, float x2, float y2, float x3, float y3);
SK_C_API void* SkPathBuilder_cubicTo_3(void* self, void* pts);
SK_C_API void* SkPathBuilder_close(void* self);
SK_C_API void* SkPathBuilder_rMoveTo(void* self, void* pt);
SK_C_API void* SkPathBuilder_rMoveTo_2(void* self, float dx, float dy);
SK_C_API void* SkPathBuilder_rLineTo(void* self, void* pt);
SK_C_API void* SkPathBuilder_rLineTo_2(void* self, float dx, float dy);
SK_C_API void* SkPathBuilder_rQuadTo(void* self, void* pt1, void* pt2);
SK_C_API void* SkPathBuilder_rQuadTo_2(void* self, float dx1, float dy1, float dx2, float dy2);
SK_C_API void* SkPathBuilder_rConicTo(void* self, void* p1, void* p2, float w);
SK_C_API void* SkPathBuilder_rConicTo_2(void* self, float dx1, float dy1, float dx2, float dy2, float w);
SK_C_API void* SkPathBuilder_rCubicTo(void* self, void* pt1, void* pt2, void* pt3);
SK_C_API void* SkPathBuilder_rCubicTo_2(void* self, float dx1, float dy1, float dx2, float dy2, float dx3, float dy3);
SK_C_API void* SkPathBuilder_rArcTo(void* self, void* r, float xAxisRotate, int32_t largeArc, int32_t sweep, void* dxdy);
SK_C_API void* SkPathBuilder_arcTo(void* self, void* oval, float startAngleDeg, float sweepAngleDeg, bool forceMoveTo);
SK_C_API void* SkPathBuilder_arcTo_2(void* self, void* p1, void* p2, float radius);
SK_C_API void* SkPathBuilder_arcTo_3(void* self, void* r, float xAxisRotate, int32_t largeArc, int32_t sweep, void* xy);
SK_C_API void* SkPathBuilder_addArc(void* self, void* oval, float startAngleDeg, float sweepAngleDeg);
SK_C_API void* SkPathBuilder_addLine(void* self, void* a, void* b);
SK_C_API void* SkPathBuilder_addRect(void* self, void* arg0, int32_t arg1, uint32_t startIndex);
SK_C_API void* SkPathBuilder_addRect_2(void* self, void* rect, int32_t dir);
SK_C_API void* SkPathBuilder_addOval(void* self, void* arg0, int32_t arg1, uint32_t startIndex);
SK_C_API void* SkPathBuilder_addRRect(void* self, void* rrect, int32_t arg1, uint32_t start);
SK_C_API void* SkPathBuilder_addRRect_2(void* self, void* rrect, int32_t dir);
SK_C_API void* SkPathBuilder_addOval_2(void* self, void* oval, int32_t dir);
SK_C_API void* SkPathBuilder_addCircle(void* self, void* center, float radius, int32_t dir);
SK_C_API void* SkPathBuilder_addCircle_2(void* self, float x, float y, float radius, int32_t dir);
SK_C_API void* SkPathBuilder_addPath(void* self, void* src, float dx, float dy, int32_t mode);
SK_C_API void* SkPathBuilder_addPath_2(void* self, void* src, int32_t mode);
SK_C_API void* SkPathBuilder_addPath_3(void* self, void* src, void* matrix, int32_t mode);
SK_C_API void SkPathBuilder_incReserve(void* self, int32_t extraPtCount, int32_t extraVerbCount, int32_t extraConicCount);
SK_C_API void SkPathBuilder_incReserve_2(void* self, int32_t extraPtCount);
SK_C_API void* SkPathBuilder_offset(void* self, float dx, float dy);
SK_C_API void* SkPathBuilder_transform(void* self, void* matrix);
SK_C_API bool SkPathBuilder_isFinite(void* self);
SK_C_API void* SkPathBuilder_toggleInverseFillType(void* self);
SK_C_API bool SkPathBuilder_isEmpty(void* self);
SK_C_API void SkPathBuilder_setPoint(void* self, uint64_t index, void* p);
SK_C_API void SkPathBuilder_setLastPoint(void* self, void* p);
SK_C_API void SkPathBuilder_setLastPt(void* self, void* pt);
SK_C_API void SkPathBuilder_setLastPt_2(void* self, float x, float y);
SK_C_API int32_t SkPathBuilder_countPoints(void* self);
SK_C_API bool SkPathBuilder_isInverseFillType(void* self);
SK_C_API void* SkPathBuilder_iter(void* self);
SK_C_API bool SkPathBuilder_contains(void* self, void* arg0);

#ifdef __cplusplus
}
#endif
#endif // SKPATHBUILDER_H