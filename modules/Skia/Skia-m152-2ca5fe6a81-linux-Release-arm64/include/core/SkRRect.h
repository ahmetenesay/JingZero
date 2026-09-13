#ifndef SKRRECT_H
#define SKRRECT_H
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

typedef void* SkRRect_handle;
SK_C_API int32_t SkRRect_getType(void* self);
SK_C_API int32_t SkRRect_type(void* self);
SK_C_API bool SkRRect_isEmpty(void* self);
SK_C_API bool SkRRect_isRect(void* self);
SK_C_API bool SkRRect_isOval(void* self);
SK_C_API bool SkRRect_isSimple(void* self);
SK_C_API bool SkRRect_isNinePatch(void* self);
SK_C_API bool SkRRect_isComplex(void* self);
SK_C_API float SkRRect_width(void* self);
SK_C_API float SkRRect_height(void* self);
SK_C_API void* SkRRect_getSimpleRadii(void* self);
SK_C_API void SkRRect_setEmpty(void* self);
SK_C_API void SkRRect_setRect(void* self, void* rect);
SK_C_API void* SkRRect_MakeEmpty();
SK_C_API void* SkRRect_MakeRect(void* r);
SK_C_API void* SkRRect_MakeOval(void* oval);
SK_C_API void* SkRRect_MakeRectXY(void* rect, float xRad, float yRad);
SK_C_API void* SkRRect_MakeRectRadii(void* rect, void* radii);
SK_C_API void SkRRect_setOval(void* self, void* oval);
SK_C_API void SkRRect_setRectXY(void* self, void* rect, float xRad, float yRad);
SK_C_API void SkRRect_setNinePatch(void* self, void* rect, float leftRad, float topRad, float rightRad, float bottomRad);
SK_C_API void SkRRect_setRectRadii(void* self, void* rect, void* radii);
SK_C_API void* SkRRect_rect(void* self);
SK_C_API void* SkRRect_radii(void* self, int32_t corner);
SK_C_API void* SkRRect_getBounds(void* self);
SK_C_API void SkRRect_inset(void* self, float dx, float dy, void* dst);
SK_C_API void SkRRect_inset_2(void* self, float dx, float dy);
SK_C_API void SkRRect_outset(void* self, float dx, float dy, void* dst);
SK_C_API void SkRRect_outset_2(void* self, float dx, float dy);
SK_C_API void SkRRect_offset(void* self, float dx, float dy);
SK_C_API void* SkRRect_makeOffset(void* self, float dx, float dy);
SK_C_API bool SkRRect_contains(void* self, void* point);
SK_C_API bool SkRRect_contains_2(void* self, void* rect);
SK_C_API bool SkRRect_isValid(void* self);
SK_C_API uint64_t SkRRect_writeToMemory(void* self, void* buffer);
SK_C_API uint64_t SkRRect_readFromMemory(void* self, void* buffer, uint64_t length);
SK_C_API void SkRRect_dumpHex(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKRRECT_H