#ifndef NOMINMAX
#define NOMINMAX
#endif
#ifndef WIN32_LEAN_AND_MEAN
#define WIN32_LEAN_AND_MEAN
#endif
#include <memory>
#include <utility>
#include <cstdint>
#include <cstddef>
#include <cstdio>
#ifdef _WIN32
  #define SK_C_API __declspec(dllexport)
#else
  #define SK_C_API __attribute__((visibility("default")))
#endif
#include "include/core/SkStream.h"
#include "include/core/SkTypes.h"
#include "include/core/SkRefCnt.h"
#include "include/core/SkPoint.h"
#include "include/core/SkPoint3.h"
#include "include/core/SkSize.h"
#include "include/core/SkRect.h"
#include "include/core/SkRRect.h"
#include "include/core/SkMatrix.h"
#include "include/core/SkM44.h"
#include "include/core/SkColor.h"
#include "include/core/SkColorSpace.h"
#include "include/core/SkColorFilter.h"
#include "include/core/SkColorTable.h"
#include "include/core/SkPaint.h"
#include "include/core/SkCanvas.h"
#include "include/core/SkImage.h"
#include "include/core/SkData.h"
#include "include/core/SkSurface.h"
#include "include/core/SkSurfaceProps.h"
#include "include/core/SkCapabilities.h"
#include "include/core/SkPicture.h"
#include "include/core/SkPath.h"
#include "include/core/SkPathBuilder.h"
#include "include/core/SkPathEffect.h"
#include "include/core/SkMaskFilter.h"
#include "include/core/SkShader.h"
#include "include/core/SkTypeface.h"
#include "include/core/SkFont.h"
#include "include/core/SkFontMetrics.h"
#include "include/core/SkFontMgr.h"
#include "include/core/SkFontArguments.h"
#include "include/core/SkBitmap.h"
#include "include/core/SkPixmap.h"
#include "include/core/SkPixelRef.h"
#include "include/core/SkVertices.h"
#include "include/core/SkTextBlob.h"
#include "include/core/SkBlender.h"
#include "include/core/SkStrikeRef.h"
#include "include/core/SkSpan.h"
#include "include/core/SkMesh.h"
#include "include/core/SkDrawable.h"
#include "include/core/SkFlattenable.h"
#include "include/core/SkSamplingOptions.h"
#include "include/core/SkString.h"
#include "include/core/SkStream.h"
#include "include/core/SkBBHFactory.h"
#include "include/gpu/ganesh/GrDirectContext.h"
#include "include/gpu/ganesh/GrBackendSurface.h"
#include "include/gpu/ganesh/GrContextThreadSafeProxy.h"
#ifdef _WIN32
#include "include/gpu/ganesh/d3d/GrD3DTypes.h"
#endif
#include "include/gpu/ganesh/gl/GrGLInterface.h"
#include "include/gpu/graphite/Context.h"
#include "include/gpu/graphite/BackendTexture.h"
#include "include/gpu/graphite/Recorder.h"
#include "include/gpu/graphite/precompile/PrecompileBlender.h"
#include "include/gpu/graphite/precompile/PrecompileColorFilter.h"
#include "include/gpu/graphite/precompile/PrecompileShader.h"
#include "include/gpu/graphite/precompile/PrecompileMaskFilter.h"
#include "include/codec/SkCodec.h"
#include "include/codec/SkCodecAnimation.h"
#include "include/codec/SkAndroidCodec.h"

extern "C" SK_C_API uint64_t SkStream_read(void* self, void* buffer, uint64_t size) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<uint64_t>(_self->read((void *)buffer, size));
}

extern "C" SK_C_API uint64_t SkStream_skip(void* self, uint64_t size) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<uint64_t>(_self->skip(size));
}

extern "C" SK_C_API uint64_t SkStream_peek(void* self, void* arg0, uint64_t arg1) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<uint64_t>(_self->peek((void *)arg0, arg1));
}

extern "C" SK_C_API bool SkStream_isAtEnd(void* self) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->isAtEnd());
}

extern "C" SK_C_API bool SkStream_readS8(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->readS8((signed char *)arg0));
}

extern "C" SK_C_API bool SkStream_readS16(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->readS16((short *)arg0));
}

extern "C" SK_C_API bool SkStream_readS32(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->readS32((int32_t *)arg0));
}

extern "C" SK_C_API bool SkStream_readS64(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->readS64((int64_t *)arg0));
}

extern "C" SK_C_API bool SkStream_readU8(void* self, void* i) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->readU8((unsigned char *)i));
}

extern "C" SK_C_API bool SkStream_readU16(void* self, void* i) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->readU16((unsigned short *)i));
}

extern "C" SK_C_API bool SkStream_readU32(void* self, void* i) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->readU32((uint32_t *)i));
}

extern "C" SK_C_API bool SkStream_readU64(void* self, void* i) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->readU64((uint64_t *)i));
}

extern "C" SK_C_API bool SkStream_readBool(void* self, void* b) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->readBool((bool *)b));
}

extern "C" SK_C_API bool SkStream_readScalar(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->readScalar((float *)arg0));
}

extern "C" SK_C_API bool SkStream_readPackedUInt(void* self, void* arg0) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->readPackedUInt((size_t *)arg0));
}

extern "C" SK_C_API bool SkStream_rewind(void* self) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->rewind());
}

extern "C" SK_C_API bool SkStream_hasPosition(void* self) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->hasPosition());
}

extern "C" SK_C_API uint64_t SkStream_getPosition(void* self) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<uint64_t>(_self->getPosition());
}

extern "C" SK_C_API bool SkStream_seek(void* self, uint64_t arg0) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->seek(arg0));
}

extern "C" SK_C_API bool SkStream_move(void* self, int32_t arg0) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->move(arg0));
}

extern "C" SK_C_API bool SkStream_hasLength(void* self) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<bool>(_self->hasLength());
}

extern "C" SK_C_API uint64_t SkStream_getLength(void* self) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return static_cast<uint64_t>(_self->getLength());
}

extern "C" SK_C_API void* SkStream_getMemoryBase(void* self) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return (void*)(_self->getMemoryBase());
}

extern "C" SK_C_API void* SkStream_getData(void* self) {
    auto* _self = reinterpret_cast<SkStream*>(self);
    return (void*)(_self->getData().release());
}

extern "C" SK_C_API bool SkStreamRewindable_rewind(void* self) {
    auto* _self = reinterpret_cast<SkStreamRewindable*>(self);
    return static_cast<bool>(_self->rewind());
}

extern "C" SK_C_API bool SkStreamSeekable_hasPosition(void* self) {
    auto* _self = reinterpret_cast<SkStreamSeekable*>(self);
    return static_cast<bool>(_self->hasPosition());
}

extern "C" SK_C_API uint64_t SkStreamSeekable_getPosition(void* self) {
    auto* _self = reinterpret_cast<SkStreamSeekable*>(self);
    return static_cast<uint64_t>(_self->getPosition());
}

extern "C" SK_C_API bool SkStreamSeekable_seek(void* self, uint64_t position) {
    auto* _self = reinterpret_cast<SkStreamSeekable*>(self);
    return static_cast<bool>(_self->seek(position));
}

extern "C" SK_C_API bool SkStreamSeekable_move(void* self, int32_t offset) {
    auto* _self = reinterpret_cast<SkStreamSeekable*>(self);
    return static_cast<bool>(_self->move(offset));
}

extern "C" SK_C_API bool SkStreamAsset_hasLength(void* self) {
    auto* _self = reinterpret_cast<SkStreamAsset*>(self);
    return static_cast<bool>(_self->hasLength());
}

extern "C" SK_C_API uint64_t SkStreamAsset_getLength(void* self) {
    auto* _self = reinterpret_cast<SkStreamAsset*>(self);
    return static_cast<uint64_t>(_self->getLength());
}

extern "C" SK_C_API void* SkStreamMemory_getMemoryBase(void* self) {
    auto* _self = reinterpret_cast<SkStreamMemory*>(self);
    return (void*)(_self->getMemoryBase());
}

extern "C" SK_C_API bool SkWStream_write(void* self, void* buffer, uint64_t size) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->write((const void *)buffer, size));
}

extern "C" SK_C_API void SkWStream_flush(void* self) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    _self->flush();
}

extern "C" SK_C_API uint64_t SkWStream_bytesWritten(void* self) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<uint64_t>(_self->bytesWritten());
}

extern "C" SK_C_API bool SkWStream_write8(void* self, uint32_t value) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->write8(value));
}

extern "C" SK_C_API bool SkWStream_write16(void* self, uint32_t value) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->write16(value));
}

extern "C" SK_C_API bool SkWStream_write32(void* self, uint32_t value) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->write32(value));
}

extern "C" SK_C_API bool SkWStream_write64(void* self, uint64_t value) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->write64(value));
}

extern "C" SK_C_API bool SkWStream_writeText(void* self, void* text) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->writeText(reinterpret_cast<char*>(text)));
}

extern "C" SK_C_API bool SkWStream_newline(void* self) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->newline());
}

extern "C" SK_C_API bool SkWStream_writeDecAsText(void* self, int32_t arg0) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->writeDecAsText(arg0));
}

extern "C" SK_C_API bool SkWStream_writeBigDecAsText(void* self, int64_t arg0, int32_t minDigits) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->writeBigDecAsText(arg0, minDigits));
}

extern "C" SK_C_API bool SkWStream_writeHexAsText(void* self, uint32_t arg0, int32_t minDigits) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->writeHexAsText(arg0, minDigits));
}

extern "C" SK_C_API bool SkWStream_writeScalarAsText(void* self, float arg0) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->writeScalarAsText(arg0));
}

extern "C" SK_C_API bool SkWStream_writeBool(void* self, bool v) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->writeBool(v));
}

extern "C" SK_C_API bool SkWStream_writeScalar(void* self, float arg0) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->writeScalar(arg0));
}

extern "C" SK_C_API bool SkWStream_writePackedUInt(void* self, uint64_t arg0) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->writePackedUInt(arg0));
}

extern "C" SK_C_API bool SkWStream_writeStream(void* self, void* input, uint64_t length) {
    auto* _self = reinterpret_cast<SkWStream*>(self);
    return static_cast<bool>(_self->writeStream((SkStream *)input, length));
}

extern "C" SK_C_API int32_t SkWStream_SizeOfPackedUInt(uint64_t value) {
    return static_cast<int32_t>(SkWStream::SizeOfPackedUInt(value));
}

extern "C" SK_C_API bool SkNullWStream_write(void* self, void* arg0, uint64_t n) {
    auto* _self = reinterpret_cast<SkNullWStream*>(self);
    return static_cast<bool>(_self->write((const void *)arg0, n));
}

extern "C" SK_C_API void SkNullWStream_flush(void* self) {
    auto* _self = reinterpret_cast<SkNullWStream*>(self);
    _self->flush();
}

extern "C" SK_C_API uint64_t SkNullWStream_bytesWritten(void* self) {
    auto* _self = reinterpret_cast<SkNullWStream*>(self);
    return static_cast<uint64_t>(_self->bytesWritten());
}

extern "C" SK_C_API bool SkFILEStream_isValid(void* self) {
    auto* _self = reinterpret_cast<SkFILEStream*>(self);
    return static_cast<bool>(_self->isValid());
}

extern "C" SK_C_API void SkFILEStream_close(void* self) {
    auto* _self = reinterpret_cast<SkFILEStream*>(self);
    _self->close();
}

extern "C" SK_C_API uint64_t SkFILEStream_read(void* self, void* buffer, uint64_t size) {
    auto* _self = reinterpret_cast<SkFILEStream*>(self);
    return static_cast<uint64_t>(_self->read((void *)buffer, size));
}

extern "C" SK_C_API bool SkFILEStream_isAtEnd(void* self) {
    auto* _self = reinterpret_cast<SkFILEStream*>(self);
    return static_cast<bool>(_self->isAtEnd());
}

extern "C" SK_C_API bool SkFILEStream_rewind(void* self) {
    auto* _self = reinterpret_cast<SkFILEStream*>(self);
    return static_cast<bool>(_self->rewind());
}

extern "C" SK_C_API uint64_t SkFILEStream_getPosition(void* self) {
    auto* _self = reinterpret_cast<SkFILEStream*>(self);
    return static_cast<uint64_t>(_self->getPosition());
}

extern "C" SK_C_API bool SkFILEStream_seek(void* self, uint64_t position) {
    auto* _self = reinterpret_cast<SkFILEStream*>(self);
    return static_cast<bool>(_self->seek(position));
}

extern "C" SK_C_API bool SkFILEStream_move(void* self, int32_t offset) {
    auto* _self = reinterpret_cast<SkFILEStream*>(self);
    return static_cast<bool>(_self->move(offset));
}

extern "C" SK_C_API uint64_t SkFILEStream_getLength(void* self) {
    auto* _self = reinterpret_cast<SkFILEStream*>(self);
    return static_cast<uint64_t>(_self->getLength());
}

extern "C" SK_C_API void SkMemoryStream_setMemory(void* self, void* data, uint64_t length, bool copyData) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    _self->setMemory((const void *)data, length, copyData);
}

extern "C" SK_C_API void SkMemoryStream_setMemoryOwned(void* self, void* data, uint64_t length) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    _self->setMemoryOwned((const void *)data, length);
}

extern "C" SK_C_API void* SkMemoryStream_getData(void* self) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    return (void*)(_self->getData().release());
}

extern "C" SK_C_API void SkMemoryStream_setData(void* self, void* data) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    _self->setData(sk_ref_sp(reinterpret_cast<SkData*>(data)));
}

extern "C" SK_C_API void* SkMemoryStream_getAtPos(void* self) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    return (void*)(_self->getAtPos());
}

extern "C" SK_C_API uint64_t SkMemoryStream_read(void* self, void* buffer, uint64_t size) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    return static_cast<uint64_t>(_self->read((void *)buffer, size));
}

extern "C" SK_C_API bool SkMemoryStream_isAtEnd(void* self) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    return static_cast<bool>(_self->isAtEnd());
}

extern "C" SK_C_API uint64_t SkMemoryStream_peek(void* self, void* buffer, uint64_t size) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    return static_cast<uint64_t>(_self->peek((void *)buffer, size));
}

extern "C" SK_C_API bool SkMemoryStream_rewind(void* self) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    return static_cast<bool>(_self->rewind());
}

extern "C" SK_C_API uint64_t SkMemoryStream_getPosition(void* self) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    return static_cast<uint64_t>(_self->getPosition());
}

extern "C" SK_C_API bool SkMemoryStream_seek(void* self, uint64_t position) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    return static_cast<bool>(_self->seek(position));
}

extern "C" SK_C_API bool SkMemoryStream_move(void* self, int32_t offset) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    return static_cast<bool>(_self->move(offset));
}

extern "C" SK_C_API uint64_t SkMemoryStream_getLength(void* self) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    return static_cast<uint64_t>(_self->getLength());
}

extern "C" SK_C_API void* SkMemoryStream_getMemoryBase(void* self) {
    auto* _self = reinterpret_cast<SkMemoryStream*>(self);
    return (void*)(_self->getMemoryBase());
}

extern "C" SK_C_API bool SkFILEWStream_isValid(void* self) {
    auto* _self = reinterpret_cast<SkFILEWStream*>(self);
    return static_cast<bool>(_self->isValid());
}

extern "C" SK_C_API bool SkFILEWStream_write(void* self, void* buffer, uint64_t size) {
    auto* _self = reinterpret_cast<SkFILEWStream*>(self);
    return static_cast<bool>(_self->write((const void *)buffer, size));
}

extern "C" SK_C_API void SkFILEWStream_flush(void* self) {
    auto* _self = reinterpret_cast<SkFILEWStream*>(self);
    _self->flush();
}

extern "C" SK_C_API void SkFILEWStream_fsync(void* self) {
    auto* _self = reinterpret_cast<SkFILEWStream*>(self);
    _self->fsync();
}

extern "C" SK_C_API uint64_t SkFILEWStream_bytesWritten(void* self) {
    auto* _self = reinterpret_cast<SkFILEWStream*>(self);
    return static_cast<uint64_t>(_self->bytesWritten());
}

extern "C" SK_C_API bool SkDynamicMemoryWStream_write(void* self, void* buffer, uint64_t size) {
    auto* _self = reinterpret_cast<SkDynamicMemoryWStream*>(self);
    return static_cast<bool>(_self->write((const void *)buffer, size));
}

extern "C" SK_C_API uint64_t SkDynamicMemoryWStream_bytesWritten(void* self) {
    auto* _self = reinterpret_cast<SkDynamicMemoryWStream*>(self);
    return static_cast<uint64_t>(_self->bytesWritten());
}

extern "C" SK_C_API bool SkDynamicMemoryWStream_read(void* self, void* buffer, uint64_t offset, uint64_t size) {
    auto* _self = reinterpret_cast<SkDynamicMemoryWStream*>(self);
    return static_cast<bool>(_self->read((void *)buffer, offset, size));
}

extern "C" SK_C_API void SkDynamicMemoryWStream_copyTo(void* self, void* dst) {
    auto* _self = reinterpret_cast<SkDynamicMemoryWStream*>(self);
    _self->copyTo((void *)dst);
}

extern "C" SK_C_API bool SkDynamicMemoryWStream_writeToStream(void* self, void* dst) {
    auto* _self = reinterpret_cast<SkDynamicMemoryWStream*>(self);
    return static_cast<bool>(_self->writeToStream((SkWStream *)dst));
}

extern "C" SK_C_API void SkDynamicMemoryWStream_copyToAndReset(void* self, void* dst) {
    auto* _self = reinterpret_cast<SkDynamicMemoryWStream*>(self);
    _self->copyToAndReset((void *)dst);
}

extern "C" SK_C_API bool SkDynamicMemoryWStream_writeToAndReset(void* self, void* dst) {
    auto* _self = reinterpret_cast<SkDynamicMemoryWStream*>(self);
    return static_cast<bool>(_self->writeToAndReset((SkWStream *)dst));
}

extern "C" SK_C_API bool SkDynamicMemoryWStream_writeToAndReset_2(void* self, void* dst) {
    auto* _self = reinterpret_cast<SkDynamicMemoryWStream*>(self);
    return static_cast<bool>(_self->writeToAndReset((SkDynamicMemoryWStream *)dst));
}

extern "C" SK_C_API void SkDynamicMemoryWStream_prependToAndReset(void* self, void* dst) {
    auto* _self = reinterpret_cast<SkDynamicMemoryWStream*>(self);
    _self->prependToAndReset((SkDynamicMemoryWStream *)dst);
}

extern "C" SK_C_API void* SkDynamicMemoryWStream_detachAsData(void* self) {
    auto* _self = reinterpret_cast<SkDynamicMemoryWStream*>(self);
    return (void*)(_self->detachAsData().release());
}

extern "C" SK_C_API void SkDynamicMemoryWStream_reset(void* self) {
    auto* _self = reinterpret_cast<SkDynamicMemoryWStream*>(self);
    _self->reset();
}

extern "C" SK_C_API void SkDynamicMemoryWStream_padToAlign4(void* self) {
    auto* _self = reinterpret_cast<SkDynamicMemoryWStream*>(self);
    _self->padToAlign4();
}
