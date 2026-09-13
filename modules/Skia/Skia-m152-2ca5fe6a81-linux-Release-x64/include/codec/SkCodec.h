#ifndef SKCODEC_H
#define SKCODEC_H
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

typedef void* SkCodec_handle;
SK_C_API uint64_t SkCodec_MinBufferedBytesNeeded();
SK_C_API void* SkCodec_ResultToString(int32_t arg0);
SK_C_API void* SkCodec_getInfo(void* self);
SK_C_API void* SkCodec_dimensions(void* self);
SK_C_API void* SkCodec_bounds(void* self);
SK_C_API void* SkCodec_getICCProfile(void* self);
SK_C_API void* SkCodec_getHdrMetadata(void* self);
SK_C_API bool SkCodec_hasHighBitDepthEncodedData(void* self);
SK_C_API int32_t SkCodec_getOrigin(void* self);
SK_C_API void* SkCodec_getScaledDimensions(void* self, float desiredScale);
SK_C_API bool SkCodec_getValidSubset(void* self, void* desiredSubset);
SK_C_API int32_t SkCodec_getEncodedFormat(void* self);
SK_C_API int32_t SkCodec_getPixels(void* self, void* info, void* pixels, uint64_t rowBytes, void* arg3);
SK_C_API int32_t SkCodec_getPixels_2(void* self, void* info, void* pixels, uint64_t rowBytes);
SK_C_API int32_t SkCodec_getPixels_3(void* self, void* pm, void* opts);
SK_C_API bool SkCodec_queryYUVAInfo(void* self, void* supportedDataTypes, void* yuvaPixmapInfo);
SK_C_API int32_t SkCodec_getYUVAPlanes(void* self, void* yuvaPixmaps);
SK_C_API int32_t SkCodec_startIncrementalDecode(void* self, void* dstInfo, void* dst, uint64_t rowBytes, void* arg3);
SK_C_API int32_t SkCodec_startIncrementalDecode_2(void* self, void* dstInfo, void* dst, uint64_t rowBytes);
SK_C_API int32_t SkCodec_incrementalDecode(void* self, void* rowsDecoded);
SK_C_API int32_t SkCodec_startScanlineDecode(void* self, void* dstInfo, void* options);
SK_C_API int32_t SkCodec_startScanlineDecode_2(void* self, void* dstInfo);
SK_C_API int32_t SkCodec_getScanlines(void* self, void* dst, int32_t countLines, uint64_t rowBytes);
SK_C_API bool SkCodec_skipScanlines(void* self, int32_t countLines);
SK_C_API int32_t SkCodec_getScanlineOrder(void* self);
SK_C_API int32_t SkCodec_nextScanline(void* self);
SK_C_API int32_t SkCodec_outputScanline(void* self, int32_t inputScanline);
SK_C_API int32_t SkCodec_getFrameCount(void* self);
SK_C_API bool SkCodec_getFrameInfo(void* self, int32_t index, void* info);
SK_C_API int32_t SkCodec_getRepetitionCount(void* self);
SK_C_API int32_t SkCodec_isAnimated(void* self);
typedef void* SkCodecs_Decoder_handle;
SK_C_API void SkCodecs_Register(void* d);

#ifdef __cplusplus
}
#endif
#endif // SKCODEC_H