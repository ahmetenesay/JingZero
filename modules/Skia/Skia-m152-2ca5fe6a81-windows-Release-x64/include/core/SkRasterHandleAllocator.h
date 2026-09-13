#ifndef SKRASTERHANDLEALLOCATOR_H
#define SKRASTERHANDLEALLOCATOR_H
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

typedef void* SkRasterHandleAllocator_handle;
SK_C_API bool SkRasterHandleAllocator_allocHandle(void* self, void* arg0, void* arg1);

#ifdef __cplusplus
}
#endif
#endif // SKRASTERHANDLEALLOCATOR_H