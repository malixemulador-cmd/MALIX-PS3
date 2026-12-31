package com.malix.ps3

import android.content.Context

/** Preferências do usuário, guardadas no aparelho. */
class Ajustes(context: Context) {

    private val prefs = context.getSharedPreferences("ajustes", Context.MODE_PRIVATE)

    /** Zona morta dos analógicos, em porcentagem do curso (5, 10 ou 20). */
    var zonaMorta: Int
        get() = prefs.getInt("zona_morta", 10)
        set(valor) = prefs.edit().putInt("zona_morta", valor).apply()

    /** Mostra os quadros por segundo sobre a imagem do jogo. */
    var mostrarFps: Boolean
        get() = prefs.getBoolean("mostrar_fps", false)
        set(valor) = prefs.edit().putBoolean("mostrar_fps", valor).apply()

    /** URIs dos jogos marcados como favoritos. */
    fun favoritos(): Set<String> = prefs.getStringSet("favoritos", emptySet())?.toSet() ?: emptySet()

    /** Alterna o favorito de um jogo e devolve se ele ficou marcado. */
    fun alternarFavorito(uri: String): Boolean {
        val atuais = favoritos().toMutableSet()
        val marcado = if (uri in atuais) {
            atuais.remove(uri)
            false
        } else {
            atuais.add(uri)
            true
        }
        prefs.edit().putStringSet("favoritos", atuais).apply()
        return marcado
    }

    /** Tecla Android ligada a um botão do PS3 (keycode), ou o padrão se nunca foi mudada. */
    fun teclaDoBotao(bit: Int, padrao: Int): Int = prefs.getInt("tecla_$bit", padrao)

    /** Mapa completo (bit -> keycode) usado pela tela de jogo. */
    fun mapaTeclas(): Map<Int, Int> = PadInput.BOTOES.associate { it.bit to teclaDoBotao(it.bit, it.padrao) }

    fun definirTecla(bit: Int, keyCode: Int) = prefs.edit().putInt("tecla_$bit", keyCode).apply()

    /** Inversão de um eixo: esq_x, esq_y, dir_x ou dir_y. */
    fun inverter(eixo: String): Boolean = prefs.getBoolean("inv_$eixo", false)

    fun definirInverter(eixo: String, valor: Boolean) = prefs.edit().putBoolean("inv_$eixo", valor).apply()

    /** Volta teclas, inversões e zona morta ao padrão. */
    fun restaurarControles() {
        val editor = prefs.edit()
        PadInput.BOTOES.forEach { editor.remove("tecla_${it.bit}") }
        listOf("esq_x", "esq_y", "dir_x", "dir_y").forEach { editor.remove("inv_$it") }
        editor.remove("zona_morta").apply()
    }
}
