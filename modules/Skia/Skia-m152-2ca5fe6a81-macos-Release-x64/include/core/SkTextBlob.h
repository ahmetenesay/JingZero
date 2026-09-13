#ifndef SKTEXTBLOB_H
#define SKTEXTBLOB_H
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

typedef void* SkTextBlob_handle;
SK_C_API void* SkTextBlob_bounds(void* self);
SK_C_API uint32_t SkTextBlob_uniqueID(void* self);
SK_C_API int32_t SkTextBlob_getIntercepts(void* self, void* bounds, void* intervals, void* paint);
SK_C_API void* SkTextBlob_MakeFromText(void* text, uint64_t byteLength, void* font, int32_t encoding);
SK_C_API void* SkTextBlob_MakeFromString(void* string, void* font, int32_t encoding);
typedef void* SkTextBlobBuilder_handle;
SK_C_API void* SkTextBlobBuilder_make(void* self);
SK_C_API void* SkTextBlobBuilder_allocRun(void* self, void* font, int32_t count, float x, float y, void* bounds);
SK_C_API void* SkTextBlobBuilder_allocRunPosH(void* self, void* font, int32_t count, float y, void* bounds);
SK_C_API void* SkTextBlobBuilder_allocRunPos(void* self, void* font, int32_t count, void* bounds);
SK_C_API void* SkTextBlobBuilder_allocRunRSXform(void* self, void* font, int32_t count);
SK_C_API void* SkTextBlobBuilder_allocRunText(void* self, void* font, int32_t count, float x, float y, int32_t textByteCount, void* bounds);
SK_C_API void* SkTextBlobBuilder_allocRunTextPosH(void* self, void* font, int32_t count, float y, int32_t textByteCount, void* bounds);
SK_C_API void* SkTextBlobBuilder_allocRunTextPos(void* self, void* font, int32_t count, int32_t textByteCount, void* bounds);
SK_C_API void* SkTextBlobBuilder_allocRunTextRSXform(void* self, void* font, int32_t count, int32_t textByteCount, void* bounds);

#ifdef __cplusplus
}
#endif
#endif // SKTEXTBLOB_H