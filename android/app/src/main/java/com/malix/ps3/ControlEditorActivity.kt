package com.malix.ps3

import android.content.pm.ActivityInfo
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import androidx.activity.ComponentActivity

/** Editor fixo em landscape: o utilizador move os controlos, nunca a página. */
class ControlEditorActivity : ComponentActivity() {
    private lateinit var ajustes: Ajustes
    private lateinit var painel: TouchPadView
    private lateinit var selecao: TextView
    private lateinit var tamanhoTexto: TextView
    private lateinit var tamanho: SeekBar
    private lateinit var opacidadeTexto: TextView
    private var sincronizando = false
    private var modoMover = true

    private val bg = Color.rgb(3, 7, 18)
    private val azul = Color.rgb(0, 130, 255)
    private val ciano = Color.rgb(0, 205, 255)
    private val branco = Color.rgb(242, 248, 255)
    private val muted = Color.rgb(151, 177, 205)
    private fun dp(n: Int) = (n * resources.displayMetrics.density).toInt()
    private fun lp(w: Int, h: Int) = LinearLayout.LayoutParams(w, h)

    private fun surface(stroke: Int = azul, primary: Boolean = false) =
        GradientDrawable(GradientDrawable.Orientation.TL_BR,
            if (primary) intArrayOf(Color.rgb(0, 72, 190), Color.rgb(0, 177, 255))
            else intArrayOf(Color.rgb(4, 18, 43), Color.rgb(8, 39, 78), Color.rgb(3, 11, 28))
        ).apply { cornerRadius = dp(12).toFloat(); setStroke(dp(1), stroke) }

    private fun text(s: String, size: Float, color: Int = branco, bold: Boolean = false) =
        TextView(this).apply {
            text = s; textSize = size; setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER_VERTICAL
            maxLines = 1
        }

    private fun button(s: String, primary: Boolean = false, click: () -> Unit) =
        TextView(this).apply {
            text = s; textSize = 12f; gravity = Gravity.CENTER
            setTextColor(branco); typeface = Typeface.DEFAULT_BOLD
            background = surface(if (primary) ciano else azul, primary)
            isClickable = true; isFocusable = true
            setPadding(dp(5), dp(3), dp(5), dp(3))
            setOnClickListener {
                performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP)
                animate().cancel(); scaleX = .97f; scaleY = .97f
                animate().scaleX(1f).scaleY(1f).setDuration(90).start()
                click()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
        ajustes = Ajustes(this)
        window.statusBarColor = bg
        window.navigationBarColor = bg
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)

        painel = TouchPadView(this).apply {
            modoEdicao = true
            opacidade = ajustes.opacidadeControles
            definirControles(ajustes.layoutControlesToque())
            setBackground(surface(Color.rgb(0, 166, 255)))
            onLayoutAlterado = { ajustes.salvarLayoutControlesToque(it); atualizarSelecao() }
            onSelecaoAlterada = { atualizarSelecao() }
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), dp(5), dp(8), dp(6))
            setBackgroundColor(bg)
        }
        root.addView(topBar(), lp(-1, dp(43)))

        val body = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        body.addView(painel, LinearLayout.LayoutParams(0, -1, 1f).apply {
            rightMargin = dp(7); topMargin = dp(5); bottomMargin = dp(5)
        })
        body.addView(toolPanel(), lp(dp(174), -1).apply { topMargin = dp(5); bottomMargin = dp(5) })
        root.addView(body, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(bottomBar(), lp(-1, dp(43)))
        setContentView(root)
    }

    private fun topBar() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        addView(button("‹", false) { finish() }, lp(dp(42), dp(36)))
        addView(LinearLayout(this@ControlEditorActivity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(9), 0, 0, 0)
            addView(text("MALIX ", 19f, branco, true))
            addView(text("PS3", 19f, ciano, true))
            addView(text("   ⚙  EDITOR DE CONTROLOS", 13f, branco, true))
        }, LinearLayout.LayoutParams(0, -1, 1f))
        addView(button("⟳  Restaurar padrão") { painel.restaurarDisposicao() }, lp(dp(135), dp(36)))
    }

    private fun toolPanel() = LinearLayout(this@ControlEditorActivity).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(8), dp(7), dp(8), dp(7))
        background = surface(Color.rgb(0, 151, 255))
        addView(text("SELECIONAR BOTÃO", 11f, branco, true), lp(-1, dp(20)))
        val ids = listOf(
            "dpad" to "D-PAD", "left-stick" to "L3", "right-stick" to "R3",
            "l2" to "L2", "l1" to "L1", "r2" to "R2", "r1" to "R1",
            "triangle" to "△", "circle" to "○", "cross" to "×", "square" to "□",
            "select" to "SELECT", "start" to "START"
        )
        // Duas linhas compactas: todos os controlos selecionáveis sem scroll.
        val grid = LinearLayout(this@ControlEditorActivity).apply { orientation = LinearLayout.VERTICAL }
        ids.chunked(7).forEach { line ->
            val row = LinearLayout(this@ControlEditorActivity).apply { orientation = LinearLayout.HORIZONTAL }
            line.forEach { (id, name) ->
                row.addView(button(name) { painel.selecionarControle(id); atualizarSelecao() },
                    LinearLayout.LayoutParams(0, dp(25), 1f).apply { rightMargin = dp(2) })
            }
            grid.addView(row, lp(-1, dp(27)))
        }
        addView(grid)

        selecao = text("SELECIONADO · —", 11f, ciano, true)
        addView(selecao, lp(-1, dp(23)))
        tamanhoTexto = text("TAMANHO · 100%", 11f, branco, true)
        addView(tamanhoTexto, lp(-1, dp(18)))
        tamanho = SeekBar(this@ControlEditorActivity).apply {
            max = 100; progress = 35
            progressTintList = android.content.res.ColorStateList.valueOf(azul)
            thumbTintList = android.content.res.ColorStateList.valueOf(ciano)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser && !sincronizando) {
                        painel.definirTamanhoSelecionado((65 + p) / 100f)
                        atualizarSelecao(false)
                    }
                }
                override fun onStartTrackingTouch(b: SeekBar?) {}
                override fun onStopTrackingTouch(b: SeekBar?) {}
            })
        }
        addView(tamanho, lp(-1, dp(28)))
        val sizeActions = LinearLayout(this@ControlEditorActivity).apply { orientation = LinearLayout.HORIZONTAL }
        sizeActions.addView(button("− Diminuir") { painel.alterarTamanhoSelecionado(-.05f); atualizarSelecao() },
            LinearLayout.LayoutParams(0, dp(30), 1f).apply { rightMargin = dp(3) })
        sizeActions.addView(button("+ Aumentar", true) { painel.alterarTamanhoSelecionado(.05f); atualizarSelecao() },
            LinearLayout.LayoutParams(0, dp(30), 1f).apply { leftMargin = dp(3) })
        addView(sizeActions, lp(-1, dp(32)))

        opacidadeTexto = text("OPACIDADE · ${ajustes.opacidadeControles}%", 11f, branco, true)
        addView(opacidadeTexto, lp(-1, dp(20)))
        addView(SeekBar(this@ControlEditorActivity).apply {
            max = 80; progress = ajustes.opacidadeControles - 20
            progressTintList = android.content.res.ColorStateList.valueOf(azul)
            thumbTintList = android.content.res.ColorStateList.valueOf(ciano)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(b: SeekBar?, p: Int, fromUser: Boolean) {
                    if (fromUser) {
                        val v = p + 20; ajustes.opacidadeControles = v
                        painel.opacidade = v; opacidadeTexto.text = "OPACIDADE · $v%"
                    }
                }
                override fun onStartTrackingTouch(b: SeekBar?) {}
                override fun onStopTrackingTouch(b: SeekBar?) {}
            })
        }, lp(-1, dp(28)))

        lateinit var moveAction: TextView
        moveAction = button(if (modoMover) "✥  Mover: ativo" else "✥  Mover: inativo") {
            modoMover = !modoMover
            moveAction.text = if (modoMover) "✥  Mover: ativo" else "✥  Mover: inativo"
        }
        addView(moveAction, lp(-1, dp(31)))
        addView(button("⌖  Centralizar botões") {
            painel.restaurarDisposicao()
        }, lp(-1, dp(31)))
    }

    private fun bottomBar() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        addView(button("▣  Salvar configurações", true) {
            ajustes.salvarLayoutControlesToque(painel.obterControles())
            ajustes.opacidadeControles = painel.opacidade
            finish()
        }, LinearLayout.LayoutParams(0, -1, 1f).apply { rightMargin = dp(4) })
        addView(button("⟳  Restaurar padrão") {
            painel.restaurarDisposicao()
            ajustes.opacidadeControles = 76
            painel.opacidade = 76
            atualizarSelecao()
        }, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(4); rightMargin = dp(4) })
        addView(button("ⓘ  Ajuda") {
            android.widget.Toast.makeText(this@ControlEditorActivity,
                "Toque num botão para selecionar. Arraste-o na área de jogo e ajuste o tamanho no painel.",
                android.widget.Toast.LENGTH_LONG).show()
        }, LinearLayout.LayoutParams(0, -1, 1f).apply { leftMargin = dp(4) })
    }

    private fun atualizarSelecao(atualizarSeek: Boolean = true) {
        if (!::painel.isInitialized || !::selecao.isInitialized) return
        val item = painel.controleSelecionado() ?: return
        val pct = (item.escala * 100).toInt()
        selecao.text = "SELECIONADO · ${item.nome.uppercase()}"
        tamanhoTexto.text = "TAMANHO · $pct%"
        if (atualizarSeek && ::tamanho.isInitialized) {
            sincronizando = true
            tamanho.progress = (pct - 65).coerceIn(0, 100)
            sincronizando = false
        }
    }
}
