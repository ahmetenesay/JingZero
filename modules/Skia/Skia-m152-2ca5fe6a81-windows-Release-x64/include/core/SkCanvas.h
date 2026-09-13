#ifndef SKCANVAS_H
#define SKCANVAS_H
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

typedef void* SkCanvas_handle;
SK_C_API void* SkCanvas_imageInfo(void* self);
SK_C_API bool SkCanvas_getProps(void* self, void* props);
SK_C_API void* SkCanvas_getBaseProps(void* self);
SK_C_API void* SkCanvas_getTopProps(void* self);
SK_C_API void* SkCanvas_getBaseLayerSize(void* self);
SK_C_API void* SkCanvas_recordingContext(void* self);
SK_C_API void* SkCanvas_recorder(void* self);
SK_C_API void* SkCanvas_baseRecorder(void* self);
SK_C_API void* SkCanvas_getSurface(void* self);
SK_C_API void* SkCanvas_accessTopLayerPixels(void* self, void* info, void* rowBytes, void* origin);
SK_C_API void* SkCanvas_accessTopRasterHandle(void* self);
SK_C_API bool SkCanvas_peekPixels(void* self, void* pixmap);
SK_C_API bool SkCanvas_readPixels(void* self, void* dstInfo, void* dstPixels, uint64_t dstRowBytes, int32_t srcX, int32_t srcY);
SK_C_API bool SkCanvas_writePixels(void* self, void* info, void* pixels, uint64_t rowBytes, int32_t x, int32_t y);
SK_C_API int32_t SkCanvas_save(void* self);
SK_C_API int32_t SkCanvas_saveLayer(void* self, void* bounds, void* paint);
SK_C_API int32_t SkCanvas_saveLayer_2(void* self, void* bounds, void* paint);
SK_C_API int32_t SkCanvas_saveLayerAlphaf(void* self, void* bounds, float alpha);
SK_C_API int32_t SkCanvas_saveLayerAlpha(void* self, void* bounds, uint32_t alpha);
SK_C_API int32_t SkCanvas_saveLayer_3(void* self, void* layerRec);
SK_C_API void SkCanvas_restore(void* self);
SK_C_API int32_t SkCanvas_getSaveCount(void* self);
SK_C_API void SkCanvas_restoreToCount(void* self, int32_t saveCount);
SK_C_API void SkCanvas_translate(void* self, float dx, float dy);
SK_C_API void SkCanvas_scale(void* self, float sx, float sy);
SK_C_API void SkCanvas_rotate(void* self, float degrees);
SK_C_API void SkCanvas_rotate_2(void* self, float degrees, float px, float py);
SK_C_API void SkCanvas_skew(void* self, float sx, float sy);
SK_C_API void SkCanvas_concat(void* self, void* matrix);
SK_C_API void SkCanvas_concat_2(void* self, void* arg0);
SK_C_API void SkCanvas_setMatrix(void* self, void* matrix);
SK_C_API void SkCanvas_setMatrix_2(void* self, void* matrix);
SK_C_API void SkCanvas_resetMatrix(void* self);
SK_C_API void SkCanvas_clipRect(void* self, void* rect, int32_t op, bool doAntiAlias);
SK_C_API void SkCanvas_clipRect_2(void* self, void* rect, int32_t op);
SK_C_API void SkCanvas_clipRect_3(void* self, void* rect, bool doAntiAlias);
SK_C_API void SkCanvas_clipIRect(void* self, void* irect, int32_t op);
SK_C_API void SkCanvas_androidFramework_setDeviceClipRestriction(void* self, void* rect);
SK_C_API bool SkCanvas_quickReject(void* self, void* rect);
SK_C_API void* SkCanvas_getLocalClipBounds(void* self);
SK_C_API bool SkCanvas_getLocalClipBounds_2(void* self, void* bounds);
SK_C_API void* SkCanvas_getDeviceClipBounds(void* self);
SK_C_API bool SkCanvas_getDeviceClipBounds_2(void* self, void* bounds);
SK_C_API void SkCanvas_drawColor(void* self, uint32_t color, int32_t mode);
SK_C_API void SkCanvas_drawColor_2(void* self, void* color, int32_t mode);
SK_C_API void SkCanvas_clear(void* self, uint32_t color);
SK_C_API void SkCanvas_clear_2(void* self, void* color);
SK_C_API void SkCanvas_discard(void* self);
SK_C_API void SkCanvas_drawPaint(void* self, void* paint);
SK_C_API void SkCanvas_drawPoint(void* self, float x, float y, void* paint);
SK_C_API void SkCanvas_drawPoint_2(void* self, void* p, void* paint);
SK_C_API void SkCanvas_drawLine(void* self, float x0, float y0, float x1, float y1, void* paint);
SK_C_API void SkCanvas_drawLine_2(void* self, void* p0, void* p1, void* paint);
SK_C_API void SkCanvas_drawRect(void* self, void* rect, void* paint);
SK_C_API void SkCanvas_drawIRect(void* self, void* rect, void* paint);
SK_C_API void SkCanvas_drawOval(void* self, void* oval, void* paint);
SK_C_API void SkCanvas_drawCircle(void* self, float cx, float cy, float radius, void* paint);
SK_C_API void SkCanvas_drawCircle_2(void* self, void* center, float radius, void* paint);
SK_C_API void SkCanvas_drawArc(void* self, void* oval, float startAngle, float sweepAngle, bool useCenter, void* paint);
SK_C_API void SkCanvas_drawArc_2(void* self, void* arc, void* paint);
SK_C_API void SkCanvas_drawRoundRect(void* self, void* rect, float rx, float ry, void* paint);
SK_C_API void SkCanvas_drawImage(void* self, void* image, float left, float top);
SK_C_API void SkCanvas_drawImage_2(void* self, void* arg0, float x, float y, void* arg3, void* arg4);
SK_C_API void SkCanvas_drawImageRect(void* self, void* arg0, void* src, void* dst, void* arg3, void* arg4, int32_t arg5);
SK_C_API void SkCanvas_drawImageRect_2(void* self, void* arg0, void* dst, void* arg2, void* arg3);
SK_C_API void SkCanvas_drawImageNine(void* self, void* image, void* center, void* dst, int32_t filter, void* paint);
SK_C_API void SkCanvas_drawImageLattice(void* self, void* image, void* lattice, void* dst, int32_t filter, void* paint);
SK_C_API void SkCanvas_drawImageLattice_2(void* self, void* image, void* lattice, void* dst);
SK_C_API void SkCanvas_experimental_DrawEdgeAAQuad(void* self, void* rect, void* clip, int32_t aaFlags, void* color, int32_t mode);
SK_C_API void SkCanvas_experimental_DrawEdgeAAQuad_2(void* self, void* rect, void* clip, int32_t aaFlags, uint32_t color, int32_t mode);
SK_C_API void SkCanvas_experimental_DrawEdgeAAImageSet(void* self, void* imageSet, int32_t cnt, void* dstClips, void* preViewMatrices, void* arg4, void* paint, int32_t constraint);
SK_C_API void SkCanvas_drawTextBlob(void* self, void* blob, float x, float y, void* paint);
SK_C_API void SkCanvas_drawPicture(void* self, void* picture);
SK_C_API void SkCanvas_drawPicture_2(void* self, void* picture, void* matrix, void* paint);
SK_C_API void SkCanvas_drawVertices(void* self, void* vertices, int32_t mode, void* paint);
SK_C_API void SkCanvas_drawPatch(void* self, void* cubics, void* colors, void* texCoords, int32_t mode, void* paint);
SK_C_API void SkCanvas_drawDrawable(void* self, void* drawable, void* matrix);
SK_C_API void SkCanvas_drawDrawable_2(void* self, void* drawable, float x, float y);
SK_C_API void SkCanvas_drawAnnotation(void* self, void* rect, void* key, void* value);
SK_C_API bool SkCanvas_isClipEmpty(void* self);
SK_C_API bool SkCanvas_isClipRect(void* self);
SK_C_API void* SkCanvas_getLocalToDevice(void* self);
SK_C_API void* SkCanvas_getLocalToDeviceAs3x3(void* self);
SK_C_API void* SkCanvas_getTotalMatrix(void* self);
SK_C_API void SkCanvas_temporary_internal_getRgnClip(void* self, void* region);
typedef void* SkAutoCanvasRestore_handle;
SK_C_API void SkAutoCanvasRestore_restore(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKCANVAS_H