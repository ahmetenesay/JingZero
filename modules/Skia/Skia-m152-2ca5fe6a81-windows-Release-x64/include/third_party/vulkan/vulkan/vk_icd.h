#ifndef VK_ICD_H
#define VK_ICD_H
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

SK_C_API void sk_set_loader_magic_value(void* pNewObject);
SK_C_API bool sk_valid_loader_magic_value(void* pNewObject);
#ifndef __cplusplus
typedef enum VkIcdWsiPlatform {
    VK_ICD_WSI_PLATFORM_MIR = 0,
    VK_ICD_WSI_PLATFORM_WAYLAND = 1,
    VK_ICD_WSI_PLATFORM_WIN32 = 2,
    VK_ICD_WSI_PLATFORM_XCB = 3,
    VK_ICD_WSI_PLATFORM_XLIB = 4,
    VK_ICD_WSI_PLATFORM_ANDROID = 5,
    VK_ICD_WSI_PLATFORM_MACOS = 6,
    VK_ICD_WSI_PLATFORM_IOS = 7,
    VK_ICD_WSI_PLATFORM_DISPLAY = 8,
    VK_ICD_WSI_PLATFORM_HEADLESS = 9,
    VK_ICD_WSI_PLATFORM_METAL = 10,
    VK_ICD_WSI_PLATFORM_DIRECTFB = 11,
    VK_ICD_WSI_PLATFORM_VI = 12,
    VK_ICD_WSI_PLATFORM_GGP = 13,
    VK_ICD_WSI_PLATFORM_SCREEN = 14,
    VK_ICD_WSI_PLATFORM_FUCHSIA = 15
} VkIcdWsiPlatform;
#endif

typedef void* VkIcdSurfaceBase_handle;
typedef void* VkIcdSurfaceDisplay_handle;
typedef void* VkIcdSurfaceHeadless_handle;

#ifdef __cplusplus
}
#endif
#endif // VK_ICD_H