package com.malix.ps3

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.text.format.DateFormat
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.util.Date

private val COR_FUNDO = Color.rgb(12, 14, 20)
private val COR_TOPO = Color.rgb(20, 24, 36)
private val COR_MENU = Color.rgb(16, 19, 28)
private val COR_DESTAQUE = Color.rgb(30, 95, 220)
private val COR_BOTAO = Color.rgb(70, 74, 86)
private val COR_CARTAO = Color.rgb(28, 32, 44)
private val COR_TEXTO_FRACO = Color.rgb(170, 176, 190)
private val MATCH = ViewGroup.LayoutParams.MATCH_PARENT
private val WRAP = ViewGroup.LayoutParams.WRAP_CONTENT

private fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

/** Cor estável derivada do nome: cada jogo ganha uma capa colorida sem depender de arte. */
private fun corDoNome(nome: String): Int {
    val h = nome.hashCode()
    return Color.rgb(
        60 + (h and 0x7f),
        60 + ((h shr 8) and 0x7f),
        90 + ((h shr 16) and 0x5f),
    )
}

private fun fundoCapa(ctx: Context, nome: String, selecionado: Boolean): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(corDoNome(nome), COR_FUNDO)).apply {
        cornerRadius = ctx.dp(12).toFloat()
        if (selecionado) setStroke(ctx.dp(3), COR_DESTAQUE)
    }

private fun formatarTamanho(bytes: Long): String =
    if (bytes >= 1_048_576) String.format("%.1f MB", bytes / 1_048_576.0)
    else String.format("%d KB", bytes / 1024)

/**
 * Tela inicial em tela cheia, no estilo de um console portátil:
 * menu lateral, detalhes do jogo selecionado, cartões de informação e faixa de jogos.
 */
class LibraryActivity : ComponentActivity() {

    private lateinit var biblioteca: GameLibrary
    private lateinit var hora: TextView
    private lateinit var painel: FrameLayout
    private val itensMenu = mutableListOf<Pair<String, TextView>>()
    private var secaoAtiva = "Iniciar Jogo"
    private var jogoSelecionado: GameLibrary.Jogo? = null
    /** Área aberta dentro de Configurações (null = lista de áreas). */
    private var subtela: String? = null
    private lateinit var topoView: View
    private lateinit var baseView: View

    private val escolherPasta = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            biblioteca.salvarPasta(uri)
            jogoSelecionado = null
            atualizarPainel()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        biblioteca = GameLibrary(this)

        // Tela inteira: o conteúdo vai até as bordas e por trás da câmera; os elementos
        // de topo e de base recebem recuo do recorte da tela.
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.TRANSPARENT
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes = window.attributes.apply {
                layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
            }
        }
        WindowInsetsControllerCompat(window, window.decorView)
            .hide(WindowInsetsCompat.Type.systemBars())

        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COR_FUNDO)
        }
        topoView = montarTopo()
        baseView = montarBase()
        raiz.addView(topoView, LinearLayout.LayoutParams(MATCH, WRAP))
        raiz.addView(montarMeio(), LinearLayout.LayoutParams(MATCH, 0, 1f))
        raiz.addView(baseView, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(raiz)
        ViewCompat.setOnApplyWindowInsetsListener(raiz) { _, insets ->
            val recorte = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            topoView.setPadding(dp(20) + recorte.left, dp(12) + recorte.top, dp(20) + recorte.right, dp(12))
            baseView.setPadding(dp(20) + recorte.left, dp(8), dp(20) + recorte.right, dp(8) + recorte.bottom)
            insets
        }

        selecionarSecao("Iniciar Jogo")
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            WindowInsetsControllerCompat(window, window.decorView).hide(WindowInsetsCompat.Type.systemBars())
        }
    }

    override fun onResume() {
        super.onResume()
        hora.text = DateFormat.format("HH:mm", Date())
        atualizarPainel()
    }

    // ---- Estrutura -------------------------------------------------------

    private fun montarTopo(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(12), dp(20), dp(12))
        setBackgroundColor(COR_TOPO)
        addView(texto("MALIX PS3", 22f, Color.WHITE, negrito = true))
        addView(texto("  |  ", 18f, COR_TEXTO_FRACO))
        addView(texto("Orquestrador de Emuladores", 14f, COR_TEXTO_FRACO))
        addView(View(this@LibraryActivity), LinearLayout.LayoutParams(0, 0, 1f))
        hora = texto("", 16f, Color.WHITE)
        addView(hora)
        addView(texto("   ⚙", 22f, Color.WHITE).apply {
            isFocusable = true
            isClickable = true
            setOnClickListener { selecionarSecao("Configurações") }
        })
    }

    private fun montarMeio(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(montarMenu(), LinearLayout.LayoutParams(dp(230), MATCH))
        painel = FrameLayout(this@LibraryActivity)
        addView(painel, LinearLayout.LayoutParams(0, MATCH, 1f))
    }

    private fun montarMenu(): View {
        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(12), 0, dp(12))
            setBackgroundColor(COR_MENU)
        }
        listOf("Iniciar Jogo", "Configurações", "Sobre").forEach { coluna.addView(itemMenu(it)) }
        coluna.addView(View(this).apply { setBackgroundColor(COR_TEXTO_FRACO) },
            LinearLayout.LayoutParams(MATCH, dp(1)).apply { setMargins(dp(20), dp(12), dp(20), dp(12)) })
        listOf("Escolher pasta", "Depuração", "Sair do Orquestrador")
            .forEach { coluna.addView(itemMenu(it)) }
        return ScrollView(this).apply {
            setBackgroundColor(COR_MENU)
            addView(coluna)
        }
    }

    private fun montarBase(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(8), dp(20), dp(8))
        setBackgroundColor(COR_TOPO)
        addView(texto("L1  Menu Lateral", 14f, COR_TEXTO_FRACO))
        addView(View(this@LibraryActivity), LinearLayout.LayoutParams(0, 0, 1f))
        addView(texto("✕ Selecionar", 14f, Color.WHITE))
        addView(texto("     ○ Voltar", 14f, Color.WHITE))
        addView(texto("     R1  Opções", 14f, COR_TEXTO_FRACO))
    }

    private fun itemMenu(rotulo: String): TextView = TextView(this).apply {
        text = rotulo
        textSize = 16f
        setTextColor(Color.WHITE)
        setPadding(dp(20), dp(14), dp(16), dp(14))
        isFocusable = true
        isClickable = true
        setOnClickListener { acaoMenu(rotulo) }
        itensMenu.add(rotulo to this)
    }

    private fun acaoMenu(rotulo: String) {
        when (rotulo) {
            "Escolher pasta" -> escolherPasta.launch(biblioteca.pasta())
            "Depuração" -> startActivity(Intent(this, MainActivity::class.java))
            "Sair do Orquestrador" -> finish()
            "Voltar ao Início" -> selecionarSecao("Iniciar Jogo")
            else -> selecionarSecao(rotulo)
        }
    }

    private fun selecionarSecao(nome: String) {
        secaoAtiva = nome
        subtela = null
        itensMenu.forEach { (rotulo, view) ->
            val ativo = rotulo == nome
            view.setBackgroundColor(if (ativo) COR_DESTAQUE else Color.TRANSPARENT)
            view.typeface = if (ativo) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        }
        atualizarPainel()
    }

    private fun atualizarPainel() {
        if (!::painel.isInitialized) return
        painel.removeAllViews()
        val conteudo = when (secaoAtiva) {
            "Iniciar Jogo" -> telaJogo()
            "Sobre" -> telaSobre()
            "Configurações" -> subtela?.let { telaSubtela(it) } ?: telaConfiguracoes()
            else -> telaEmBreve(secaoAtiva)
        }
        painel.addView(conteudo, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    // ---- Telas -----------------------------------------------------------

    private fun telaJogo(): View {
        val jogos = biblioteca.listar()
        val atual = jogoSelecionado?.takeIf { sel -> jogos.any { it.uri == sel.uri } }
            ?: jogos.firstOrNull()
        jogoSelecionado = atual

        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(32), dp(24), dp(32), dp(24))
        }
        coluna.addView(cabecalhoJogo(atual, jogos.isEmpty()))
        coluna.addView(linhaInfo(atual), LinearLayout.LayoutParams(MATCH, WRAP))
        coluna.addView(texto("Seus jogos", 18f, Color.WHITE, negrito = true).apply {
            setPadding(0, dp(24), 0, dp(8))
        })
        if (jogos.isNotEmpty()) {
            coluna.addView(faixaJogos(jogos, atual), LinearLayout.LayoutParams(MATCH, dp(200)))
        }
        return ScrollView(this).apply { addView(coluna) }
    }

    private fun cabecalhoJogo(atual: GameLibrary.Jogo?, semJogos: Boolean): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(capa(atual?.nome ?: "M", 220), LinearLayout.LayoutParams(dp(220), dp(220)))
        addView(
            LinearLayout(this@LibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(24), 0, 0, 0)
                addView(texto(atual?.nome ?: "Nenhum jogo", 32f, Color.WHITE, negrito = true))
                addView(texto(mensagemEstado(atual, semJogos), 15f, COR_TEXTO_FRACO).apply {
                    setPadding(0, dp(8), 0, 0)
                })
                addView(linhaBotoes(atual))
            },
            LinearLayout.LayoutParams(0, WRAP, 1f),
        )
    }

    private fun mensagemEstado(atual: GameLibrary.Jogo?, semJogos: Boolean): String {
        val base = when {
            biblioteca.pasta() == null -> "Escolha a pasta onde estão os seus arquivos .elf."
            semJogos -> "Nenhum arquivo .elf encontrado na pasta escolhida."
            atual != null -> "Arquivo ${atual.nome}.elf"
            else -> ""
        }
        val aviso = if (MalixNative.disponivel) "" else "\nNúcleo indisponível neste aparelho: você vê as telas, mas não joga."
        return base + aviso
    }

    private fun linhaBotoes(atual: GameLibrary.Jogo?): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(20), 0, 0)
        addView(
            botao(if (atual != null) "▶  Iniciar Jogo" else "Escolher pasta", primario = true) {
                if (atual != null) abrirJogo(atual) else acaoMenu("Escolher pasta")
            },
            LinearLayout.LayoutParams(WRAP, WRAP),
        )
        addView(
            botao("Configurar") { emBreve("Configurar") },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(12) },
        )
        addView(
            botao("★  Favorito") { emBreve("Favorito") },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(12) },
        )
    }

    private fun linhaInfo(atual: GameLibrary.Jogo?): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(24), 0, 0)
        val arquitetura = if (Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()) "ARM64" else "ARM32"
        adicionarCartao("Emulador", "MALIX")
        adicionarCartao("Arquitetura", arquitetura)
        adicionarCartao("Tamanho", atual?.let { formatarTamanho(it.tamanho) } ?: "—")
        adicionarCartao("Núcleo", if (MalixNative.disponivel) "Disponível" else "Indisponível")
    }

    private fun LinearLayout.adicionarCartao(titulo: String, valor: String) {
        addView(
            LinearLayout(this@LibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(12), dp(16), dp(12))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(COR_CARTAO)
                }
                addView(texto(titulo, 13f, COR_TEXTO_FRACO))
                addView(texto(valor, 17f, Color.WHITE, negrito = true))
            },
            LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(12) },
        )
    }

    private fun faixaJogos(jogos: List<GameLibrary.Jogo>, atual: GameLibrary.Jogo?): View =
        RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@LibraryActivity, LinearLayoutManager.HORIZONTAL, false)
            adapter = AdaptadorJogos(jogos, atual?.uri) { jogo ->
                jogoSelecionado = jogo
                atualizarPainel()
            }
        }

    private fun telaSobre(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(32), dp(32), dp(32), dp(32))
        addView(texto("Sobre", 26f, Color.WHITE, negrito = true))
        addView(texto(
            "MALIX PS3 é um orquestrador de emuladores para Android, em desenvolvimento.\n\n" +
                "Licença: GPLv2.",
            16f,
            COR_TEXTO_FRACO,
        ).apply { setPadding(0, dp(12), 0, 0) })
    }

    /** Lista de áreas de configuração, em cartões próprios do MALIX. */
    private fun telaConfiguracoes(): View {
        val opcoes = listOf(
            "Controles" to "Botões e analógicos do pad",
            "Gráficos" to "Resolução e filtros de imagem",
            "Áudio" to "Volume e saída de som",
            "Trapaças" to "Códigos e modificações de jogo",
            "Opções do jogo" to "Ajustes individuais de cada título",
        )
        val coluna = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(32), dp(24), dp(32), dp(24))
        }
        coluna.addView(texto("Configurações", 26f, Color.WHITE, negrito = true))
        coluna.addView(texto("Escolha uma área para ajustar.", 15f, COR_TEXTO_FRACO).apply {
            setPadding(0, dp(4), 0, dp(20))
        })
        opcoes.chunked(2).forEach { par ->
            coluna.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    par.forEach { (nome, descricao) ->
                        addView(
                            cartaoConfig(nome, descricao),
                            LinearLayout.LayoutParams(0, WRAP, 1f).apply { setMargins(0, 0, dp(12), dp(12)) },
                        )
                    }
                },
                LinearLayout.LayoutParams(MATCH, WRAP),
            )
        }
        return ScrollView(this).apply { addView(coluna) }
    }

    private fun cartaoConfig(nome: String, descricao: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        isFocusable = true
        isClickable = true
        background = GradientDrawable().apply {
            cornerRadius = dp(14).toFloat()
            setColor(COR_CARTAO)
        }
        setOnClickListener {
            subtela = nome
            atualizarPainel()
        }
        addView(
            View(this@LibraryActivity).apply {
                background = GradientDrawable().apply {
                    cornerRadius = dp(3).toFloat()
                    setColor(corDoNome(nome))
                }
            },
            LinearLayout.LayoutParams(dp(36), dp(6)).apply { bottomMargin = dp(14) },
        )
        addView(texto(nome, 17f, Color.WHITE, negrito = true))
        addView(texto(descricao, 13f, COR_TEXTO_FRACO).apply { setPadding(0, dp(4), 0, 0) })
    }

    private fun telaSubtela(nome: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(32), dp(24), dp(32), dp(24))
        addView(
            botao("‹  Configurações") {
                subtela = null
                atualizarPainel()
            },
            LinearLayout.LayoutParams(WRAP, WRAP),
        )
        addView(texto(nome, 26f, Color.WHITE, negrito = true).apply { setPadding(0, dp(20), 0, 0) })
        addView(texto("Não implementada ainda.", 18f, COR_TEXTO_FRACO).apply { setPadding(0, dp(12), 0, 0) })
    }

    private fun telaEmBreve(nome: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(32), dp(32), dp(32), dp(32))
        addView(texto(nome, 26f, Color.WHITE, negrito = true))
        addView(texto("Não implementada ainda.", 18f, COR_TEXTO_FRACO).apply { setPadding(0, dp(12), 0, 0) })
    }

    private fun emBreve(nome: String) {
        Toast.makeText(this, "$nome: não implementada ainda", Toast.LENGTH_SHORT).show()
    }

    private fun abrirJogo(jogo: GameLibrary.Jogo) {
        startActivity(
            Intent(this, PlayActivity::class.java)
                .putExtra(PlayActivity.EXTRA_URI, jogo.uri.toString())
                .putExtra(PlayActivity.EXTRA_NOME, jogo.nome),
        )
    }

    // ---- Componentes -----------------------------------------------------

    private fun texto(t: String, tamanho: Float, cor: Int, negrito: Boolean = false): TextView =
        TextView(this).apply {
            text = t
            textSize = tamanho
            setTextColor(cor)
            if (negrito) typeface = Typeface.DEFAULT_BOLD
        }

    private fun botao(rotulo: String, primario: Boolean = false, aoClicar: () -> Unit): TextView =
        TextView(this).apply {
            text = rotulo
            textSize = 17f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(24), dp(14), dp(24), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(10).toFloat()
                setColor(if (primario) COR_DESTAQUE else COR_BOTAO)
            }
            isFocusable = true
            isClickable = true
            setOnClickListener { aoClicar() }
        }

    private fun capa(nome: String, tamanhoDp: Int): TextView = TextView(this).apply {
        text = nome.firstOrNull()?.uppercase() ?: "?"
        textSize = tamanhoDp / 3f
        setTextColor(Color.WHITE)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = fundoCapa(this@LibraryActivity, nome, selecionado = false)
    }

    /** Adaptador da faixa horizontal de jogos. Cada capa é um cartão colorido com o nome. */
    private class AdaptadorJogos(
        private val jogos: List<GameLibrary.Jogo>,
        private val selecionadoUri: Uri?,
        private val aoEscolher: (GameLibrary.Jogo) -> Unit,
    ) : RecyclerView.Adapter<AdaptadorJogos.Cartao>() {

        class Cartao(val texto: TextView) : RecyclerView.ViewHolder(texto)

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): Cartao {
            val ctx = parent.context
            val texto = TextView(ctx).apply {
                textSize = 14f
                setTextColor(Color.WHITE)
                gravity = Gravity.BOTTOM or Gravity.START
                setPadding(ctx.dp(12), ctx.dp(12), ctx.dp(12), ctx.dp(12))
                isFocusable = true // permite navegar com controle ou teclado
                isClickable = true
                layoutParams = ViewGroup.MarginLayoutParams(ctx.dp(150), ctx.dp(190)).apply {
                    setMargins(ctx.dp(6), ctx.dp(6), ctx.dp(6), ctx.dp(6))
                }
            }
            return Cartao(texto)
        }

        override fun onBindViewHolder(holder: Cartao, position: Int) {
            val jogo = jogos[position]
            holder.texto.text = jogo.nome
            holder.texto.background = fundoCapa(
                holder.texto.context,
                jogo.nome,
                selecionado = jogo.uri == selecionadoUri,
            )
            holder.texto.setOnClickListener { aoEscolher(jogo) }
        }

        override fun getItemCount(): Int = jogos.size
    }
}
