#ifndef SKFOURBYTETAG_H
#define SKFOURBYTETAG_H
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

SK_C_API uint32_t sk_SkSetFourByteTag(char a, char b, char c, char d);

#ifdef __cplusplus
}
#endif
#endif // SKFOURBYTETAG_H