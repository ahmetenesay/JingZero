#ifndef SKPERLINNOISESHADER_H
#define SKPERLINNOISESHADER_H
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

SK_C_API void* SkShaders_MakeFractalNoise(float baseFrequencyX, float baseFrequencyY, int32_t numOctaves, float seed, void* tileSize);
SK_C_API void* SkShaders_MakeTurbulence(float baseFrequencyX, float baseFrequencyY, int32_t numOctaves, float seed, void* tileSize);

#ifdef __cplusplus
}
#endif
#endif // SKPERLINNOISESHADER_H