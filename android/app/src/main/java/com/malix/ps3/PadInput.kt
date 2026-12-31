package com.malix.ps3

import android.view.KeyEvent
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Converte o controle Android nos bits do estado do pad lido pela PPU (PAD_ADDR).
 *
 * ATENÇÃO: a ordem dos bits é uma convenção interna do MALIX, não o layout oficial do
 * DualShock 3. Ela precisa bater com o que o crate malix-orchestrator documenta.
 */
object PadInput {
    const val SELECT = 1 shl 0
    const val L3 = 1 shl 1
    const val R3 = 1 shl 2
    const val START = 1 shl 3
    const val UP = 1 shl 4
    const val RIGHT = 1 shl 5
    const val DOWN = 1 shl 6
    const val LEFT = 1 shl 7
    const val L2 = 1 shl 8
    const val R2 = 1 shl 9
    const val L1 = 1 shl 10
    const val R1 = 1 shl 11
    const val TRIANGLE = 1 shl 12
    const val CIRCLE = 1 shl 13
    const val CROSS = 1 shl 14
    const val SQUARE = 1 shl 15

    /** Bit correspondente a uma tecla ou botão, ou 0 se a tecla não é mapeada. */
    fun bitDoBotao(keyCode: Int): Int = when (keyCode) {
        KeyEvent.KEYCODE_BUTTON_A -> CROSS
        KeyEvent.KEYCODE_BUTTON_B -> CIRCLE
        KeyEvent.KEYCODE_BUTTON_X -> SQUARE
        KeyEvent.KEYCODE_BUTTON_Y -> TRIANGLE
        KeyEvent.KEYCODE_BUTTON_L1 -> L1
        KeyEvent.KEYCODE_BUTTON_R1 -> R1
        KeyEvent.KEYCODE_BUTTON_L2 -> L2
        KeyEvent.KEYCODE_BUTTON_R2 -> R2
        KeyEvent.KEYCODE_BUTTON_THUMBL -> L3
        KeyEvent.KEYCODE_BUTTON_THUMBR -> R3
        KeyEvent.KEYCODE_BUTTON_START -> START
        KeyEvent.KEYCODE_BUTTON_SELECT -> SELECT
        KeyEvent.KEYCODE_DPAD_UP -> UP
        KeyEvent.KEYCODE_DPAD_DOWN -> DOWN
        KeyEvent.KEYCODE_DPAD_LEFT -> LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> RIGHT
        else -> 0
    }

    /** Direcional de um hat (cruz digital): valores de -1, 0 ou 1 por eixo. */
    fun botoesDoHat(hatX: Float, hatY: Float): Int {
        var bits = 0
        if (hatX < -0.5f) bits = bits or LEFT
        if (hatX > 0.5f) bits = bits or RIGHT
        if (hatY < -0.5f) bits = bits or UP
        if (hatY > 0.5f) bits = bits or DOWN
        return bits
    }

    /** Analógico de -1..1 para 0..255, com zona morta no centro (128). */
    fun eixoParaByte(valor: Float, zonaMorta: Float = 0.1f): Int {
        if (abs(valor) < zonaMorta) return 128
        return ((valor + 1f) * 127.5f).roundToInt().coerceIn(0, 255)
    }

    /** Empacota os quatro analógicos no formato lido pela PPU: lx<<24 | ly<<16 | rx<<8 | ry. */
    fun empacotar(lx: Int, ly: Int, rx: Int, ry: Int): Int =
        (lx shl 24) or (ly shl 16) or (rx shl 8) or ry
}
