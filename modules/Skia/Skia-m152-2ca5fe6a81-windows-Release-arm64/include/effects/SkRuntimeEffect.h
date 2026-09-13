#ifndef SKRUNTIMEEFFECT_H
#define SKRUNTIMEEFFECT_H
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

typedef void* SkRuntimeEffect_handle;
SK_C_API void* SkRuntimeEffect_MakeForColorFilter(void* sksl, void* arg1);
SK_C_API void* SkRuntimeEffect_MakeForColorFilter_2(void* sksl);
SK_C_API void* SkRuntimeEffect_MakeForShader(void* sksl, void* arg1);
SK_C_API void* SkRuntimeEffect_MakeForShader_2(void* sksl);
SK_C_API void* SkRuntimeEffect_MakeForBlender(void* sksl, void* arg1);
SK_C_API void* SkRuntimeEffect_MakeForBlender_2(void* sksl);
SK_C_API void* SkRuntimeEffect_makeColorFilter(void* self, void* uniforms);
SK_C_API void* SkRuntimeEffect_MakeTraced(void* shader, void* traceCoord);
SK_C_API uint64_t SkRuntimeEffect_uniformSize(void* self);
SK_C_API bool SkRuntimeEffect_allowShader(void* self);
SK_C_API bool SkRuntimeEffect_allowColorFilter(void* self);
SK_C_API bool SkRuntimeEffect_allowBlender(void* self);
SK_C_API void SkRuntimeEffect_RegisterFlattenables();
typedef void* SkRuntimeEffectBuilder_handle;
SK_C_API void* SkRuntimeEffectBuilder_effect(void* self);
SK_C_API void* SkRuntimeEffectBuilder_uniforms(void* self);
SK_C_API void* SkRuntimeEffectBuilder_makeShader(void* self, void* localMatrix);
SK_C_API void* SkRuntimeEffectBuilder_makeColorFilter(void* self);
SK_C_API void* SkRuntimeEffectBuilder_makeBlender(void* self);

#ifdef __cplusplus
}
#endif
#endif // SKRUNTIMEEFFECT_H