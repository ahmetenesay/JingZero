#ifndef SKPATHITER_H
#define SKPATHITER_H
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

typedef void* SkPathIter_handle;
typedef void* SkPathContourIter_handle;

#ifdef __cplusplus
}
#endif
#endif // SKPATHITER_H