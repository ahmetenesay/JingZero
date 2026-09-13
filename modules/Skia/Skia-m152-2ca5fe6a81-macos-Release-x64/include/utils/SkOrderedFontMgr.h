#ifndef SKORDEREDFONTMGR_H
#define SKORDEREDFONTMGR_H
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

typedef void* SkOrderedFontMgr_handle;
SK_C_API void SkOrderedFontMgr_append(void* self, void* arg0);

#ifdef __cplusplus
}
#endif
#endif // SKORDEREDFONTMGR_H