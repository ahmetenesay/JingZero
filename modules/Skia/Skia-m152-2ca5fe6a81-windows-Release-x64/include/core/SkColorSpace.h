#ifndef SKCOLORSPACE_H
#define SKCOLORSPACE_H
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

typedef void* SkColorSpacePrimaries_handle;
SK_C_API bool SkColorSpacePrimaries_toXYZD50(void* self, void* toXYZD50);
#ifndef __cplusplus
typedef enum SkNamedPrimaries_CicpId {
    kRec709 = 1,
    kRec470SystemM = 4,
    kRec470SystemBG = 5,
    kRec601 = 6,
    kSMPTE_ST_240 = 7,
    kGenericFilm = 8,
    kRec2020 = 9,
    kSMPTE_ST_428_1 = 10,
    kSMPTE_RP_431_2 = 11,
    kSMPTE_EG_432_1 = 12,
    kITU_T_H273_Value22 = 22
} SkNamedPrimaries_CicpId;
#endif

#ifndef __cplusplus
typedef enum SkNamedTransferFn_CicpId {
    kRec709 = 1,
    kRec470SystemM = 4,
    kRec470SystemBG = 5,
    kRec601 = 6,
    kSMPTE_ST_240 = 7,
    kLinear = 8,
    kIEC61966_2_4 = 11,
    kIEC61966_2_1 = 13,
    kSRGB = 13,
    kRec2020_10bit = 14,
    kRec2020_12bit = 15,
    kPQ = 16,
    kSMPTE_ST_428_1 = 17,
    kHLG = 18
} SkNamedTransferFn_CicpId;
#endif

typedef void* SkColorSpace_handle;
SK_C_API void* SkColorSpace_MakeSRGB();
SK_C_API void* SkColorSpace_MakeSRGBLinear();
SK_C_API void* SkColorSpace_MakeRGB(void* transferFn, void* toXYZ);
SK_C_API void* SkColorSpace_MakeCICP(int32_t color_primaries, int32_t transfer_characteristics);
SK_C_API void* SkColorSpace_Make(void* arg0);
SK_C_API void SkColorSpace_toProfile(void* self, void* arg0);
SK_C_API bool SkColorSpace_gammaCloseToSRGB(void* self);
SK_C_API bool SkColorSpace_gammaIsLinear(void* self);
SK_C_API bool SkColorSpace_isNumericalTransferFn(void* self, void* fn);
SK_C_API bool SkColorSpace_toXYZD50(void* self, void* toXYZD50);
SK_C_API uint32_t SkColorSpace_toXYZD50Hash(void* self);
SK_C_API void* SkColorSpace_makeLinearGamma(void* self);
SK_C_API void* SkColorSpace_makeSRGBGamma(void* self);
SK_C_API void* SkColorSpace_makeColorSpin(void* self);
SK_C_API bool SkColorSpace_isSRGB(void* self);
SK_C_API uint64_t SkColorSpace_writeToMemory(void* self, void* memory);
SK_C_API void* SkColorSpace_Deserialize(void* data, uint64_t length);
SK_C_API bool SkColorSpace_Equals(void* arg0, void* arg1);
SK_C_API void SkColorSpace_transferFn(void* self, void* gabcdef);
SK_C_API void SkColorSpace_transferFn_2(void* self, void* fn);
SK_C_API void SkColorSpace_invTransferFn(void* self, void* fn);
SK_C_API void SkColorSpace_gamutTransformTo(void* self, void* dst, void* src_to_dst);
SK_C_API uint32_t SkColorSpace_transferFnHash(void* self);
SK_C_API uint64_t SkColorSpace_hash(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKCOLORSPACE_H