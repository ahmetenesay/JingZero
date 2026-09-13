#ifndef SKARC_H
#define SKARC_H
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

typedef void* SkArc_handle;
SK_C_API void* SkArc_oval(void* self);
SK_C_API float SkArc_startAngle(void* self);
SK_C_API float SkArc_sweepAngle(void* self);
SK_C_API bool SkArc_isWedge(void* self);
SK_C_API void* SkArc_Make(void* oval, float startAngleDegrees, float sweepAngleDegrees, int32_t type);
SK_C_API void* SkArc_Make_2(void* oval, float startAngleDegrees, float sweepAngleDegrees, bool useCenter);

#ifdef __cplusplus
}
#endif
#endif // SKARC_H