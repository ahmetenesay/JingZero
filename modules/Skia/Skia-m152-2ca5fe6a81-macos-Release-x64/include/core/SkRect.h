#ifndef SKRECT_H
#define SKRECT_H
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

typedef void* SkIRect_handle;
SK_C_API void* SkIRect_MakeEmpty();
SK_C_API void* SkIRect_MakeWH(int32_t w, int32_t h);
SK_C_API void* SkIRect_MakeSize(void* size);
SK_C_API void* SkIRect_MakePtSize(void* pt, void* size);
SK_C_API void* SkIRect_MakeLTRB(int32_t l, int32_t t, int32_t r, int32_t b);
SK_C_API void* SkIRect_MakeXYWH(int32_t x, int32_t y, int32_t w, int32_t h);
SK_C_API int32_t SkIRect_left(void* self);
SK_C_API int32_t SkIRect_top(void* self);
SK_C_API int32_t SkIRect_right(void* self);
SK_C_API int32_t SkIRect_bottom(void* self);
SK_C_API int32_t SkIRect_x(void* self);
SK_C_API int32_t SkIRect_y(void* self);
SK_C_API void* SkIRect_topLeft(void* self);
SK_C_API int32_t SkIRect_width(void* self);
SK_C_API int32_t SkIRect_height(void* self);
SK_C_API void* SkIRect_size(void* self);
SK_C_API int64_t SkIRect_width64(void* self);
SK_C_API int64_t SkIRect_height64(void* self);
SK_C_API bool SkIRect_isEmpty64(void* self);
SK_C_API bool SkIRect_isEmpty(void* self);
SK_C_API void SkIRect_setEmpty(void* self);
SK_C_API void SkIRect_setLTRB(void* self, int32_t left, int32_t top, int32_t right, int32_t bottom);
SK_C_API void SkIRect_setXYWH(void* self, int32_t x, int32_t y, int32_t width, int32_t height);
SK_C_API void SkIRect_setWH(void* self, int32_t width, int32_t height);
SK_C_API void SkIRect_setSize(void* self, void* size);
SK_C_API void* SkIRect_makeOffset(void* self, int32_t dx, int32_t dy);
SK_C_API void* SkIRect_makeOffset_2(void* self, void* offset);
SK_C_API void* SkIRect_makeInset(void* self, int32_t dx, int32_t dy);
SK_C_API void* SkIRect_makeOutset(void* self, int32_t dx, int32_t dy);
SK_C_API void SkIRect_offset(void* self, int32_t dx, int32_t dy);
SK_C_API void SkIRect_offset_2(void* self, void* delta);
SK_C_API void SkIRect_offsetTo(void* self, int32_t newX, int32_t newY);
SK_C_API void SkIRect_inset(void* self, int32_t dx, int32_t dy);
SK_C_API void SkIRect_outset(void* self, int32_t dx, int32_t dy);
SK_C_API void SkIRect_adjust(void* self, int32_t dL, int32_t dT, int32_t dR, int32_t dB);
SK_C_API bool SkIRect_contains(void* self, int32_t x, int32_t y);
SK_C_API bool SkIRect_contains_2(void* self, void* r);
SK_C_API bool SkIRect_contains_3(void* self, void* r);
SK_C_API bool SkIRect_containsNoEmptyCheck(void* self, void* r);
SK_C_API bool SkIRect_intersect(void* self, void* r);
SK_C_API bool SkIRect_intersect_2(void* self, void* a, void* b);
SK_C_API bool SkIRect_Intersects(void* a, void* b);
SK_C_API void SkIRect_join(void* self, void* r);
SK_C_API void SkIRect_sort(void* self);
SK_C_API void* SkIRect_makeSorted(void* self);
SK_C_API void* SkIRect_asInt32s(void* self);
typedef void* SkRect_handle;
SK_C_API void* SkRect_MakeEmpty();
SK_C_API void* SkRect_MakeWH(float w, float h);
SK_C_API void* SkRect_MakeIWH(int32_t w, int32_t h);
SK_C_API void* SkRect_MakeSize(void* size);
SK_C_API void* SkRect_MakeLTRB(float l, float t, float r, float b);
SK_C_API void* SkRect_MakeXYWH(float x, float y, float w, float h);
SK_C_API void* SkRect_Make(void* size);
SK_C_API void* SkRect_Make_2(void* irect);
SK_C_API bool SkRect_isEmpty(void* self);
SK_C_API bool SkRect_isSorted(void* self);
SK_C_API bool SkRect_isFinite(void* self);
SK_C_API float SkRect_x(void* self);
SK_C_API float SkRect_y(void* self);
SK_C_API float SkRect_left(void* self);
SK_C_API float SkRect_top(void* self);
SK_C_API float SkRect_right(void* self);
SK_C_API float SkRect_bottom(void* self);
SK_C_API float SkRect_width(void* self);
SK_C_API float SkRect_height(void* self);
SK_C_API float SkRect_centerX(void* self);
SK_C_API float SkRect_centerY(void* self);
SK_C_API void* SkRect_center(void* self);
SK_C_API void* SkRect_TL(void* self);
SK_C_API void* SkRect_TR(void* self);
SK_C_API void* SkRect_BL(void* self);
SK_C_API void* SkRect_BR(void* self);
SK_C_API void SkRect_toQuad(void* self, void* quad);
SK_C_API void SkRect_setEmpty(void* self);
SK_C_API void SkRect_set(void* self, void* src);
SK_C_API void SkRect_setLTRB(void* self, float left, float top, float right, float bottom);
SK_C_API void SkRect_set_2(void* self, void* p0, void* p1);
SK_C_API void SkRect_setXYWH(void* self, float x, float y, float width, float height);
SK_C_API void SkRect_setWH(void* self, float width, float height);
SK_C_API void SkRect_setIWH(void* self, int32_t width, int32_t height);
SK_C_API void* SkRect_makeOffset(void* self, float dx, float dy);
SK_C_API void* SkRect_makeOffset_2(void* self, void* v);
SK_C_API void* SkRect_makeInset(void* self, float dx, float dy);
SK_C_API void* SkRect_makeOutset(void* self, float dx, float dy);
SK_C_API void SkRect_offset(void* self, float dx, float dy);
SK_C_API void SkRect_offset_2(void* self, void* delta);
SK_C_API void SkRect_offsetTo(void* self, float newX, float newY);
SK_C_API void SkRect_inset(void* self, float dx, float dy);
SK_C_API void SkRect_outset(void* self, float dx, float dy);
SK_C_API bool SkRect_intersect(void* self, void* r);
SK_C_API bool SkRect_intersect_2(void* self, void* a, void* b);
SK_C_API bool SkRect_intersects(void* self, void* r);
SK_C_API bool SkRect_Intersects(void* a, void* b);
SK_C_API void SkRect_join(void* self, void* r);
SK_C_API void SkRect_joinNonEmptyArg(void* self, void* r);
SK_C_API void SkRect_joinPossiblyEmptyRect(void* self, void* r);
SK_C_API bool SkRect_contains(void* self, float x, float y);
SK_C_API bool SkRect_contains_2(void* self, void* r);
SK_C_API bool SkRect_contains_3(void* self, void* r);
SK_C_API void SkRect_round(void* self, void* dst);
SK_C_API void SkRect_roundOut(void* self, void* dst);
SK_C_API void SkRect_roundOut_2(void* self, void* dst);
SK_C_API void SkRect_roundIn(void* self, void* dst);
SK_C_API void* SkRect_round_2(void* self);
SK_C_API void* SkRect_roundOut_3(void* self);
SK_C_API void* SkRect_roundIn_2(void* self);
SK_C_API void SkRect_sort(void* self);
SK_C_API void* SkRect_makeSorted(void* self);
SK_C_API void* SkRect_asScalars(void* self);
SK_C_API void SkRect_dumpHex(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKRECT_H