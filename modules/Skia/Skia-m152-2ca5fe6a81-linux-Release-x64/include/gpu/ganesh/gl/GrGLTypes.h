#ifndef GRGLTYPES_H
#define GRGLTYPES_H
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
typedef enum GrGLStandard {
    kNone_GrGLStandard = 0,
    kGL_GrGLStandard = 1,
    kGLES_GrGLStandard = 2,
    kWebGL_GrGLStandard = 3
} GrGLStandard;
#endif

#ifndef __cplusplus
typedef enum GrGLFormat {
    kUnknown = 0,
    kRGBA8 = 1,
    kR8 = 2,
    kALPHA8 = 3,
    kLUMINANCE8 = 4,
    kLUMINANCE8_ALPHA8 = 5,
    kBGRA8 = 6,
    kRGB565 = 7,
    kRGBA16F = 8,
    kR16F = 9,
    kRGB8 = 10,
    kRGBX8 = 11,
    kRG8 = 12,
    kRGB10_A2 = 13,
    kRGBA4 = 14,
    kSRGB8_ALPHA8 = 15,
    kCOMPRESSED_ETC1_RGB8 = 16,
    kCOMPRESSED_RGB8_ETC2 = 17,
    kCOMPRESSED_RGB8_BC1 = 18,
    kCOMPRESSED_RGBA8_BC1 = 19,
    kR16 = 20,
    kRG16 = 21,
    kRGBA16 = 22,
    kRG16F = 23,
    kLUMINANCE16F = 24,
    kLastColorFormat = 24,
    kSTENCIL_INDEX8 = 25,
    kSTENCIL_INDEX16 = 26,
    kDEPTH24_STENCIL8 = 27,
    kLast = 27
} GrGLFormat;
#endif

typedef void* GrGLDrawArraysIndirectCommand_handle;
typedef void* GrGLDrawElementsIndirectCommand_handle;
typedef void* GrGLTextureInfo_handle;
SK_C_API bool GrGLTextureInfo_isProtected(void* self);
typedef void* GrGLFramebufferInfo_handle;
SK_C_API bool GrGLFramebufferInfo_isProtected(void* self);
typedef void* GrGLSurfaceInfo_handle;

#ifdef __cplusplus
}
#endif
#endif // GRGLTYPES_H