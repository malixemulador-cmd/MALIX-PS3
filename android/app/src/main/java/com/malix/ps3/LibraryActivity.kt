package com.malix.ps3

import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Tela inicial: grade de jogos, no estilo de uma biblioteca de console portátil. */
class LibraryActivity : ComponentActivity() {

    private lateinit var biblioteca: GameLibrary
    private lateinit var resumo: TextView
    private lateinit var grade: RecyclerView

    private val escolherPasta = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            biblioteca.salvarPasta(uri)
            atualizar()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        biblioteca = GameLibrary(this)

        resumo = TextView(this).apply {
            textSize = 14f
            setTextColor(Color.LTGRAY)
            setPadding(0, 0, 0, 24)
        }

        grade = RecyclerView(this).apply {
            layoutManager = GridLayoutManager(this@LibraryActivity, 4)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f,
            )
            clipToPadding = false
        }

        val topo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(TextView(this@LibraryActivity).apply {
                text = "Biblioteca"
                textSize = 24f
                setTextColor(Color.WHITE)
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            addView(Button(this@LibraryActivity).apply {
                text = "Pasta"
                setOnClickListener { escolherPasta.launch(biblioteca.pasta()) }
            })
            addView(Button(this@LibraryActivity).apply {
                text = "Depuração"
                setOnClickListener { startActivity(Intent(this@LibraryActivity, MainActivity::class.java)) }
            })
        }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.rgb(18, 20, 28))
            setPadding(32, 32, 32, 32)
            addView(topo)
            addView(resumo)
            addView(grade)
        })
    }

    override fun onResume() {
        super.onResume()
        atualizar()
    }

    private fun atualizar() {
        val jogos = biblioteca.listar()
        val aviso = if (MalixNative.disponivel) "" else "\nNúcleo indisponível neste aparelho (requer 64 bits): você vê as telas, mas não joga."
        resumo.text = when {
            biblioteca.pasta() == null -> "Escolha a pasta onde estão seus arquivos .elf.$aviso"
            jogos.isEmpty() -> "Nenhum arquivo .elf encontrado na pasta escolhida.$aviso"
            else -> "${jogos.size} jogo(s)$aviso"
        }
        grade.adapter = AdaptadorJogos(jogos) { jogo ->
            startActivity(
                Intent(this, PlayActivity::class.java)
                    .putExtra(PlayActivity.EXTRA_URI, jogo.uri.toString())
                    .putExtra(PlayActivity.EXTRA_NOME, jogo.nome),
            )
        }
    }

    private class AdaptadorJogos(
        private val jogos: List<GameLibrary.Jogo>,
        private val aoAbrir: (GameLibrary.Jogo) -> Unit,
    ) : RecyclerView.Adapter<AdaptadorJogos.Cartao>() {

        class Cartao(val texto: TextView) : RecyclerView.ViewHolder(texto)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Cartao {
            val texto = TextView(parent.context).apply {
                textSize = 16f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                isFocusable = true // permite navegar com controle ou teclado
                minHeight = 220
                setPadding(16, 16, 16, 16)
                layoutParams = ViewGroup.MarginLayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                ).apply { setMargins(12, 12, 12, 12) }
            }
            return Cartao(texto)
        }

        override fun onBindViewHolder(holder: Cartao, position: Int) {
            val jogo = jogos[position]
            holder.texto.text = jogo.nome
            holder.texto.setBackgroundColor(corDoNome(jogo.nome))
            holder.texto.setOnClickListener { aoAbrir(jogo) }
        }

        override fun getItemCount(): Int = jogos.size

        /** Cor estável derivada do nome, para cada jogo ter uma capa colorida sem arte. */
        private fun corDoNome(nome: String): Int {
            val h = nome.hashCode()
            return Color.rgb(
                60 + (h and 0x7f),
                60 + ((h shr 8) and 0x7f),
                90 + ((h shr 16) and 0x5f),
            )
        }
    }
}
