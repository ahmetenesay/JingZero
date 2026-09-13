#ifndef SKFONTCONFIGINTERFACE_H
#define SKFONTCONFIGINTERFACE_H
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

typedef void* SkFontConfigInterface_handle;
SK_C_API void* SkFontConfigInterface_RefGlobal();
SK_C_API void SkFontConfigInterface_SetGlobal(void* fc);
SK_C_API bool SkFontConfigInterface_matchFamilyName(void* self, void* familyName, void* requested, void* outFontIdentifier, void* outFamilyName, void* outStyle);
SK_C_API void* SkFontConfigInterface_openStream(void* self, void* arg0);
SK_C_API void* SkFontConfigInterface_GetSingletonDirectInterface();

#ifdef __cplusplus
}
#endif
#endif // SKFONTCONFIGINTERFACE_H