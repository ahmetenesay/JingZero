#ifndef SKPICTURE_H
#define SKPICTURE_H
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

typedef void* SkPicture_handle;
SK_C_API void* SkPicture_MakeFromStream(void* stream, void* procs);
SK_C_API void* SkPicture_MakeFromData(void* data, void* procs);
SK_C_API void* SkPicture_MakeFromData_2(void* data, uint64_t size, void* procs);
SK_C_API void SkPicture_playback(void* self, void* canvas, void* callback);
SK_C_API void* SkPicture_cullRect(void* self);
SK_C_API uint32_t SkPicture_uniqueID(void* self);
SK_C_API void SkPicture_serialize(void* self, void* stream, void* procs);
SK_C_API void* SkPicture_MakePlaceholder(void* cull);
SK_C_API int32_t SkPicture_approximateOpCount(void* self, bool nested);
SK_C_API uint64_t SkPicture_approximateBytesUsed(void* self);
SK_C_API void* SkPicture_makeShader(void* self, int32_t tmx, int32_t tmy, int32_t mode, void* localMatrix, void* tileRect);
SK_C_API void* SkPicture_makeShader_2(void* self, int32_t tmx, int32_t tmy, int32_t mode);

#ifdef __cplusplus
}
#endif
#endif // SKPICTURE_H