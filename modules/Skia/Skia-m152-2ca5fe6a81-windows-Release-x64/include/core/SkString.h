#ifndef SKSTRING_H
#define SKSTRING_H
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

SK_C_API bool sk_SkStrStartsWith(void* string, void* prefixStr);
SK_C_API bool sk_SkStrStartsWith_2(void* string, char prefixChar);
SK_C_API bool sk_SkStrEndsWith(void* string, void* suffixStr);
SK_C_API bool sk_SkStrEndsWith_2(void* string, char suffixChar);
SK_C_API int32_t sk_SkStrStartsWithOneOf(void* string, void* prefixes);
SK_C_API int32_t sk_SkStrFind(void* string, void* substring);
SK_C_API int32_t sk_SkStrFindLastOf(void* string, char subchar);
SK_C_API bool sk_SkStrContains(void* string, void* substring);
SK_C_API bool sk_SkStrContains_2(void* string, char subchar);
SK_C_API void* sk_SkStrAppendU32(void* buffer, uint32_t arg1);
SK_C_API void* sk_SkStrAppendU64(void* buffer, uint64_t arg1, int32_t minDigits);
SK_C_API void* sk_SkStrAppendS32(void* buffer, int32_t arg1);
SK_C_API void* sk_SkStrAppendS64(void* buffer, int64_t arg1, int32_t minDigits);
SK_C_API void* sk_SkStrAppendScalar(void* buffer, float arg1);
typedef void* SkString_handle;
SK_C_API bool SkString_isEmpty(void* self);
SK_C_API uint64_t SkString_size(void* self);
SK_C_API void* SkString_data(void* self);
SK_C_API void* SkString_c_str(void* self);
SK_C_API void* SkString_begin(void* self);
SK_C_API void* SkString_end(void* self);
SK_C_API bool SkString_equals(void* self, void* arg0);
SK_C_API bool SkString_equals_2(void* self, void* text);
SK_C_API bool SkString_equals_3(void* self, void* text, uint64_t len);
SK_C_API bool SkString_startsWith(void* self, void* prefixStr);
SK_C_API bool SkString_startsWith_2(void* self, char prefixChar);
SK_C_API bool SkString_endsWith(void* self, void* suffixStr);
SK_C_API bool SkString_endsWith_2(void* self, char suffixChar);
SK_C_API bool SkString_contains(void* self, void* substring);
SK_C_API bool SkString_contains_2(void* self, char subchar);
SK_C_API int32_t SkString_find(void* self, void* substring);
SK_C_API int32_t SkString_findLastOf(void* self, char subchar);
SK_C_API void* SkString_data_2(void* self);
SK_C_API void* SkString_begin_2(void* self);
SK_C_API void* SkString_end_2(void* self);
SK_C_API void SkString_reset(void* self);
SK_C_API void SkString_resize(void* self, uint64_t len);
SK_C_API void SkString_set(void* self, void* src);
SK_C_API void SkString_set_2(void* self, void* text);
SK_C_API void SkString_set_3(void* self, void* text, uint64_t len);
SK_C_API void SkString_insert(void* self, uint64_t offset, void* text);
SK_C_API void SkString_insert_2(void* self, uint64_t offset, void* text, uint64_t len);
SK_C_API void SkString_insert_3(void* self, uint64_t offset, void* str);
SK_C_API void SkString_insertUnichar(void* self, uint64_t offset, int32_t arg1);
SK_C_API void SkString_insertS32(void* self, uint64_t offset, int32_t value);
SK_C_API void SkString_insertS64(void* self, uint64_t offset, int64_t value, int32_t minDigits);
SK_C_API void SkString_insertU32(void* self, uint64_t offset, uint32_t value);
SK_C_API void SkString_insertU64(void* self, uint64_t offset, uint64_t value, int32_t minDigits);
SK_C_API void SkString_insertHex(void* self, uint64_t offset, uint32_t value, int32_t minDigits);
SK_C_API void SkString_insertScalar(void* self, uint64_t offset, float arg1);
SK_C_API void SkString_append(void* self, void* text);
SK_C_API void SkString_append_2(void* self, void* text, uint64_t len);
SK_C_API void SkString_append_3(void* self, void* str);
SK_C_API void SkString_appendUnichar(void* self, int32_t uni);
SK_C_API void SkString_appendS32(void* self, int32_t value);
SK_C_API void SkString_appendS64(void* self, int64_t value, int32_t minDigits);
SK_C_API void SkString_appendU32(void* self, uint32_t value);
SK_C_API void SkString_appendU64(void* self, uint64_t value, int32_t minDigits);
SK_C_API void SkString_appendHex(void* self, uint32_t value, int32_t minDigits);
SK_C_API void SkString_appendScalar(void* self, float value);
SK_C_API void SkString_prepend(void* self, void* text);
SK_C_API void SkString_prepend_2(void* self, void* text, uint64_t len);
SK_C_API void SkString_prepend_3(void* self, void* str);
SK_C_API void SkString_prependUnichar(void* self, int32_t uni);
SK_C_API void SkString_prependS32(void* self, int32_t value);
SK_C_API void SkString_prependS64(void* self, int32_t value, int32_t minDigits);
SK_C_API void SkString_prependHex(void* self, uint32_t value, int32_t minDigits);
SK_C_API void SkString_prependScalar(void* self, float value);
SK_C_API void SkString_remove(void* self, uint64_t offset, uint64_t length);
SK_C_API void SkString_swap(void* self, void* other);
SK_C_API void* sk_SkStringPrintf();
SK_C_API void sk_swap(void* a, void* b);

#ifdef __cplusplus
}
#endif
#endif // SKSTRING_H