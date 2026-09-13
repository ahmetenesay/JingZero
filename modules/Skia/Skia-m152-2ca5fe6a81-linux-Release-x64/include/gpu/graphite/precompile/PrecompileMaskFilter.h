#ifndef PRECOMPILEMASKFILTER_H
#define PRECOMPILEMASKFILTER_H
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

typedef void* skgpu_graphite_PrecompileMaskFilter_handle;
SK_C_API void* skgpu_graphite_PrecompileMaskFilters_Blur();

#ifdef __cplusplus
}
#endif
#endif // PRECOMPILEMASKFILTER_H