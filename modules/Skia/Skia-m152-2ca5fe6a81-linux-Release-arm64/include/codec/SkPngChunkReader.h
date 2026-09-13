#ifndef SKPNGCHUNKREADER_H
#define SKPNGCHUNKREADER_H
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

typedef void* SkPngChunkReader_handle;
SK_C_API bool SkPngChunkReader_readChunk(void* self, void* tag, void* data, uint64_t length);

#ifdef __cplusplus
}
#endif
#endif // SKPNGCHUNKREADER_H