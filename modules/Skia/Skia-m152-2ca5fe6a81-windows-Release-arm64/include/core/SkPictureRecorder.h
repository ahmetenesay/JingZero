#ifndef SKPICTURERECORDER_H
#define SKPICTURERECORDER_H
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

typedef void* SkPictureRecorder_handle;
SK_C_API void* SkPictureRecorder_beginRecording(void* self, void* bounds, void* bbhFactory);
SK_C_API void* SkPictureRecorder_beginRecording_2(void* self, float width, float height, void* bbhFactory);
SK_C_API void* SkPictureRecorder_getRecordingCanvas(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKPICTURERECORDER_H