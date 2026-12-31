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
}
