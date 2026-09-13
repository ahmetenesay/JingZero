#ifndef SKHIGHCONTRASTFILTER_H
#define SKHIGHCONTRASTFILTER_H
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

typedef void* SkHighContrastConfig_handle;
SK_C_API bool SkHighContrastConfig_isValid(void* self);
typedef void* SkHighContrastFilter_handle;

#ifdef __cplusplus
}
#endif
#endif // SKHIGHCONTRASTFILTER_H