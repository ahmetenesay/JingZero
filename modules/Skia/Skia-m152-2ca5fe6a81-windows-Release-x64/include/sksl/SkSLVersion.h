#ifndef SKSLVERSION_H
#define SKSLVERSION_H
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

#ifndef __cplusplus
typedef enum SkSL_Version {
    k100 = 0,
    k300 = 1
} SkSL_Version;
#endif


#ifdef __cplusplus
}
#endif
#endif // SKSLVERSION_H