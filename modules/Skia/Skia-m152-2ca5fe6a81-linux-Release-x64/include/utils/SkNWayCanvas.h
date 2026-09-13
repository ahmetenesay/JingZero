#ifndef SKNWAYCANVAS_H
#define SKNWAYCANVAS_H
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

typedef void* SkNWayCanvas_handle;
SK_C_API void SkNWayCanvas_addCanvas(void* self, void* arg0);
SK_C_API void SkNWayCanvas_removeCanvas(void* self, void* arg0);
SK_C_API void SkNWayCanvas_removeAll(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKNWAYCANVAS_H