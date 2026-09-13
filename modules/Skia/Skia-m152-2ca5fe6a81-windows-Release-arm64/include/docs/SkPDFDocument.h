#ifndef SKPDFDOCUMENT_H
#define SKPDFDOCUMENT_H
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

typedef void* SkPDF_AttributeList_handle;
SK_C_API void SkPDF_AttributeList_appendInt(void* self, void* owner, void* name, int32_t value);
SK_C_API void SkPDF_AttributeList_appendFloat(void* self, void* owner, void* name, float value);
SK_C_API void SkPDF_AttributeList_appendName(void* self, void* owner, void* name, void* value);
SK_C_API void SkPDF_AttributeList_appendTextString(void* self, void* owner, void* name, void* value);
SK_C_API void SkPDF_AttributeList_appendTextString_2(void* self, void* owner, void* name, void* value);
typedef void* SkPDF_StructureElementNode_handle;
typedef void* SkPDF_DateTime_handle;
SK_C_API void SkPDF_DateTime_toISO8601(void* self, void* dst);
typedef void* SkPDF_Metadata_handle;
SK_C_API void SkPDF_SetNodeId(void* dst, int32_t nodeID);
SK_C_API void* SkPDF_MakeDocument(void* stream, void* metadata);
SK_C_API void* SkPDF_MakeDocument_2(void* stream);

#ifdef __cplusplus
}
#endif
#endif // SKPDFDOCUMENT_H