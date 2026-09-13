#ifndef SKCANVASSTATEUTILS_H
#define SKCANVASSTATEUTILS_H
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

typedef void* SkCanvasStateUtils_handle;
SK_C_API void* SkCanvasStateUtils_CaptureCanvasState(void* canvas);
SK_C_API void SkCanvasStateUtils_ReleaseCanvasState(void* state);

#ifdef __cplusplus
}
#endif
#endif // SKCANVASSTATEUTILS_H