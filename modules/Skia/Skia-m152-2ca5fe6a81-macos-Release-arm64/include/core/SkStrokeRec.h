#ifndef SKSTROKEREC_H
#define SKSTROKEREC_H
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

typedef void* SkStrokeRec_handle;
SK_C_API int32_t SkStrokeRec_getStyle(void* self);
SK_C_API float SkStrokeRec_getWidth(void* self);
SK_C_API float SkStrokeRec_getMiter(void* self);
SK_C_API int32_t SkStrokeRec_getCap(void* self);
SK_C_API int32_t SkStrokeRec_getJoin(void* self);
SK_C_API bool SkStrokeRec_isHairlineStyle(void* self);
SK_C_API bool SkStrokeRec_isFillStyle(void* self);
SK_C_API void SkStrokeRec_setFillStyle(void* self);
SK_C_API void SkStrokeRec_setHairlineStyle(void* self);
SK_C_API void SkStrokeRec_setStrokeStyle(void* self, float width, bool strokeAndFill);
SK_C_API void SkStrokeRec_setStrokeParams(void* self, int32_t cap, int32_t join, float miterLimit);
SK_C_API float SkStrokeRec_getResScale(void* self);
SK_C_API void SkStrokeRec_setResScale(void* self, float rs);
SK_C_API bool SkStrokeRec_needToApply(void* self);
SK_C_API void SkStrokeRec_applyToPaint(void* self, void* paint);
SK_C_API float SkStrokeRec_getInflationRadius(void* self);
SK_C_API float SkStrokeRec_GetInflationRadius(void* arg0, int32_t arg1);
SK_C_API float SkStrokeRec_GetInflationRadius_2(int32_t arg0, float miterLimit, int32_t arg2, float strokeWidth);
SK_C_API bool SkStrokeRec_hasEqualEffect(void* self, void* other);

#ifdef __cplusplus
}
#endif
#endif // SKSTROKEREC_H