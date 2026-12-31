package com.malix.ps3

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity

/** Editor visual independente. As alterações de posição e escala ficam nas preferências Android. */
class ControlEditorActivity : ComponentActivity() {
    private lateinit var ajustes: Ajustes
    private lateinit var painel: TouchPadView
    private lateinit var estado: TextView
    private lateinit var tamanhoLabel: TextView
    private lateinit var tamanhoSeek: SeekBar
    private var sincronizandoTamanho = false

    private val fundo = Color.rgb(6, 12, 22)
    private val superficie = Color.rgb(15, 25, 40)
    private val superficie2 = Color.rgb(20, 37, 57)
    private val azul = Color.rgb(24, 166, 255)
    private val texto = Color.rgb(241, 247, 255)
    private val textoFraco = Color.rgb(148, 171, 197)

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    private fun cardBackground(stroke: Int = Color.rgb(31, 91, 145)) = GradientDrawable().apply {
        cornerRadius = dp(18).toFloat()
        orientation = GradientDrawable.Orientation.TL_BR
        colors = intArrayOf(Color.rgb(7, 20, 43), Color.rgb(12, 38, 73), Color.rgb(5, 15, 31))
        setStroke(dp(2), stroke)
    }

    private fun label(s: String, size: Float = 14f, color: Int = texto, bold: Boolean = false) =
        TextView(this).apply {
            text = s
            textSize = size
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

    private fun action(s: String, primary: Boolean = false, click: () -> Unit) = TextView(this).apply {
        text = s
        textSize = 14f
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(if (primary) Color.WHITE else texto)
        isClickable = true
        isFocusable = true
        background = GradientDrawable().apply {
            cornerRadius = dp(15).toFloat()
            orientation = GradientDrawable.Orientation.LEFT_RIGHT
            colors = if (primary) intArrayOf(Color.rgb(0, 105, 225), Color.rgb(0, 180, 255))
                else intArrayOf(Color.rgb(9, 27, 53), Color.rgb(17, 48, 83))
            setStroke(dp(1), if (primary) Color.rgb(35, 190, 255) else Color.rgb(38, 117, 190))
        }
        setOnClickListener {
            performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
            click()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ajustes = Ajustes(this)
        window.statusBarColor = fundo
        window.navigationBarColor = fundo

        val scroll = ScrollView(this).apply {
            setFillViewport(true)
            clipToPadding = false
            setBackgroundColor(fundo)
        }
        val base = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(18))
            setBackgroundColor(fundo)
        }
        scroll.addView(base)

        val topo = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        topo.addView(action("‹", false) { finish() }, LinearLayout.LayoutParams(dp(48), dp(46)))
        topo.addView(LinearLayout(this@ControlEditorActivity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), 0, 0, 0)
            addView(label("MALIX PS3", 20f, azul, true))
            addView(label("EDITOR DE CONTROLOS · COMANDO TÁTIL", 10f, textoFraco, true))
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        topo.addView(action("Guardar", true) { finish() }, LinearLayout.LayoutParams(dp(88), dp(42)))
        base.addView(topo)

        base.addView(label("Personalizar botões", 23f, texto, true).apply {
            setPadding(0, dp(18), 0, dp(3))
        })
        base.addView(label("Toque num controlo para o selecionar. Arraste para mover e ajuste o tamanho e a opacidade.", 13f, textoFraco).apply {
            setPadding(0, 0, 0, dp(12))
        })

        painel = TouchPadView(this).apply {
            modoEdicao = true
            opacidade = ajustes.opacidadeControles
            definirControles(ajustes.layoutControlesToque())
            setBackground(cardBackground(Color.rgb(22, 106, 177)))
            onLayoutAlterado = { ajustes.salvarLayoutControlesToque(it); atualizarEstado() }
            onSelecaoAlterada = { atualizarEstado() }
        }
        base.addView(painel, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(360)
        ).apply { bottomMargin = dp(12) })

        base.addView(label("SELECIONAR BOTÃO", 11f, azul, true).apply {
            setPadding(dp(3), dp(2), 0, dp(8))
        })
        val faixaBotoes = HorizontalScrollView(this).apply { isHorizontalScrollBarEnabled = false }
        val botoes = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val atalhos = listOf(
            "dpad" to "D-PAD", "left-stick" to "L3", "right-stick" to "R3",
            "l1" to "L1", "l2" to "L2", "r1" to "R1", "r2" to "R2",
            "triangle" to "△", "circle" to "○", "cross" to "×", "square" to "□",
            "select" to "SELECT", "start" to "START",
        )
        atalhos.forEach { (id, nome) ->
            botoes.addView(action(nome) { painel.selecionarControle(id); atualizarEstado() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(42)).apply {
                    rightMargin = dp(7)
                })
        }
        faixaBotoes.addView(botoes)
        base.addView(faixaBotoes)

        val infoCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(12), dp(14), dp(10))
            background = cardBackground()
        }
        estado = label("BOTÃO SELECIONADO · X", 15f, texto, true)
        infoCard.addView(estado)
        tamanhoLabel = label("TAMANHO DO BOTÃO · 100%", 12f, textoFraco).apply {
            setPadding(0, dp(3), 0, dp(3))
        }
        infoCard.addView(tamanhoLabel)
        tamanhoSeek = SeekBar(this).apply {
            max = 100
            progress = 35
            progressTintList = android.content.res.ColorStateList.valueOf(azul)
            thumbTintList = android.content.res.ColorStateList.valueOf(azul)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser && !sincronizandoTamanho) {
                        painel.definirTamanhoSelecionado((65 + progress) / 100f)
                        atualizarEstado(false)
                    }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        }
        infoCard.addView(tamanhoSeek)
        val tamanhoAcoes = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(action("−  Diminuir", false) {
                painel.alterarTamanhoSelecionado(-0.05f); atualizarEstado()
            }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { rightMargin = dp(5) })
            addView(action("+  Aumentar", true) {
                painel.alterarTamanhoSelecionado(0.05f); atualizarEstado()
            }, LinearLayout.LayoutParams(0, dp(42), 1f).apply { leftMargin = dp(5) })
        }
        infoCard.addView(tamanhoAcoes)
        base.addView(infoCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        val opacidadeCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14), dp(10), dp(14), dp(8))
            background = cardBackground()
        }
        val opacidadeLabel = label("OPACIDADE · ${ajustes.opacidadeControles}%", 13f, texto, true)
        opacidadeCard.addView(opacidadeLabel)
        opacidadeCard.addView(SeekBar(this).apply {
            max = 80
            progress = ajustes.opacidadeControles - 20
            progressTintList = android.content.res.ColorStateList.valueOf(azul)
            thumbTintList = android.content.res.ColorStateList.valueOf(azul)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(bar: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val valor = progress + 20
                        ajustes.opacidadeControles = valor
                        painel.opacidade = valor
                        opacidadeLabel.text = "OPACIDADE · $valor%"
                    }
                }
                override fun onStartTrackingTouch(bar: SeekBar?) = Unit
                override fun onStopTrackingTouch(bar: SeekBar?) = Unit
            })
        })
        base.addView(opacidadeCard, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        val rodape = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(action("Restaurar", false) {
                painel.restaurarDisposicao()
                atualizarEstado()
            }, LinearLayout.LayoutParams(0, dp(50), 1f).apply { rightMargin = dp(6) })
            addView(action("Guardar e sair", true) { finish() },
                LinearLayout.LayoutParams(0, dp(50), 1f).apply { leftMargin = dp(6) })
        }
        base.addView(rodape, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(12) })

        setContentView(scroll)
        atualizarEstado()
    }

    private fun atualizarEstado(atualizarSeek: Boolean = true) {
        val item = painel.controleSelecionado()
        if (item == null) {
            estado.text = "NENHUM BOTÃO SELECIONADO"
            tamanhoLabel.text = "Selecione um botão para alterar o tamanho"
            return
        }
        val percentagem = (item.escala * 100).toInt()
        estado.text = "BOTÃO SELECIONADO · ${item.nome.uppercase()}"
        tamanhoLabel.text = "TAMANHO DO BOTÃO · $percentagem%"
        if (atualizarSeek) {
            sincronizandoTamanho = true
            tamanhoSeek.progress = (percentagem - 65).coerceIn(0, 100)
            sincronizandoTamanho = false
        }
    }
}
