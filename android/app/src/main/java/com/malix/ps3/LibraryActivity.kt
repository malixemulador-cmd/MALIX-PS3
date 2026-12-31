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
import android.view.ViewGroup
import android.view.WindowManager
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
import java.util.Date

// Paleta própria do MALIX: fundo grafite, destaque turquesa.
private val COR_FUNDO = Color.rgb(11, 13, 18)
private val COR_PAINEL = Color.rgb(20, 24, 32)
private val COR_CARTAO = Color.rgb(26, 31, 42)
private val COR_ATIVO = Color.rgb(36, 46, 60)
private val COR_ACENTO = Color.rgb(46, 196, 182)
private val COR_TEXTO = Color.rgb(236, 240, 245)
private val COR_TEXTO_FRACO = Color.rgb(132, 140, 156)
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

private fun inicial(nome: String): String = nome.firstOrNull()?.uppercase() ?: "?"

private fun fundoCapa(ctx: Context, nome: String, selecionado: Boolean, raioDp: Int = 12): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(corDoNome(nome), COR_FUNDO)).apply {
        cornerRadius = ctx.dp(raioDp).toFloat()
        if (selecionado) setStroke(ctx.dp(2), COR_ACENTO)
    }

private fun formatarTamanho(bytes: Long): String =
    if (bytes >= 1_048_576) String.format("%.1f MB", bytes / 1_048_576.0)
    else String.format("%d KB", bytes / 1024)

/**
 * Tela inicial em tela inteira: abas no topo, lista de jogos à esquerda e uma ficha
 * com pôster e dados do jogo selecionado à direita.
 */
class LibraryActivity : ComponentActivity() {

    private lateinit var biblioteca: GameLibrary
    private lateinit var ajustes: Ajustes
    private lateinit var hora: TextView
    private lateinit var painel: FrameLayout
    private lateinit var topoView: View
    private lateinit var abasView: View
    private lateinit var baseView: View
    private val abas = mutableListOf<Pair<String, TextView>>()
    private var secaoAtiva = "Biblioteca"
    private var subtela: String? = null
    private var jogoSelecionado: GameLibrary.Jogo? = null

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
        ajustes = Ajustes(this)

        // Tela inteira: o conteúdo vai até as bordas e por trás da câmera; topo, abas e
        // base recebem recuo do recorte da tela.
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

        painel = FrameLayout(this)
        topoView = montarTopo()
        abasView = montarAbas()
        baseView = montarBase()

        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(COR_FUNDO)
        }
        raiz.addView(topoView, LinearLayout.LayoutParams(MATCH, WRAP))
        raiz.addView(abasView, LinearLayout.LayoutParams(MATCH, WRAP))
        raiz.addView(painel, LinearLayout.LayoutParams(MATCH, 0, 1f))
        raiz.addView(baseView, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(raiz)

        ViewCompat.setOnApplyWindowInsetsListener(raiz) { _, insets ->
            val recorte = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            topoView.setPadding(dp(20) + recorte.left, dp(14) + recorte.top, dp(20) + recorte.right, dp(10))
            abasView.setPadding(dp(20) + recorte.left, dp(4), dp(20) + recorte.right, dp(12))
            baseView.setPadding(dp(20) + recorte.left, dp(8), dp(20) + recorte.right, dp(12) + recorte.bottom)
            insets
        }

        selecionarSecao("Biblioteca")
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
        setPadding(dp(20), dp(14), dp(20), dp(10))
        addView(
            View(this@LibraryActivity).apply {
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(COR_ACENTO)
                }
            },
            LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(10) },
        )
        addView(texto("MALIX", 20f, COR_TEXTO, negrito = true))
        addView(texto(" PS3", 20f, COR_ACENTO, negrito = true))
        addView(View(this@LibraryActivity), LinearLayout.LayoutParams(0, 0, 1f))
        hora = texto("", 15f, COR_TEXTO_FRACO)
        addView(hora)
        addView(texto("   ⚙", 20f, COR_TEXTO).apply {
            isFocusable = true
            isClickable = true
            setOnClickListener { selecionarSecao("Configurações") }
        })
    }

    private fun montarAbas(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(20), dp(4), dp(20), dp(12))
        listOf("Biblioteca", "Configurações", "Sobre").forEach { rotulo ->
            addView(aba(rotulo), LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(10) })
        }
    }

    private fun aba(rotulo: String): TextView = TextView(this).apply {
        text = rotulo
        textSize = 15f
        typeface = Typeface.DEFAULT_BOLD
        setPadding(dp(16), dp(8), dp(16), dp(8))
        isFocusable = true
        isClickable = true
        setOnClickListener { acaoMenu(rotulo) }
        abas.add(rotulo to this)
    }

    private fun montarBase(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(8), dp(20), dp(12))
        addView(texto("Toque em um jogo para ver os detalhes", 13f, COR_TEXTO_FRACO), LinearLayout.LayoutParams(0, WRAP, 1f))
        listOf("Pasta", "Depuração", "Sair").forEach { rotulo ->
            addView(texto(rotulo, 14f, COR_TEXTO_FRACO).apply {
                isFocusable = true
                isClickable = true
                setPadding(dp(14), dp(8), dp(14), dp(8))
                setOnClickListener { acaoMenu(rotulo) }
            })
        }
    }

    private fun acaoMenu(rotulo: String) {
        when (rotulo) {
            "Pasta" -> escolherPasta.launch(biblioteca.pasta())
            "Depuração" -> startActivity(Intent(this, MainActivity::class.java))
            "Sair" -> finish()
            else -> selecionarSecao(rotulo)
        }
    }

    private fun selecionarSecao(nome: String) {
        secaoAtiva = nome
        subtela = null
        abas.forEach { (rotulo, view) ->
            val ativo = rotulo == nome
            view.background = GradientDrawable().apply {
                cornerRadius = dp(20).toFloat()
                setColor(if (ativo) COR_ACENTO else COR_CARTAO)
            }
            view.setTextColor(if (ativo) COR_FUNDO else COR_TEXTO_FRACO)
        }
        atualizarPainel()
    }

    private fun atualizarPainel() {
        if (!::painel.isInitialized) return
        painel.removeAllViews()
        val conteudo = when (secaoAtiva) {
            "Biblioteca" -> telaBiblioteca()
            "Sobre" -> telaSobre()
            "Configurações" -> subtela?.let { telaSubtela(it) } ?: telaConfiguracoes()
            else -> telaEmBreve(secaoAtiva)
        }
        painel.addView(conteudo, FrameLayout.LayoutParams(MATCH, MATCH))
    }

    // ---- Biblioteca ------------------------------------------------------

    private fun telaBiblioteca(): View {
        val favoritos = ajustes.favoritos()
        val jogos = biblioteca.listar().sortedByDescending { it.uri.toString() in favoritos }
        val atual = jogoSelecionado?.takeIf { sel -> jogos.any { it.uri == sel.uri } }
            ?: jogos.firstOrNull()
        jogoSelecionado = atual

        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(20), dp(4), dp(20), dp(12))
            addView(colunaLista(jogos, atual), LinearLayout.LayoutParams(0, MATCH, 0.9f).apply { rightMargin = dp(16) })
            addView(ficha(atual, jogos.isEmpty()), LinearLayout.LayoutParams(0, MATCH, 1.6f))
        }
    }

    /** Lista vertical dos jogos, à esquerda. O selecionado ganha fundo mais claro. */
    private fun colunaLista(jogos: List<GameLibrary.Jogo>, atual: GameLibrary.Jogo?): View =
        ScrollView(this).apply {
            addView(LinearLayout(this@LibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(8), 0, 0)
                addView(texto("BIBLIOTECA · ${jogos.size}", 12f, COR_TEXTO_FRACO, negrito = true))
                if (jogos.isEmpty()) {
                    addView(texto("Nenhum arquivo .elf nesta pasta ainda.", 15f, COR_TEXTO_FRACO).apply {
                        setPadding(0, dp(12), 0, 0)
                    })
                }
                jogos.forEach { jogo ->
                    addView(
                        linhaJogo(jogo, jogo.uri == atual?.uri),
                        LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(8) },
                    )
                }
            })
        }

    private fun linhaJogo(jogo: GameLibrary.Jogo, ativo: Boolean): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(10), dp(10), dp(12), dp(10))
        isFocusable = true
        isClickable = true
        background = GradientDrawable().apply {
            cornerRadius = dp(12).toFloat()
            setColor(if (ativo) COR_ATIVO else COR_CARTAO)
        }
        setOnClickListener {
            jogoSelecionado = jogo
            atualizarPainel()
        }
        addView(miniatura(jogo.nome), LinearLayout.LayoutParams(dp(44), dp(44)).apply { rightMargin = dp(12) })
        addView(
            LinearLayout(this@LibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                val favorito = jogo.uri.toString() in ajustes.favoritos()
                addView(texto((if (favorito) "★ " else "") + jogo.nome, 15f, COR_TEXTO, negrito = true))
                addView(texto(formatarTamanho(jogo.tamanho), 12f, COR_TEXTO_FRACO))
            },
            LinearLayout.LayoutParams(0, WRAP, 1f),
        )
    }

    /** Ficha do jogo selecionado: pôster, título, ações e dados. */
    private fun ficha(atual: GameLibrary.Jogo?, semJogos: Boolean): View = ScrollView(this).apply {
        addView(LinearLayout(this@LibraryActivity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                cornerRadius = dp(18).toFloat()
                setColor(COR_PAINEL)
            }
            setPadding(dp(20), dp(20), dp(20), dp(20))
            addView(poster(atual?.nome ?: "M"), LinearLayout.LayoutParams(MATCH, dp(260)))
            addView(texto(atual?.nome ?: "Nenhum jogo", 28f, COR_TEXTO, negrito = true).apply {
                setPadding(0, dp(18), 0, 0)
            })
            addView(texto(legenda(atual), 14f, COR_TEXTO_FRACO).apply { setPadding(0, dp(4), 0, 0) })
            addView(texto(mensagemEstado(atual, semJogos), 14f, COR_TEXTO_FRACO).apply {
                setPadding(0, dp(12), 0, 0)
            })
            addView(linhaAcoes(atual), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(18) })
            addView(linhaDados(atual), LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(18) })
        })
    }

    private fun poster(nome: String): TextView = TextView(this).apply {
        text = inicial(nome)
        textSize = 96f
        setTextColor(COR_TEXTO)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = fundoCapa(this@LibraryActivity, nome, selecionado = false, raioDp = 16)
    }

    private fun miniatura(nome: String): TextView = TextView(this).apply {
        text = inicial(nome)
        textSize = 18f
        setTextColor(COR_TEXTO)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = fundoCapa(this@LibraryActivity, nome, selecionado = false, raioDp = 10)
    }

    private fun legenda(atual: GameLibrary.Jogo?): String =
        if (atual == null) "" else "Arquivo .elf · ${formatarTamanho(atual.tamanho)}"

    private fun mensagemEstado(atual: GameLibrary.Jogo?, semJogos: Boolean): String {
        val base = when {
            biblioteca.pasta() == null -> "Escolha a pasta onde estão os seus arquivos .elf."
            semJogos -> "Nenhum arquivo .elf encontrado na pasta escolhida."
            atual != null -> "Pronto para iniciar."
            else -> ""
        }
        val aviso = if (MalixNative.disponivel) "" else "\nNúcleo indisponível neste aparelho: você vê as telas, mas não joga."
        return base + aviso
    }

    private fun linhaAcoes(atual: GameLibrary.Jogo?): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(
            botao(if (atual != null) "Jogar" else "Escolher pasta", primario = true) {
                if (atual != null) abrirJogo(atual) else acaoMenu("Pasta")
            },
            LinearLayout.LayoutParams(WRAP, WRAP),
        )
        addView(
            botao("Configurar") { selecionarSecao("Configurações") },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(10) },
        )
        val favorito = atual?.let { it.uri.toString() in ajustes.favoritos() } ?: false
        addView(
            botao(if (favorito) "★  Favorito" else "☆  Favoritar") {
                if (atual != null) {
                    ajustes.alternarFavorito(atual.uri.toString())
                    atualizarPainel()
                }
            },
            LinearLayout.LayoutParams(WRAP, WRAP).apply { leftMargin = dp(10) },
        )
    }

    /** Dados do jogo em linhas com separador, sem cartões. */
    private fun linhaDados(atual: GameLibrary.Jogo?): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        val arquitetura = if (Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()) "ARM64" else "ARM32"
        val dados = listOf(
            "Emulador" to "MALIX",
            "Arquitetura" to arquitetura,
            "Tamanho" to (atual?.let { formatarTamanho(it.tamanho) } ?: "—"),
            "Núcleo" to if (MalixNative.disponivel) "Disponível" else "Indisponível",
        )
        dados.forEachIndexed { indice, (rotulo, valor) ->
            addView(linhaDado(rotulo, valor))
            if (indice < dados.size - 1) {
                addView(
                    View(this@LibraryActivity).apply { setBackgroundColor(COR_ATIVO) },
                    LinearLayout.LayoutParams(MATCH, dp(1)),
                )
            }
        }
    }

    private fun linhaDado(rotulo: String, valor: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(dp(4), dp(12), dp(4), dp(12))
        addView(texto(rotulo, 14f, COR_TEXTO_FRACO), LinearLayout.LayoutParams(0, WRAP, 1f))
        addView(texto(valor, 15f, COR_TEXTO, negrito = true))
    }

    // ---- Configurações e demais seções -----------------------------------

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
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        coluna.addView(texto("Configurações", 26f, COR_TEXTO, negrito = true))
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
        addView(texto(nome, 17f, COR_TEXTO, negrito = true))
        addView(texto(descricao, 13f, COR_TEXTO_FRACO).apply { setPadding(0, dp(4), 0, 0) })
    }

    private fun telaSubtela(nome: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(12), dp(20), dp(12))
        addView(
            botao("‹  Configurações") {
                subtela = null
                atualizarPainel()
            },
            LinearLayout.LayoutParams(WRAP, WRAP),
        )
        addView(texto(nome, 26f, COR_TEXTO, negrito = true).apply { setPadding(0, dp(20), 0, dp(12)) })
        when (nome) {
            "Controles" -> addView(
                linhaOpcao(
                    "Zona morta dos analógicos",
                    "Área central que ignora pequenos movimentos",
                    "${ajustes.zonaMorta}%",
                ) {
                    ajustes.zonaMorta = proximo(ajustes.zonaMorta, listOf(5, 10, 20))
                    atualizarPainel()
                },
            )
            "Gráficos" -> addView(
                linhaOpcao(
                    "Contador de quadros",
                    "Mostra os quadros por segundo durante o jogo",
                    if (ajustes.mostrarFps) "Ligado" else "Desligado",
                ) {
                    ajustes.mostrarFps = !ajustes.mostrarFps
                    atualizarPainel()
                },
            )
            else -> addView(texto("Não implementada ainda.", 18f, COR_TEXTO_FRACO))
        }
    }

    /** Linha de opção: rótulo e descrição à esquerda, valor atual à direita. Toque altera o valor. */
    private fun linhaOpcao(rotulo: String, descricao: String, valor: String, aoTocar: () -> Unit): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(16), dp(18), dp(16))
            isFocusable = true
            isClickable = true
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(COR_CARTAO)
            }
            setOnClickListener { aoTocar() }
            addView(
                LinearLayout(this@LibraryActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(texto(rotulo, 16f, COR_TEXTO, negrito = true))
                    addView(texto(descricao, 13f, COR_TEXTO_FRACO))
                },
                LinearLayout.LayoutParams(0, WRAP, 1f),
            )
            addView(texto(valor, 16f, COR_ACENTO, negrito = true))
        }

    /** Próximo valor de uma lista de opções, dando a volta no fim. */
    private fun proximo(atual: Int, opcoes: List<Int>): Int =
        opcoes[(opcoes.indexOf(atual) + 1) % opcoes.size]

    private fun telaSobre(): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(20), dp(12), dp(20), dp(12))
        addView(texto("Sobre", 26f, COR_TEXTO, negrito = true))
        addView(texto(
            "MALIX PS3 é um projeto de emulador de PlayStation 3 para Android, em desenvolvimento.\n\n" +
                "Licença: GPLv2.",
            16f,
            COR_TEXTO_FRACO,
        ).apply { setPadding(0, dp(12), 0, 0) })
    }

    private fun telaEmBreve(nome: String): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER
        setPadding(dp(20), dp(12), dp(20), dp(12))
        addView(texto(nome, 26f, COR_TEXTO, negrito = true))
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

    /** Botão em pílula: primário com destaque turquesa, secundário em superfície escura. */
    private fun botao(rotulo: String, primario: Boolean = false, aoClicar: () -> Unit): TextView =
        TextView(this).apply {
            text = rotulo
            textSize = 16f
            setTextColor(if (primario) COR_FUNDO else COR_TEXTO)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(12), dp(22), dp(12))
            background = GradientDrawable().apply {
                cornerRadius = dp(22).toFloat()
                setColor(if (primario) COR_ACENTO else COR_ATIVO)
            }
            isFocusable = true
            isClickable = true
            setOnClickListener { aoClicar() }
        }
}
