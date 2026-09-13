#ifndef VK_LAYER_H
#define VK_LAYER_H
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
typedef enum VkNegotiateLayerStructType {
    LAYER_NEGOTIATE_UNINTIALIZED = 0,
    LAYER_NEGOTIATE_INTERFACE_STRUCT = 1
} VkNegotiateLayerStructType;
#endif

typedef void* VkNegotiateLayerInterface_handle;
#ifndef __cplusplus
typedef enum VkLayerFunction_ {
    VK_LAYER_LINK_INFO = 0,
    VK_LOADER_DATA_CALLBACK = 1,
    VK_LOADER_LAYER_CREATE_DEVICE_CALLBACK = 2,
    VK_LOADER_FEATURES = 3
} VkLayerFunction_;
#endif

typedef void* VkLayerInstanceLink__handle;
typedef void* VkLayerDeviceInfo__handle;
#ifndef __cplusplus
typedef enum VkLoaderFeastureFlagBits {
    VK_LOADER_FEATURE_PHYSICAL_DEVICE_SORTING = 1
} VkLoaderFeastureFlagBits;
#endif

typedef void* VkLayerInstanceCreateInfo_handle;
typedef void* VkLayerDeviceLink__handle;
typedef void* VkLayerDeviceCreateInfo_handle;

#ifdef __cplusplus
}
#endif
#endif // VK_LAYER_H