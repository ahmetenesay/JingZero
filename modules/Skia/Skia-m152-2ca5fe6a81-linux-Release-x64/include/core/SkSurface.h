#ifndef SKSURFACE_H
#define SKSURFACE_H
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

#ifndef __cplusplus
typedef enum SkSurfaces_BackendSurfaceAccess {
    kNoAccess = 0,
    kPresent = 1
} SkSurfaces_BackendSurfaceAccess;
#endif

SK_C_API void* SkSurfaces_Null(int32_t width, int32_t height);
SK_C_API void* SkSurfaces_Raster(void* imageInfo, uint64_t rowBytes, void* surfaceProps);
SK_C_API void* SkSurfaces_Raster_2(void* imageInfo, void* props);
SK_C_API void* SkSurfaces_WrapPixels(void* imageInfo, void* pixels, uint64_t rowBytes, void* surfaceProps);
SK_C_API void* SkSurfaces_WrapPixels_2(void* pm, void* props);
typedef void* SkSurface_handle;
SK_C_API int32_t SkSurface_width(void* self);
SK_C_API int32_t SkSurface_height(void* self);
SK_C_API void* SkSurface_imageInfo(void* self);
SK_C_API uint32_t SkSurface_generationID(void* self);
SK_C_API void SkSurface_notifyContentWillChange(void* self, int32_t mode);
SK_C_API void* SkSurface_recordingContext(void* self);
SK_C_API void* SkSurface_recorder(void* self);
SK_C_API void* SkSurface_baseRecorder(void* self);
SK_C_API void* SkSurface_getCanvas(void* self);
SK_C_API void* SkSurface_makeSurface(void* self, void* imageInfo);
SK_C_API void* SkSurface_makeSurface_2(void* self, int32_t width, int32_t height);
SK_C_API void* SkSurface_makeImageSnapshot(void* self);
SK_C_API void* SkSurface_makeImageSnapshot_2(void* self, void* bounds);
SK_C_API void* SkSurface_makeTemporaryImage(void* self);
SK_C_API void SkSurface_draw(void* self, void* canvas, float x, float y, void* sampling, void* paint);
SK_C_API void SkSurface_draw_2(void* self, void* canvas, float x, float y, void* paint);
SK_C_API bool SkSurface_peekPixels(void* self, void* pixmap);
SK_C_API bool SkSurface_readPixels(void* self, void* dst, int32_t srcX, int32_t srcY);
SK_C_API bool SkSurface_readPixels_2(void* self, void* dstInfo, void* dstPixels, uint64_t dstRowBytes, int32_t srcX, int32_t srcY);
SK_C_API void SkSurface_writePixels(void* self, void* src, int32_t dstX, int32_t dstY);
SK_C_API void* SkSurface_props(void* self);
SK_C_API bool SkSurface_wait(void* self, int32_t numSemaphores, void* waitSemaphores, bool deleteSemaphoresAfterWait);
SK_C_API bool SkSurface_characterize(void* self, void* characterization);

#ifdef __cplusplus
}
#endif
#endif // SKSURFACE_H