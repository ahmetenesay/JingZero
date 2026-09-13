#ifndef SKYUVAPIXMAPS_H
#define SKYUVAPIXMAPS_H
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

typedef void* SkYUVAPixmapInfo_handle;
SK_C_API int32_t SkYUVAPixmapInfo_DefaultColorTypeForDataType(int32_t dataType, int32_t numChannels);
SK_C_API void* SkYUVAPixmapInfo_yuvaInfo(void* self);
SK_C_API int32_t SkYUVAPixmapInfo_yuvColorSpace(void* self);
SK_C_API int32_t SkYUVAPixmapInfo_numPlanes(void* self);
SK_C_API int32_t SkYUVAPixmapInfo_dataType(void* self);
SK_C_API uint64_t SkYUVAPixmapInfo_rowBytes(void* self, int32_t i);
SK_C_API void* SkYUVAPixmapInfo_planeInfo(void* self, int32_t i);
SK_C_API uint64_t SkYUVAPixmapInfo_computeTotalBytes(void* self, void* planeSizes);
SK_C_API bool SkYUVAPixmapInfo_initPixmapsFromSingleAllocation(void* self, void* memory, void* pixmaps);
SK_C_API bool SkYUVAPixmapInfo_isValid(void* self);
SK_C_API bool SkYUVAPixmapInfo_isSupported(void* self, void* arg0);
typedef void* SkYUVAPixmaps_handle;
SK_C_API int32_t SkYUVAPixmaps_RecommendedRGBAColorType(int32_t arg0);
SK_C_API void* SkYUVAPixmaps_Allocate(void* yuvaPixmapInfo);
SK_C_API void* SkYUVAPixmaps_FromData(void* arg0, void* arg1);
SK_C_API void* SkYUVAPixmaps_MakeCopy(void* src);
SK_C_API void* SkYUVAPixmaps_FromExternalMemory(void* arg0, void* memory);
SK_C_API void* SkYUVAPixmaps_FromExternalPixmaps(void* arg0, void* arg1);
SK_C_API bool SkYUVAPixmaps_isValid(void* self);
SK_C_API void* SkYUVAPixmaps_yuvaInfo(void* self);
SK_C_API int32_t SkYUVAPixmaps_dataType(void* self);
SK_C_API void* SkYUVAPixmaps_pixmapsInfo(void* self);
SK_C_API int32_t SkYUVAPixmaps_numPlanes(void* self);
SK_C_API void* SkYUVAPixmaps_plane(void* self, int32_t i);
SK_C_API bool SkYUVAPixmaps_ownsStorage(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKYUVAPIXMAPS_H