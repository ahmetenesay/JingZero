#ifndef SKSTREAM_H
#define SKSTREAM_H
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

typedef void* SkStream_handle;
SK_C_API uint64_t SkStream_read(void* self, void* buffer, uint64_t size);
SK_C_API uint64_t SkStream_skip(void* self, uint64_t size);
SK_C_API uint64_t SkStream_peek(void* self, void* arg0, uint64_t arg1);
SK_C_API bool SkStream_isAtEnd(void* self);
SK_C_API bool SkStream_readS8(void* self, void* arg0);
SK_C_API bool SkStream_readS16(void* self, void* arg0);
SK_C_API bool SkStream_readS32(void* self, void* arg0);
SK_C_API bool SkStream_readS64(void* self, void* arg0);
SK_C_API bool SkStream_readU8(void* self, void* i);
SK_C_API bool SkStream_readU16(void* self, void* i);
SK_C_API bool SkStream_readU32(void* self, void* i);
SK_C_API bool SkStream_readU64(void* self, void* i);
SK_C_API bool SkStream_readBool(void* self, void* b);
SK_C_API bool SkStream_readScalar(void* self, void* arg0);
SK_C_API bool SkStream_readPackedUInt(void* self, void* arg0);
SK_C_API bool SkStream_rewind(void* self);
SK_C_API bool SkStream_hasPosition(void* self);
SK_C_API uint64_t SkStream_getPosition(void* self);
SK_C_API bool SkStream_seek(void* self, uint64_t arg0);
SK_C_API bool SkStream_move(void* self, int32_t arg0);
SK_C_API bool SkStream_hasLength(void* self);
SK_C_API uint64_t SkStream_getLength(void* self);
SK_C_API void* SkStream_getMemoryBase(void* self);
SK_C_API void* SkStream_getData(void* self);
typedef void* SkStreamRewindable_handle;
SK_C_API bool SkStreamRewindable_rewind(void* self);
typedef void* SkStreamSeekable_handle;
SK_C_API bool SkStreamSeekable_hasPosition(void* self);
SK_C_API uint64_t SkStreamSeekable_getPosition(void* self);
SK_C_API bool SkStreamSeekable_seek(void* self, uint64_t position);
SK_C_API bool SkStreamSeekable_move(void* self, int32_t offset);
typedef void* SkStreamAsset_handle;
SK_C_API bool SkStreamAsset_hasLength(void* self);
SK_C_API uint64_t SkStreamAsset_getLength(void* self);
typedef void* SkStreamMemory_handle;
SK_C_API void* SkStreamMemory_getMemoryBase(void* self);
typedef void* SkWStream_handle;
SK_C_API bool SkWStream_write(void* self, void* buffer, uint64_t size);
SK_C_API void SkWStream_flush(void* self);
SK_C_API uint64_t SkWStream_bytesWritten(void* self);
SK_C_API bool SkWStream_write8(void* self, uint32_t value);
SK_C_API bool SkWStream_write16(void* self, uint32_t value);
SK_C_API bool SkWStream_write32(void* self, uint32_t value);
SK_C_API bool SkWStream_write64(void* self, uint64_t value);
SK_C_API bool SkWStream_writeText(void* self, void* text);
SK_C_API bool SkWStream_newline(void* self);
SK_C_API bool SkWStream_writeDecAsText(void* self, int32_t arg0);
SK_C_API bool SkWStream_writeBigDecAsText(void* self, int64_t arg0, int32_t minDigits);
SK_C_API bool SkWStream_writeHexAsText(void* self, uint32_t arg0, int32_t minDigits);
SK_C_API bool SkWStream_writeScalarAsText(void* self, float arg0);
SK_C_API bool SkWStream_writeBool(void* self, bool v);
SK_C_API bool SkWStream_writeScalar(void* self, float arg0);
SK_C_API bool SkWStream_writePackedUInt(void* self, uint64_t arg0);
SK_C_API bool SkWStream_writeStream(void* self, void* input, uint64_t length);
SK_C_API int32_t SkWStream_SizeOfPackedUInt(uint64_t value);
typedef void* SkNullWStream_handle;
SK_C_API bool SkNullWStream_write(void* self, void* arg0, uint64_t n);
SK_C_API void SkNullWStream_flush(void* self);
SK_C_API uint64_t SkNullWStream_bytesWritten(void* self);
typedef void* SkFILEStream_handle;
SK_C_API bool SkFILEStream_isValid(void* self);
SK_C_API void SkFILEStream_close(void* self);
SK_C_API uint64_t SkFILEStream_read(void* self, void* buffer, uint64_t size);
SK_C_API bool SkFILEStream_isAtEnd(void* self);
SK_C_API bool SkFILEStream_rewind(void* self);
SK_C_API uint64_t SkFILEStream_getPosition(void* self);
SK_C_API bool SkFILEStream_seek(void* self, uint64_t position);
SK_C_API bool SkFILEStream_move(void* self, int32_t offset);
SK_C_API uint64_t SkFILEStream_getLength(void* self);
typedef void* SkMemoryStream_handle;
SK_C_API void SkMemoryStream_setMemory(void* self, void* data, uint64_t length, bool copyData);
SK_C_API void SkMemoryStream_setMemoryOwned(void* self, void* data, uint64_t length);
SK_C_API void* SkMemoryStream_getData(void* self);
SK_C_API void SkMemoryStream_setData(void* self, void* data);
SK_C_API void* SkMemoryStream_getAtPos(void* self);
SK_C_API uint64_t SkMemoryStream_read(void* self, void* buffer, uint64_t size);
SK_C_API bool SkMemoryStream_isAtEnd(void* self);
SK_C_API uint64_t SkMemoryStream_peek(void* self, void* buffer, uint64_t size);
SK_C_API bool SkMemoryStream_rewind(void* self);
SK_C_API uint64_t SkMemoryStream_getPosition(void* self);
SK_C_API bool SkMemoryStream_seek(void* self, uint64_t position);
SK_C_API bool SkMemoryStream_move(void* self, int32_t offset);
SK_C_API uint64_t SkMemoryStream_getLength(void* self);
SK_C_API void* SkMemoryStream_getMemoryBase(void* self);
typedef void* SkFILEWStream_handle;
SK_C_API bool SkFILEWStream_isValid(void* self);
SK_C_API bool SkFILEWStream_write(void* self, void* buffer, uint64_t size);
SK_C_API void SkFILEWStream_flush(void* self);
SK_C_API void SkFILEWStream_fsync(void* self);
SK_C_API uint64_t SkFILEWStream_bytesWritten(void* self);
typedef void* SkDynamicMemoryWStream_handle;
SK_C_API bool SkDynamicMemoryWStream_write(void* self, void* buffer, uint64_t size);
SK_C_API uint64_t SkDynamicMemoryWStream_bytesWritten(void* self);
SK_C_API bool SkDynamicMemoryWStream_read(void* self, void* buffer, uint64_t offset, uint64_t size);
SK_C_API void SkDynamicMemoryWStream_copyTo(void* self, void* dst);
SK_C_API bool SkDynamicMemoryWStream_writeToStream(void* self, void* dst);
SK_C_API void SkDynamicMemoryWStream_copyToAndReset(void* self, void* dst);
SK_C_API bool SkDynamicMemoryWStream_writeToAndReset(void* self, void* dst);
SK_C_API bool SkDynamicMemoryWStream_writeToAndReset_2(void* self, void* dst);
SK_C_API void SkDynamicMemoryWStream_prependToAndReset(void* self, void* dst);
SK_C_API void* SkDynamicMemoryWStream_detachAsData(void* self);
SK_C_API void SkDynamicMemoryWStream_reset(void* self);
SK_C_API void SkDynamicMemoryWStream_padToAlign4(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKSTREAM_H