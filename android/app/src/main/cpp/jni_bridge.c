/*
 * Camada JNI fina entre MalixNative.kt e a interface C de crates/android-bridge.
 * Não contém lógica de emulação: só converte tipos e repassa as chamadas.
 */
#include <jni.h>
#include <stdint.h>
#include <stddef.h>

/* Mesmo layout de MalixStats em crates/android-bridge (repr(C)). */
typedef struct {
    uint64_t rounds;
    uint64_t ppu_steps;
    uint64_t spu_steps;
    uint64_t spu_stalls;
    uint64_t gpu_commands;
    uint64_t ppu_nanos;
    uint64_t spu_nanos;
    uint64_t gpu_nanos;
    uint64_t frames;
} MalixStats;

/* Declarações das funções exportadas pela biblioteca Rust. */
void *malix_machine_new(uint32_t width, uint32_t height, uint64_t mem_size);
void malix_machine_free(void *m);
int32_t malix_machine_load_elf(void *m, const uint8_t *data, size_t len);
int32_t malix_machine_run(void *m, uint64_t rounds);
int32_t malix_machine_stats(const void *m, MalixStats *out);

#define JNI_FN(name) Java_com_malix_ps3_MalixNative_##name

JNIEXPORT jlong JNICALL
JNI_FN(create)(JNIEnv *env, jclass cls, jint width, jint height, jlong memSize) {
    (void)env; (void)cls;
    return (jlong)(intptr_t)malix_machine_new((uint32_t)width, (uint32_t)height, (uint64_t)memSize);
}

JNIEXPORT void JNICALL
JNI_FN(destroy)(JNIEnv *env, jclass cls, jlong handle) {
    (void)env; (void)cls;
    malix_machine_free((void *)(intptr_t)handle);
}

JNIEXPORT jint JNICALL
JNI_FN(loadElf)(JNIEnv *env, jclass cls, jlong handle, jbyteArray image) {
    (void)cls;
    if (image == NULL) {
        return -1;
    }
    jsize len = (*env)->GetArrayLength(env, image);
    jbyte *bytes = (*env)->GetByteArrayElements(env, image, NULL);
    if (bytes == NULL) {
        return -6;
    }
    int32_t code = malix_machine_load_elf((void *)(intptr_t)handle, (const uint8_t *)bytes, (size_t)len);
    (*env)->ReleaseByteArrayElements(env, image, bytes, JNI_ABORT);
    return (jint)code;
}

JNIEXPORT jint JNICALL
JNI_FN(run)(JNIEnv *env, jclass cls, jlong handle, jlong rounds) {
    (void)env; (void)cls;
    return (jint)malix_machine_run((void *)(intptr_t)handle, (uint64_t)rounds);
}

/* Lê um contador pelo índice: 0 rodadas, 1 passos PPU, 2 passos SPU, 3 travamentos SPU,
 * 4 comandos GPU, 5 ns PPU, 6 ns SPU, 7 ns GPU, 8 quadros. Índice inválido devolve -1. */
JNIEXPORT jlong JNICALL
JNI_FN(stat)(JNIEnv *env, jclass cls, jlong handle, jint index) {
    (void)env; (void)cls;
    MalixStats s;
    if (malix_machine_stats((const void *)(intptr_t)handle, &s) != 0) {
        return -1;
    }
    switch (index) {
        case 0: return (jlong)s.rounds;
        case 1: return (jlong)s.ppu_steps;
        case 2: return (jlong)s.spu_steps;
        case 3: return (jlong)s.spu_stalls;
        case 4: return (jlong)s.gpu_commands;
        case 5: return (jlong)s.ppu_nanos;
        case 6: return (jlong)s.spu_nanos;
        case 7: return (jlong)s.gpu_nanos;
        case 8: return (jlong)s.frames;
        default: return -1;
    }
}
