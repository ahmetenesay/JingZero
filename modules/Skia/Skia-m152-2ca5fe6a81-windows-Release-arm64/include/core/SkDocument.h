#ifndef SKDOCUMENT_H
#define SKDOCUMENT_H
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

typedef void* SkDocument_handle;
SK_C_API void* SkDocument_beginPage(void* self, float width, float height, void* content);
SK_C_API void SkDocument_endPage(void* self);
SK_C_API void SkDocument_close(void* self);
SK_C_API void SkDocument_abort(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKDOCUMENT_H