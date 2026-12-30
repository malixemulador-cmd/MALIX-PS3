package com.malix.ps3

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile

/** Guarda a pasta escolhida pelo usuário e lista os jogos (arquivos .elf) dentro dela. */
class GameLibrary(private val context: Context) {

    private val prefs = context.getSharedPreferences("biblioteca", Context.MODE_PRIVATE)

    /** Registra a pasta escolhida e pede permissão de leitura persistente. */
    fun salvarPasta(uri: Uri) {
        context.contentResolver.takePersistableUriPermission(
            uri,
            android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
        prefs.edit().putString(CHAVE_PASTA, uri.toString()).apply()
    }

    fun pasta(): Uri? = prefs.getString(CHAVE_PASTA, null)?.let(Uri::parse)

    /** Jogos encontrados na pasta, em ordem alfabética. Lista vazia se não há pasta. */
    fun listar(): List<Jogo> {
        val raiz = pasta()?.let { DocumentFile.fromTreeUri(context, it) } ?: return emptyList()
        return raiz.listFiles()
            .filter { it.isFile && (it.name ?: "").lowercase().endsWith(".elf") }
            .map {
                Jogo(
                    nome = (it.name ?: "sem nome").removeSuffix(".elf"),
                    uri = it.uri,
                    tamanho = it.length(),
                )
            }
            .sortedBy { it.nome.lowercase() }
    }

    data class Jogo(val nome: String, val uri: Uri, val tamanho: Long)

    private companion object {
        const val CHAVE_PASTA = "pasta"
    }
}
