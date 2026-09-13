#ifndef GRBACKENDSURFACE_H
#define GRBACKENDSURFACE_H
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

typedef void* GrBackendFormat_handle;
SK_C_API int32_t GrBackendFormat_backend(void* self);
SK_C_API int32_t GrBackendFormat_textureType(void* self);
SK_C_API uint32_t GrBackendFormat_channelMask(void* self);
SK_C_API void* GrBackendFormat_desc(void* self);
SK_C_API void* GrBackendFormat_makeTexture2D(void* self);
SK_C_API bool GrBackendFormat_isValid(void* self);
typedef void* GrBackendTexture_handle;
SK_C_API void* GrBackendTexture_dimensions(void* self);
SK_C_API int32_t GrBackendTexture_width(void* self);
SK_C_API int32_t GrBackendTexture_height(void* self);
SK_C_API int32_t GrBackendTexture_mipmapped(void* self);
SK_C_API bool GrBackendTexture_hasMipmaps(void* self);
SK_C_API int32_t GrBackendTexture_backend(void* self);
SK_C_API int32_t GrBackendTexture_textureType(void* self);
SK_C_API void* GrBackendTexture_getBackendFormat(void* self);
SK_C_API bool GrBackendTexture_isProtected(void* self);
SK_C_API bool GrBackendTexture_isValid(void* self);
SK_C_API bool GrBackendTexture_isSameTexture(void* self, void* arg0);
typedef void* GrBackendRenderTarget_handle;
SK_C_API void* GrBackendRenderTarget_dimensions(void* self);
SK_C_API int32_t GrBackendRenderTarget_width(void* self);
SK_C_API int32_t GrBackendRenderTarget_height(void* self);
SK_C_API int32_t GrBackendRenderTarget_sampleCnt(void* self);
SK_C_API int32_t GrBackendRenderTarget_stencilBits(void* self);
SK_C_API int32_t GrBackendRenderTarget_backend(void* self);
SK_C_API bool GrBackendRenderTarget_isFramebufferOnly(void* self);
SK_C_API void* GrBackendRenderTarget_getBackendFormat(void* self);
SK_C_API bool GrBackendRenderTarget_isProtected(void* self);
SK_C_API bool GrBackendRenderTarget_isValid(void* self);

#ifdef __cplusplus
}
#endif
#endif // GRBACKENDSURFACE_H