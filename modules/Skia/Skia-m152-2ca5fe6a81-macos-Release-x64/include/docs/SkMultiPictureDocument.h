#ifndef SKMULTIPICTUREDOCUMENT_H
#define SKMULTIPICTUREDOCUMENT_H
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

typedef void* SkDocumentPage_handle;
SK_C_API int32_t SkMultiPictureDocument_ReadPageCount(void* src);
SK_C_API bool SkMultiPictureDocument_Read(void* src, void* dstArray, int32_t dstArrayCount, void* arg3);

#ifdef __cplusplus
}
#endif
#endif // SKMULTIPICTUREDOCUMENT_H