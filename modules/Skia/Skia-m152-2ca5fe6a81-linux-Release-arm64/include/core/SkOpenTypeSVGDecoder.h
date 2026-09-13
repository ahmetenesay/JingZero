#ifndef SKOPENTYPESVGDECODER_H
#define SKOPENTYPESVGDECODER_H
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

typedef void* SkOpenTypeSVGDecoder_handle;
SK_C_API uint64_t SkOpenTypeSVGDecoder_approximateSize(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKOPENTYPESVGDECODER_H