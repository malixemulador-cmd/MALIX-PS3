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
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import java.util.Date

// Identidade visual MALIX PS3: preto profundo, azul elétrico e ciano neon.
private val COR_FUNDO = Color.rgb(2, 6, 16)
private val COR_SUPERFICIE = Color.rgb(5, 18, 39)
private val COR_SUPERFICIE_2 = Color.rgb(7, 31, 65)
private val COR_ACENTO = Color.rgb(0, 164, 255)
private val COR_PLAY = Color.rgb(0, 126, 255)
private val COR_ALERTA = Color.rgb(255, 75, 105)
private val COR_TEXTO = Color.rgb(244, 249, 255)
private val COR_TEXTO_FRACO = Color.rgb(151, 183, 216)
private val COR_CIANO = Color.rgb(0, 218, 255)

private fun Context.cartaoNeon(raioDp: Int = 16, fill: Int = COR_SUPERFICIE): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TL_BR,
        intArrayOf(fill, Color.rgb(3, 34, 72), Color.rgb(2, 12, 29))).apply {
        cornerRadius = dp(raioDp).toFloat()
        setStroke(dp(1), COR_ACENTO)
    }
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

private fun fundoCapa(ctx: Context, nome: String, raioDp: Int): GradientDrawable =
    GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(corDoNome(nome), COR_FUNDO)).apply {
        cornerRadius = ctx.dp(raioDp).toFloat()
    }

private fun formatarTamanho(bytes: Long): String =
    if (bytes >= 1_048_576) String.format("%.1f MB", bytes / 1_048_576.0)
    else String.format("%d KB", bytes / 1024)

private fun nomeDaTecla(codigo: Int): String =
    if (codigo == 0) "—" else KeyEvent.keyCodeToString(codigo).removePrefix("KEYCODE_").replace('_', ' ')

/**
 * Tela inicial no celular em pé: abas embaixo, lista de jogos, detalhe do jogo e ajustes
 * (inclusive o mapeamento dos botões do controle).
 */
class LibraryActivity : ComponentActivity() {

    private lateinit var biblioteca: GameLibrary
    private lateinit var ajustes: Ajustes
    private lateinit var hora: TextView
    private lateinit var painel: FrameLayout
    private val abaViews = mutableMapOf<String, Pair<TextView, View>>()

    private var aba = "Jogos"
    private var detalhe: GameLibrary.Jogo? = null
    private var pagina: String? = null
    /** Botão do PS3 aguardando uma tecla física para ser mapeado. */
    private var aguardandoBit: Int? = null

    private val escolherPasta = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree(),
    ) { uri: Uri? ->
        if (uri != null) {
            biblioteca.salvarPasta(uri)
            detalhe = null
            atualizarPainel()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        biblioteca = GameLibrary(this)
        ajustes = Ajustes(this)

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

        painel = FrameLayout(this).apply { setBackgroundColor(Color.TRANSPARENT) }
        val topo = montarTopo()
        val barra = montarAbas()

        val raiz = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(2, 7, 19), Color.rgb(4, 18, 43), Color.rgb(1, 5, 14)))
        }
        raiz.addView(topo, LinearLayout.LayoutParams(MATCH, WRAP))
        raiz.addView(painel, LinearLayout.LayoutParams(MATCH, 0, 1f))
        raiz.addView(barra, LinearLayout.LayoutParams(MATCH, WRAP))
        setContentView(raiz)

        ViewCompat.setOnApplyWindowInsetsListener(raiz) { _, insets ->
            val recorte = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            topo.setPadding(dp(20) + recorte.left, dp(16) + recorte.top, dp(20) + recorte.right, dp(8))
            barra.setPadding(dp(12) + recorte.left, dp(6), dp(12) + recorte.right, dp(10) + recorte.bottom)
            insets
        }

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                when {
                    aguardandoBit != null -> {
                        aguardandoBit = null
                        atualizarPainel()
                    }
                    detalhe != null -> {
                        detalhe = null
                        atualizarPainel()
                    }
                    pagina != null -> {
                        pagina = null
                        atualizarPainel()
                    }
                    else -> {
                        isEnabled = false
                        onBackPressedDispatcher.onBackPressed()
                    }
                }
            }
        })

        val salvo = savedInstanceState
        selecionarAba(salvo?.getString("aba") ?: "Jogos")
        salvo?.let {
            pagina = it.getString("pagina")
            detalhe = it.getString("detalhe")?.let { u ->
                biblioteca.listar().firstOrNull { j -> j.uri.toString() == u }
            }
            atualizarPainel()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("aba", aba)
        outState.putString("pagina", pagina)
        outState.putString("detalhe", detalhe?.uri?.toString())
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

    /** Com um botão aguardando mapeamento, a próxima tecla física é gravada como o novo atalho. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val bit = aguardandoBit
        if (bit != null && event.action == KeyEvent.ACTION_DOWN && event.keyCode != KeyEvent.KEYCODE_BACK) {
            ajustes.definirTecla(bit, event.keyCode)
            aguardandoBit = null
            atualizarPainel()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    // ---- Estrutura -------------------------------------------------------

    private fun montarTopo(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(20), dp(16), dp(20), dp(8))
        addView(texto("MALIX", 22f, COR_TEXTO, negrito = true))
        addView(texto(" PS3", 22f, COR_CIANO, negrito = true))
        addView(View(this@LibraryActivity), LinearLayout.LayoutParams(0, 0, 1f))
        hora = texto("", 15f, COR_CIANO, negrito = true)
        addView(hora)
    }

    /** Barra de abas embaixo, com indicador turquesa na aba ativa. */
    private fun montarAbas(): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.rgb(4, 15, 34), Color.rgb(1, 6, 17))).apply {
            setStroke(dp(1), Color.rgb(0, 93, 190))
        }
        setPadding(dp(12), dp(6), dp(12), dp(10))
        listOf("Jogos", "Ajustes", "Sobre").forEach { rotulo ->
            val nomeVisual = when (rotulo) { "Jogos" -> "♧  Jogos"; "Ajustes" -> "⚙  Ajustes"; else -> "ⓘ  Sobre" }
            val label = texto(nomeVisual, 15f, COR_TEXTO_FRACO, negrito = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(6))
                isFocusable = true
                isClickable = true
                setOnClickListener { selecionarAba(rotulo) }
            }
            val indicador = View(this@LibraryActivity)
            abaViews[rotulo] = label to indicador
            addView(
                LinearLayout(this@LibraryActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER_HORIZONTAL
                    addView(label, LinearLayout.LayoutParams(MATCH, WRAP))
                    addView(indicador, LinearLayout.LayoutParams(dp(28), dp(3)))
                },
                LinearLayout.LayoutParams(0, WRAP, 1f),
            )
        }
    }

    private fun selecionarAba(nome: String) {
        aba = nome
        detalhe = null
        pagina = null
        aguardandoBit = null
        abaViews.forEach { (rotulo, par) ->
            val ativo = rotulo == nome
            par.first.setTextColor(if (ativo) COR_CIANO else COR_TEXTO_FRACO)
            par.second.setBackgroundColor(if (ativo) COR_CIANO else Color.TRANSPARENT)
        }
        atualizarPainel()
    }

    /** Tela mostrada agora; se for a mesma depois de um toque, a rolagem é mantida. */
    private var chaveTela = ""

    private fun atualizarPainel() {
        if (!::painel.isInitialized) return
        val chave = "$aba|${detalhe?.uri}|$pagina"
        val rolagem = if (chave == chaveTela) {
            (painel.getChildAt(0) as? ScrollView)?.scrollY ?: 0
        } else {
            0
        }
        chaveTela = chave
        painel.removeAllViews()
        val conteudo = when (aba) {
            "Jogos" -> detalhe?.let { telaDetalhe(it) } ?: telaJogos()
            "Ajustes" -> telaAjustes()
            else -> telaSobre()
        }
        painel.addView(conteudo, FrameLayout.LayoutParams(MATCH, MATCH))
        if (rolagem > 0 && conteudo is ScrollView) {
            conteudo.post { conteudo.scrollTo(0, rolagem) }
        }
    }

    // ---- Jogos -----------------------------------------------------------

    private fun telaJogos(): View {
        val favoritos = ajustes.favoritos()
        val jogos = biblioteca.listar().sortedByDescending { it.uri.toString() in favoritos }
        return ScrollView(this).apply {
            addView(LinearLayout(this@LibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(12), dp(20), dp(24))
                addView(LinearLayout(this@LibraryActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(texto("🎮  Seus jogos", 24f, COR_TEXTO, negrito = true), LinearLayout.LayoutParams(0, WRAP, 1f))
                    addView(botao("Pasta") { escolherPasta.launch(biblioteca.pasta()) }, LinearLayout.LayoutParams(WRAP, WRAP))
                }, LinearLayout.LayoutParams(MATCH, WRAP))
                addView(texto(contagem(jogos.size), 15f, COR_CIANO, negrito = true).apply { setPadding(0, dp(4), 0, dp(16)) })
                if (biblioteca.pasta() == null) {
                    addView(cartaoAviso("Escolha a pasta onde estão os seus arquivos .elf."))
                } else if (jogos.isEmpty()) {
                    addView(cartaoAviso("Nenhum arquivo .elf encontrado na pasta escolhida."))
                }
                jogos.forEach { jogo ->
                    addView(
                        cartaoJogo(jogo, jogo.uri.toString() in favoritos),
                        LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) },
                    )
                }
            })
        }
    }

    private fun contagem(n: Int): String = if (n == 1) "1 jogo" else "$n jogos"

    private fun cartaoAviso(t: String): View = texto(t, 15f, COR_TEXTO_FRACO).apply {
        background = cartaoNeon(14)
        setPadding(dp(18), dp(18), dp(18), dp(18))
    }

    private fun cartaoJogo(jogo: GameLibrary.Jogo, favorito: Boolean): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(12), dp(12), dp(12), dp(12))
        isFocusable = true
        isClickable = true
        background = cartaoNeon(16)
        setOnClickListener {
            detalhe = jogo
            atualizarPainel()
        }
        addView(miniatura(jogo.nome, 64), LinearLayout.LayoutParams(dp(64), dp(64)).apply { rightMargin = dp(14) })
        addView(
            LinearLayout(this@LibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(texto((if (favorito) "★ " else "") + jogo.nome, 17f, COR_TEXTO, negrito = true))
                addView(texto(formatarTamanho(jogo.tamanho) + " · .elf", 13f, COR_TEXTO_FRACO))
            },
            LinearLayout.LayoutParams(0, WRAP, 1f),
        )
        addView(texto("›", 26f, COR_TEXTO_FRACO))
    }

    private fun miniatura(nome: String, lado: Int): TextView = TextView(this).apply {
        text = inicial(nome)
        textSize = 22f
        setTextColor(COR_TEXTO)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        background = fundoCapa(this@LibraryActivity, nome, lado / 4)
    }

    /** Página de um jogo: capa grande, dados e ações em largura total. */
    private fun telaDetalhe(jogo: GameLibrary.Jogo): View {
        val favorito = jogo.uri.toString() in ajustes.favoritos()
        return ScrollView(this).apply {
            addView(LinearLayout(this@LibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(12), dp(20), dp(24))
                addView(botao("‹  Jogos") {
                    detalhe = null
                    atualizarPainel()
                }, LinearLayout.LayoutParams(WRAP, WRAP))
                addView(
                    TextView(this@LibraryActivity).apply {
                        text = inicial(jogo.nome)
                        textSize = 120f
                        setTextColor(COR_TEXTO)
                        typeface = Typeface.DEFAULT_BOLD
                        gravity = Gravity.CENTER
                        background = fundoCapa(this@LibraryActivity, jogo.nome, 22)
                    },
                    LinearLayout.LayoutParams(MATCH, dp(300)).apply { topMargin = dp(16) },
                )
                addView(texto(jogo.nome, 28f, COR_TEXTO, negrito = true).apply { setPadding(0, dp(18), 0, 0) })
                addView(linhaChips(jogo))
                addView(
                    botao("▶   Jogar", primario = true) { abrirJogo(jogo) },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(22) },
                )
                addView(
                    botao(if (favorito) "★  Remover dos favoritos" else "☆  Adicionar aos favoritos") {
                        ajustes.alternarFavorito(jogo.uri.toString())
                        atualizarPainel()
                    },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) },
                )
                addView(
                    botao("Configurar") { selecionarAba("Ajustes") },
                    LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(10) },
                )
                if (!MalixNative.disponivel) {
                    addView(texto("O núcleo não está disponível neste aparelho.", 14f, COR_ALERTA).apply {
                        setPadding(0, dp(14), 0, 0)
                    })
                }
            })
        }
    }

    private fun linhaChips(jogo: GameLibrary.Jogo): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, dp(12), 0, 0)
        val arquitetura = if (Build.SUPPORTED_64_BIT_ABIS.isNotEmpty()) "ARM64" else "ARM32"
        listOf(".elf", formatarTamanho(jogo.tamanho), arquitetura).forEach { rotulo ->
            addView(
                texto(rotulo, 13f, COR_TEXTO).apply {
                    background = GradientDrawable().apply {
                        cornerRadius = dp(10).toFloat()
                        setColor(COR_SUPERFICIE_2)
                    }
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                },
                LinearLayout.LayoutParams(WRAP, WRAP).apply { rightMargin = dp(8) },
            )
        }
    }

    // ---- Ajustes ---------------------------------------------------------

    private fun telaAjustes(): View {
        val atual = pagina
        return ScrollView(this).apply {
            addView(LinearLayout(this@LibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(20), dp(12), dp(20), dp(24))
                if (atual == null) {
                    addView(texto("⚙  Ajustes", 24f, COR_TEXTO, negrito = true))
                    addView(texto("Escolha uma área para ajustar.", 14f, COR_TEXTO_FRACO).apply {
                        setPadding(0, dp(4), 0, dp(16))
                    })
                    listOf(
                        "Controles" to "Mapa dos botões, analógicos e zona morta",
                        "Gráficos e vídeo" to "Resolução, suavização, escala e contador de quadros",
                        "Áudio" to "Volume, canais e buffer",
                        "Desempenho" to "Perfil de velocidade, otimização extrema e memória",
                        "Avançado" to "CPU, gráficos, limite de quadros e diagnóstico experimental",
                    ).forEach { (nome, descricao) ->
                        addView(
                            linhaMenu(nome, descricao) {
                                pagina = nome
                                atualizarPainel()
                            },
                            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) },
                        )
                    }
                    val efetivo = ajustes.perfilEfetivo()
                    addView(
                        texto(
                            "Agora: ${ajustes.resolucao} · ${ajustes.memoriaMb} MB · ${efetivo.rotulo} " +
                                "(${efetivo.lote} rodadas, pausa de ${efetivo.intervaloMs} ms)",
                            13f,
                            COR_TEXTO_FRACO,
                        ).apply { setPadding(0, dp(8), 0, 0) },
                    )
                } else {
                    addView(botao("‹  Ajustes") {
                        pagina = null
                        aguardandoBit = null
                        atualizarPainel()
                    }, LinearLayout.LayoutParams(WRAP, WRAP))
                    addView(texto(atual, 24f, COR_TEXTO, negrito = true).apply { setPadding(0, dp(16), 0, dp(12)) })
                    when (atual) {
                        "Controles" -> adicionarControles()
                        "Gráficos e vídeo" -> adicionarGraficos()
                        "Áudio" -> adicionarAudio()
                        "Desempenho" -> adicionarDesempenho()
                        "Avançado" -> adicionarAvancado()
                        else -> addView(texto("Não implementada ainda.", 16f, COR_TEXTO_FRACO))
                    }
                }
            })
        }
    }

    /** Editor interativo do comando virtual, além do remapeamento do comando físico. */
    private fun LinearLayout.adicionarControles() {
        addView(texto("Controlos virtuais", 17f, COR_TEXTO, negrito = true))
        addView(
            botao("Abrir editor em ecrã completo", primario = true) {
                startActivity(Intent(this@LibraryActivity, ControlEditorActivity::class.java))
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) },
        )
        addView(
            texto(
                "Arraste cada elemento para o posicionamento desejado. Toque num controlo para o selecionar e ajustar o tamanho.",
                13f,
                COR_TEXTO_FRACO,
            ).apply { setPadding(0, dp(4), 0, dp(10)) },
        )

        val selecionado = texto("Selecione um controlo no painel", 13f, COR_ACENTO, negrito = true).apply {
            setPadding(0, dp(8), 0, dp(8))
        }
        val editor = TouchPadView(this@LibraryActivity).apply {
            modoEdicao = true
            opacidade = ajustes.opacidadeControles
            zonaMorta = ajustes.zonaMorta / 100f
            inverterEixos = booleanArrayOf(
                ajustes.inverter("esq_x"),
                ajustes.inverter("esq_y"),
                ajustes.inverter("dir_x"),
                ajustes.inverter("dir_y"),
            )
            definirControles(ajustes.layoutControlesToque())
            onLayoutAlterado = { ajustes.salvarLayoutControlesToque(it) }
            onSelecaoAlterada = { item ->
                selecionado.text = if (item == null) {
                    "Nenhum controlo selecionado"
                } else {
                    "Selecionado: ${item.nome} · ${(item.escala * 100).toInt()}%"
                }
            }
        }
        editor.controleSelecionado()?.let { selecionado.text = "Selecionado: ${it.nome} · ${(it.escala * 100).toInt()}%" }
        addView(
            editor,
            LinearLayout.LayoutParams(MATCH, dp(224)).apply { bottomMargin = dp(4) },
        )
        addView(selecionado)

        val linhaTamanho = LinearLayout(this@LibraryActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(
                botao("−  Diminuir") {
                    editor.alterarTamanhoSelecionado(-0.10f)
                    editor.controleSelecionado()?.let { selecionado.text = "Selecionado: ${it.nome} · ${(it.escala * 100).toInt()}%" }
                },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { rightMargin = dp(6) },
            )
            addView(
                botao("+  Aumentar", primario = true) {
                    editor.alterarTamanhoSelecionado(0.10f)
                    editor.controleSelecionado()?.let { selecionado.text = "Selecionado: ${it.nome} · ${(it.escala * 100).toInt()}%" }
                },
                LinearLayout.LayoutParams(0, WRAP, 1f).apply { leftMargin = dp(6) },
            )
        }
        addView(linhaTamanho, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) })

        addView(
            linhaOpcao(
                "Mostrar controlos no jogo",
                "Ativa ou oculta o comando virtual durante a emulação",
                if (ajustes.controlesVirtuaisAtivos) "Ligado" else "Desligado",
                grande = true,
            ) {
                ajustes.controlesVirtuaisAtivos = !ajustes.controlesVirtuaisAtivos
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(10) },
        )

        val rotuloOpacidade = texto("Opacidade dos controlos · ${ajustes.opacidadeControles}%", 14f, COR_TEXTO, negrito = true)
        addView(rotuloOpacidade)
        addView(
            SeekBar(this@LibraryActivity).apply {
                max = 80
                progress = ajustes.opacidadeControles - 20
                progressTintList = android.content.res.ColorStateList.valueOf(COR_ACENTO)
                thumbTintList = android.content.res.ColorStateList.valueOf(COR_ACENTO)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            val valor = progress + 20
                            ajustes.opacidadeControles = valor
                            editor.opacidade = valor
                            rotuloOpacidade.text = "Opacidade dos controlos · $valor%"
                        }
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                    override fun onStopTrackingTouch(seekBar: SeekBar?) = Unit
                })
            },
            LinearLayout.LayoutParams(MATCH, dp(48)).apply { bottomMargin = dp(6) },
        )
        addView(
            botao("Restaurar disposição dos controlos virtuais") { editor.restaurarDisposicao() },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(18) },
        )

        addView(texto("Comando físico", 17f, COR_TEXTO, negrito = true).apply { setPadding(0, dp(6), 0, dp(4)) })
        addView(texto("Toque num botão e pressione a tecla física que deseja associar.", 13f, COR_TEXTO_FRACO).apply {
            setPadding(0, 0, 0, dp(10))
        })
        val mapa = ajustes.mapaTeclas()
        PadInput.BOTOES.forEach { item ->
            addView(linhaBotao(item, mapa[item.bit] ?: 0), LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) })
        }

        addView(texto("Analógicos físicos", 15f, COR_TEXTO_FRACO, negrito = true).apply { setPadding(0, dp(16), 0, dp(8)) })
        listOf(
            Triple("esq_x", "Esquerdo · horizontal", "Inverte o sentido do analógico esquerdo na horizontal"),
            Triple("esq_y", "Esquerdo · vertical", "Inverte o sentido do analógico esquerdo na vertical"),
            Triple("dir_x", "Direito · horizontal", "Inverte o sentido do analógico direito na horizontal"),
            Triple("dir_y", "Direito · vertical", "Inverte o sentido do analógico direito na vertical"),
        ).forEach { (chave, rotulo, descricao) ->
            val invertido = ajustes.inverter(chave)
            addView(
                linhaOpcao(rotulo, descricao, if (invertido) "Invertido" else "Normal", grande = true) {
                    ajustes.definirInverter(chave, !invertido)
                    atualizarPainel()
                },
                LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
            )
        }
        addView(
            linhaOpcao(
                "Zona morta dos analógicos",
                "Área central que ignora pequenos movimentos",
                "${ajustes.zonaMorta}%",
                grande = true,
            ) {
                ajustes.zonaMorta = proximoItem(ajustes.zonaMorta, listOf(5, 10, 20))
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(16) },
        )
        addView(
            botao("Restaurar todos os controlos padrão") {
                ajustes.restaurarControles()
                aguardandoBit = null
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP),
        )
    }

    /** Linha de um botão: toque e pressione a tecla física que deve ocupar esse botão. */
    private fun linhaBotao(item: PadInput.Botao, codigo: Int): View {
        val aguardando = aguardandoBit == item.bit
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(19), dp(20), dp(19))
            isFocusable = true
            isClickable = true
            background = GradientDrawable().apply {
                cornerRadius = dp(16).toFloat()
                setColor(COR_SUPERFICIE)
            }
            setOnClickListener {
                aguardandoBit = item.bit
                atualizarPainel()
            }
            addView(texto(item.nome, 17f, COR_TEXTO, negrito = true), LinearLayout.LayoutParams(0, WRAP, 1f))
            addView(
                texto(
                    if (aguardando) "Pressione uma tecla…" else nomeDaTecla(codigo),
                    16f,
                    if (aguardando) COR_ALERTA else COR_ACENTO,
                    negrito = true,
                ),
            )
        }
    }

    private fun linhaMenu(rotulo: String, descricao: String, aoTocar: () -> Unit): View = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(18), dp(18), dp(18), dp(18))
        isFocusable = true
        isClickable = true
        background = cartaoNeon(14)
        setOnClickListener { aoTocar() }
        addView(
            LinearLayout(this@LibraryActivity).apply {
                orientation = LinearLayout.VERTICAL
                addView(texto(rotulo, 17f, COR_TEXTO, negrito = true))
                addView(texto(descricao, 13f, COR_TEXTO_FRACO))
            },
            LinearLayout.LayoutParams(0, WRAP, 1f),
        )
        addView(texto("›", 26f, COR_CIANO, negrito = true))
    }

    /** Linha de opção: rótulo e descrição à esquerda, valor atual à direita. Toque altera o valor. */
    private fun linhaOpcao(
        rotulo: String,
        descricao: String,
        valor: String,
        grande: Boolean = false,
        aoTocar: () -> Unit,
    ): View =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(
                dp(if (grande) 20 else 18),
                dp(if (grande) 19 else 16),
                dp(if (grande) 20 else 18),
                dp(if (grande) 19 else 16),
            )
            isFocusable = true
            isClickable = true
            background = cartaoNeon(if (grande) 16 else 14)
            setOnClickListener { aoTocar() }
            addView(
                LinearLayout(this@LibraryActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(texto(rotulo, if (grande) 17f else 16f, COR_TEXTO, negrito = true))
                    addView(texto(descricao, if (grande) 14f else 13f, COR_TEXTO_FRACO))
                },
                LinearLayout.LayoutParams(0, WRAP, 1f),
            )
            addView(texto(valor, if (grande) 16f else 15f, COR_ACENTO, negrito = true))
        }

    /** Resolução do quadro, suavização, escala e contador de quadros. */
    private fun LinearLayout.adicionarGraficos() {
        val resolucoes = Ajustes.RESOLUCOES.map { it.rotulo }
        addView(
            linhaOpcao(
                "Resolução do quadro",
                "Tamanho em que a GPU desenha antes de exibir",
                ajustes.resolucao,
            ) {
                ajustes.resolucao = proximoItem(ajustes.resolucao, resolucoes)
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
        addView(
            linhaOpcao(
                "Suavização da imagem",
                "Filtro bilinear ao ampliar o quadro",
                if (ajustes.suavizar) "Ligada" else "Desligada",
            ) {
                ajustes.suavizar = !ajustes.suavizar
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
        addView(
            linhaOpcao(
                "Preencher a tela",
                "Corta as bordas do quadro para ocupar toda a tela",
                if (ajustes.preencherTela) "Ligado" else "Desligado",
            ) {
                ajustes.preencherTela = !ajustes.preencherTela
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
        addView(
            linhaOpcao(
                "Contador de quadros",
                "Mostra os quadros por segundo durante o jogo",
                if (ajustes.mostrarFps) "Ligado" else "Desligado",
            ) {
                ajustes.mostrarFps = !ajustes.mostrarFps
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(12) },
        )
        addView(cartaoAviso("Resolução, suavização e escala valem ao abrir o próximo jogo."))
    }

    /** Volume, canais e buffer guardados para quando o núcleo tiver saída de áudio. */
    private fun LinearLayout.adicionarAudio() {
        addView(
            cartaoAviso(
                "O núcleo ainda não envia áudio. Estas opções ficam guardadas no aparelho e " +
                    "passam a valer quando a SPU tiver saída de som.",
            ),
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(14) },
        )
        addView(
            linhaOpcao("Volume", "Volume da saída de áudio do jogo", "${ajustes.volume}%") {
                ajustes.volume = proximoItem(ajustes.volume, (0..100 step 10).toList())
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
        addView(
            linhaOpcao("Mudo", "Silencia sem perder o volume guardado", if (ajustes.mudo) "Ligado" else "Desligado") {
                ajustes.mudo = !ajustes.mudo
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
        addView(
            linhaOpcao("Canais", "Estéreo usa os dois lados; mono junta tudo no centro", if (ajustes.estereo) "Estéreo" else "Mono") {
                ajustes.estereo = !ajustes.estereo
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
        addView(
            linhaOpcao("Buffer de áudio", "Buffer maior evita cortes; menor reduz o atraso", "${ajustes.bufferAudioMs} ms") {
                ajustes.bufferAudioMs = proximoItem(ajustes.bufferAudioMs, listOf(32, 64, 128))
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
    }

    /** Perfil de velocidade, otimização extrema, lote, pausa e memória da máquina. */
    private fun LinearLayout.adicionarDesempenho() {
        val efetivo = ajustes.perfilEfetivo()
        val perfis = Ajustes.PERFIS.map { it.id }
        addView(
            linhaOpcao("Perfil de velocidade", efetivo.descricao, efetivo.rotulo) {
                ajustes.aplicarPerfil(proximoItem(ajustes.perfil, perfis))
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
        addView(
            linhaOpcao(
                "Otimização extrema",
                "Lote de ${Ajustes.LOTE_EXTREMO} rodadas, sem pausa e sem trabalho extra por quadro",
                if (ajustes.otimizacaoExtrema) "Ligada" else "Desligada",
            ) {
                ajustes.definirOtimizacaoExtrema(!ajustes.otimizacaoExtrema)
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
        addView(
            linhaOpcao("Lote de rodadas", "Rodadas executadas por lote do laço de jogo", "${ajustes.loteRodadas}") {
                val opcoes = listOf(500L, 1000L, 2000L, 4000L, 8000L, Ajustes.LOTE_EXTREMO)
                ajustes.loteRodadas = proximoItem(ajustes.loteRodadas, opcoes)
                ajustes.ajusteManual()
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
        addView(
            linhaOpcao("Pausa entre lotes", "0 ms deixa o laço rodar sem espera", "${ajustes.intervaloMs} ms") {
                ajustes.intervaloMs = proximoItem(ajustes.intervaloMs, listOf(0L, 4L, 8L, 16L, 33L, 50L))
                ajustes.ajusteManual()
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
        addView(
            linhaOpcao("Memória da máquina", "RAM da máquina virtual; vale ao abrir o jogo", "${ajustes.memoriaMb} MB") {
                ajustes.memoriaMb = proximoItem(ajustes.memoriaMb, listOf(128, 256, 512))
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(16) },
        )
        addView(
            botao("Restaurar desempenho padrão") {
                ajustes.restaurarDesempenho()
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP),
        )
    }

    /** Opções avançadas em modo de preparação: guardam escolhas na interface, sem alterar Rust/JNI. */
    private fun LinearLayout.adicionarAvancado() {
        val prefs = PreferenciasAvancadasUi(this@LibraryActivity)

        val aviso = LinearLayout(this@LibraryActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(14), dp(16), dp(14))
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.rgb(12, 38, 64))
                setStroke(dp(1), Color.rgb(26, 121, 205))
            }
            addView(texto("CONFIGURAÇÕES AVANÇADAS", 12f, COR_ACENTO, negrito = true))
            addView(texto(
                "Pré-configuração da interface. As opções abaixo ainda não são aplicadas ao núcleo de emulação.",
                13f,
                COR_TEXTO,
            ).apply { setPadding(0, dp(5), 0, 0) })
        }
        addView(aviso, LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(14) })

        addView(texto("CPU · DESENVOLVIMENTO", 12f, COR_ACENTO, negrito = true).apply {
            setPadding(dp(2), dp(4), 0, dp(8))
        })
        addView(
            linhaOpcao("Descodificador PPU", "Opção de preparação para o processador principal", prefs.ppuDecoder) {
                prefs.ppuDecoder = proximoItem(prefs.ppuDecoder, listOf("LLVM (futuro)", "Interpretador (futuro)"))
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
        addView(
            linhaOpcao("Descodificador SPU", "Opção de preparação para os processadores auxiliares", prefs.spuDecoder) {
                prefs.spuDecoder = proximoItem(prefs.spuDecoder, listOf("LLVM (futuro)", "Interpretador (futuro)"))
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(14) },
        )

        addView(texto("GRÁFICOS · DESENVOLVIMENTO", 12f, COR_ACENTO, negrito = true).apply {
            setPadding(dp(2), dp(4), 0, dp(8))
        })
        addView(
            linhaOpcao("Renderizador RSX", "Seleção visual do futuro renderizador gráfico", prefs.rsxRenderer) {
                prefs.rsxRenderer = proximoItem(prefs.rsxRenderer, listOf("Vulkan (futuro)", "OpenGL (futuro)"))
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
        addView(
            linhaOpcao("Limite de quadros", "Preferência guardada para uma futura gestão de FPS", prefs.limiteQuadros) {
                prefs.limiteQuadros = proximoItem(prefs.limiteQuadros, listOf("30 FPS", "60 FPS", "Ilimitado"))
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(8) },
        )
        addView(
            linhaOpcao("Cache de shaders", "Preferência visual para a futura camada gráfica", if (prefs.cacheShaders) "Ligada" else "Desligada") {
                prefs.cacheShaders = !prefs.cacheShaders
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(14) },
        )

        addView(texto("DIAGNÓSTICO", 12f, COR_ACENTO, negrito = true).apply {
            setPadding(dp(2), dp(4), 0, dp(8))
        })
        addView(
            linhaOpcao("Painel de diagnóstico detalhado", "Preparação visual para FPS, tempo por quadro e registos", if (prefs.diagnosticoDetalhado) "Ligado" else "Desligado") {
                prefs.diagnosticoDetalhado = !prefs.diagnosticoDetalhado
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(14) },
        )
        addView(
            botao("Restaurar opções avançadas") {
                val padrao = PreferenciasAvancadasUi(this@LibraryActivity)
                padrao.ppuDecoder = "LLVM (futuro)"
                padrao.spuDecoder = "LLVM (futuro)"
                padrao.rsxRenderer = "Vulkan (futuro)"
                padrao.limiteQuadros = "30 FPS"
                padrao.cacheShaders = true
                padrao.diagnosticoDetalhado = false
                atualizarPainel()
            },
            LinearLayout.LayoutParams(MATCH, WRAP),
        )
    }

    /** Próximo valor de uma lista de opções, dando a volta no fim. */
    private fun <T> proximoItem(atual: T, opcoes: List<T>): T =
        opcoes[(opcoes.indexOf(atual) + 1) % opcoes.size]

    // ---- Sobre -----------------------------------------------------------

    private fun telaSobre(): View = ScrollView(this).apply {
        addView(LinearLayout(this@LibraryActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(24))
            addView(texto("ⓘ  Sobre", 24f, COR_TEXTO, negrito = true))
            addView(texto(
                "MALIX PS3 é um projeto de emulador de PlayStation 3 para Android, em desenvolvimento.\n\n" +
                    "Licença: GPLv2.",
                16f,
                COR_TEXTO_FRACO,
            ).apply { setPadding(0, dp(12), 0, dp(20)) })
            addView(botao("Tela de depuração") {
                startActivity(Intent(this@LibraryActivity, MainActivity::class.java))
            }, LinearLayout.LayoutParams(MATCH, WRAP))
        })
    }

    // ---- Ações e componentes --------------------------------------------

    private fun abrirJogo(jogo: GameLibrary.Jogo) {
        startActivity(
            Intent(this, PlayActivity::class.java)
                .putExtra(PlayActivity.EXTRA_URI, jogo.uri.toString())
                .putExtra(PlayActivity.EXTRA_NOME, jogo.nome),
        )
    }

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
            setTextColor(COR_TEXTO)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            setPadding(dp(22), dp(14), dp(22), dp(14))
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                if (primario) intArrayOf(Color.rgb(0, 83, 210), Color.rgb(0, 185, 255))
                else intArrayOf(Color.rgb(4, 22, 49), Color.rgb(7, 45, 88))).apply {
                cornerRadius = dp(24).toFloat()
                setStroke(dp(1), if (primario) COR_CIANO else COR_ACENTO)
            }
            isFocusable = true
            isClickable = true
            setOnClickListener {
                performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                animate().cancel()
                scaleX = .98f; scaleY = .98f
                animate().scaleX(1f).scaleY(1f).setDuration(110).start()
                aoClicar()
            }
        }
}
