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
    /** Tamanho do quadro da GPU, em pixels. */
    const val WIDTH = 1280
    const val HEIGHT = 720

    const val OK = 0
    const val NULL_POINTER = -1
    const val LOAD_ERROR = -2
    const val PPU_ERROR = -3
    const val SPU_ERROR = -4
    const val GPU_FIFO_ERROR = -5
    const val PANIC = -6
    const val BUFFER_TOO_SMALL = -7
    const val MEMORY_FAULT = -8

    /**
     * False quando não há núcleo para este aparelho (por exemplo, 32 bits).
     * Nesse caso, as telas abrem, mas nenhuma chamada nativa deve ser feita.
     */
    val disponivel: Boolean = try {
        System.loadLibrary("malix_jni")
        true
    } catch (e: UnsatisfiedLinkError) {
        false
    }

    /** Cria uma máquina. Devolve 0 se falhar. */
    external fun create(width: Int, height: Int, memSize: Long): Long

    /** Libera a máquina. Não use o handle depois disso. */
    external fun destroy(handle: Long)

    /** Carrega um ELF64 PPC64 e ajusta o ponto de entrada. */
    external fun loadElf(handle: Long, image: ByteArray): Int

    /** Executa rodadas do agendador. */
    external fun run(handle: Long, rounds: Long): Int

    /** Atualiza o controle visto pelo jogo. Chamar só na thread que roda o núcleo. */
    external fun setPad(handle: Long, buttons: Int, sticks: Int): Int

    /** Copia o último quadro (ARGB) para [out]. Devolve os pixels copiados ou um código negativo. */
    external fun frame(handle: Long, out: IntArray): Int

    /** Lê um contador pelo índice. Veja jni_bridge.c para a lista. */
    external fun stat(handle: Long, index: Int): Long
}
