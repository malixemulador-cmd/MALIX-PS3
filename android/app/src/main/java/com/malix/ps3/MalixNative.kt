package com.malix.ps3

/**
 * Ponte com o núcleo em Rust. Os métodos nativos são implementados em jni_bridge.c,
 * que chama a interface C de crates/android-bridge.
 *
 * Códigos de retorno (iguais aos MALIX_* do Rust):
 * 0 ok, -1 ponteiro nulo, -2 erro de carga, -3 erro da PPU, -4 erro do SPU,
 * -5 erro da FIFO da GPU, -6 pânico interno.
 */
object MalixNative {
    const val OK = 0
    const val NULL_POINTER = -1
    const val LOAD_ERROR = -2
    const val PPU_ERROR = -3
    const val SPU_ERROR = -4
    const val GPU_FIFO_ERROR = -5
    const val PANIC = -6

    init {
        System.loadLibrary("malix_jni")
    }

    /** Cria uma máquina. Devolve 0 se falhar. */
    external fun create(width: Int, height: Int, memSize: Long): Long

    /** Libera a máquina. Não use o handle depois disso. */
    external fun destroy(handle: Long)

    /** Carrega um ELF64 PPC64 e ajusta o ponto de entrada. */
    external fun loadElf(handle: Long, image: ByteArray): Int

    /** Executa rodadas do agendador. */
    external fun run(handle: Long, rounds: Long): Int

    /** Lê um contador pelo índice. Veja jni_bridge.c para a lista. */
    external fun stat(handle: Long, index: Int): Long
}
