package com.malix.ps3

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.hypot

/** Tipos de elementos do comando virtual. */
enum class TipoControleToque { BOTAO, DIRECIONAL, ANALOGICO, GATILHO }

data class ControleToque(
    val id: String,
    val nome: String,
    val bit: Int,
    val tipo: TipoControleToque,
    val x: Float,
    val y: Float,
    val escala: Float = 1f,
)

/** Disposição inicial do comando virtual para um ecrã de jogo em qualquer proporção. */
object LayoutPadraoToque {
    val controles = listOf(
        ControleToque("l2", "L2", PadInput.L2, TipoControleToque.GATILHO, 0.14f, 0.23f, 0.95f),
        ControleToque("l1", "L1", PadInput.L1, TipoControleToque.GATILHO, 0.14f, 0.35f, 0.95f),
        ControleToque("r2", "R2", PadInput.R2, TipoControleToque.GATILHO, 0.86f, 0.23f, 0.95f),
        ControleToque("r1", "R1", PadInput.R1, TipoControleToque.GATILHO, 0.86f, 0.35f, 0.95f),
        ControleToque("select", "SELECT", PadInput.SELECT, TipoControleToque.BOTAO, 0.44f, 0.13f, 0.85f),
        ControleToque("start", "START", PadInput.START, TipoControleToque.BOTAO, 0.56f, 0.13f, 0.85f),
        ControleToque("dpad", "Direcional", 0, TipoControleToque.DIRECIONAL, 0.15f, 0.61f, 1f),
        ControleToque("left-stick", "Analógico esquerdo", PadInput.L3, TipoControleToque.ANALOGICO, 0.23f, 0.83f, 1f),
        ControleToque("right-stick", "Analógico direito", PadInput.R3, TipoControleToque.ANALOGICO, 0.70f, 0.83f, 1f),
        ControleToque("triangle", "Triângulo", PadInput.TRIANGLE, TipoControleToque.BOTAO, 0.86f, 0.48f, 1f),
        ControleToque("circle", "Círculo", PadInput.CIRCLE, TipoControleToque.BOTAO, 0.92f, 0.60f, 1f),
        ControleToque("cross", "X", PadInput.CROSS, TipoControleToque.BOTAO, 0.86f, 0.72f, 1f),
        ControleToque("square", "Quadrado", PadInput.SQUARE, TipoControleToque.BOTAO, 0.80f, 0.60f, 1f),
    )
}

/**
 * Controlos virtuais usados tanto no editor de layout como durante a execução do jogo.
 * No editor, um elemento é selecionado e arrastado. No jogo, os mesmos elementos geram
 * os bits e os eixos que o núcleo já recebe através de PadInput.
 */
class TouchPadView(context: Context) : View(context) {

    private data class ToqueAtivo(val idControle: String, var x: Float, var y: Float)

    var modoEdicao: Boolean = false
        set(valor) {
            field = valor
            invalidate()
        }

    var opacidade: Int = 76
        set(valor) {
            field = valor.coerceIn(20, 100)
            invalidate()
        }

    var zonaMorta: Float = 0.08f
    var inverterEixos: BooleanArray = BooleanArray(4)

    var onInputChanged: ((botoes: Int, analogicos: Int, analogicosAtivos: Boolean) -> Unit)? = null
    var onLayoutAlterado: ((List<ControleToque>) -> Unit)? = null
    var onSelecaoAlterada: ((ControleToque?) -> Unit)? = null

    private var controles = LayoutPadraoToque.controles.toMutableList()
    private var selecionadoId: String? = null
    private val toques = mutableMapOf<Int, ToqueAtivo>()
    private var ponteiroEdicao = -1
    private var deslocamentoX = 0f
    private var deslocamentoY = 0f

    private val tinta = Paint(Paint.ANTI_ALIAS_FLAG)
    private val texto = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val retangulo = RectF()

    init {
        setWillNotDraw(false)
        isClickable = true
        isFocusable = true
    }

    fun definirControles(novos: List<ControleToque>) {
        controles = novos.map { it.copy() }.toMutableList()
        if (modoEdicao && selecionadoId == null) selecionadoId = "cross"
        onSelecaoAlterada?.invoke(controleSelecionado())
        invalidate()
    }

    fun obterControles(): List<ControleToque> = controles.map { it.copy() }

    fun controleSelecionado(): ControleToque? = controles.firstOrNull { it.id == selecionadoId }

    /** Seleciona um controlo pelo identificador, usado pelos atalhos do editor. */
    fun selecionarControle(id: String) {
        if (controles.none { it.id == id }) return
        selecionadoId = id
        onSelecaoAlterada?.invoke(controleSelecionado())
        invalidate()
    }

    /** Define o tamanho exato do controlo selecionado (65% a 165%). */
    fun definirTamanhoSelecionado(escala: Float) {
        val indice = controles.indexOfFirst { it.id == selecionadoId }
        if (indice < 0) return
        val atual = controles[indice]
        controles[indice] = atual.copy(escala = escala.coerceIn(0.65f, 1.65f))
        onLayoutAlterado?.invoke(obterControles())
        onSelecaoAlterada?.invoke(controleSelecionado())
        invalidate()
    }

    fun alterarTamanhoSelecionado(delta: Float) {
        val indice = controles.indexOfFirst { it.id == selecionadoId }
        if (indice < 0) return
        val atual = controles[indice]
        controles[indice] = atual.copy(escala = (atual.escala + delta).coerceIn(0.65f, 1.65f))
        onLayoutAlterado?.invoke(obterControles())
        invalidate()
    }

    fun restaurarDisposicao() {
        controles = LayoutPadraoToque.controles.map { it.copy() }.toMutableList()
        selecionadoId = "cross"
        onSelecaoAlterada?.invoke(controleSelecionado())
        onLayoutAlterado?.invoke(obterControles())
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (width <= 0 || height <= 0) return

        if (modoEdicao) desenharFundoEditor(canvas)
        controles.forEach { controle -> desenharControle(canvas, controle) }

        if (modoEdicao) {
            tinta.color = Color.argb(190, 139, 150, 165)
            tinta.textSize = dp(9f)
            tinta.textAlign = Paint.Align.LEFT
            tinta.typeface = Typeface.DEFAULT
            canvas.drawText("ARRASTE PARA MOVER  •  SELECIONE PARA REDIMENSIONAR", dp(9f), height - dp(8f), tinta)
        }
    }

    private fun desenharFundoEditor(canvas: Canvas) {
        tinta.color = Color.rgb(11, 18, 27)
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), dp(14f), dp(14f), tinta)

        tinta.color = Color.argb(28, 105, 145, 184)
        tinta.strokeWidth = dp(1f)
        val passo = dp(24f)
        var x = 0f
        while (x < width) {
            canvas.drawLine(x, 0f, x, height.toFloat(), tinta)
            x += passo
        }
        var y = 0f
        while (y < height) {
            canvas.drawLine(0f, y, width.toFloat(), y, tinta)
            y += passo
        }

        tinta.color = Color.argb(150, 255, 255, 255)
        tinta.textAlign = Paint.Align.CENTER
        tinta.textSize = dp(10f)
        tinta.typeface = Typeface.DEFAULT_BOLD
        canvas.drawText("MALIX PS3  •  ÁREA DE JOGO", width / 2f, dp(15f), tinta)
    }

    private fun desenharControle(canvas: Canvas, item: ControleToque) {
        val cx = item.x * width
        val cy = item.y * height
        val alpha = (opacidade * 2.55f).toInt().coerceIn(0, 255)
        val selecionado = modoEdicao && item.id == selecionadoId
        val pressionado = toques.values.any { it.idControle == item.id }
        val fundo = if (pressionado) Color.rgb(10, 135, 242) else Color.rgb(15, 38, 65)
        canvas.save()
        val escalaVisual = escalaSuperficie()
        canvas.scale(escalaVisual, escalaVisual, cx, cy)

        when (item.tipo) {
            TipoControleToque.DIRECIONAL -> {
                val raio = dp(43f) * item.escala
                desenharBaseCircular(canvas, cx, cy, raio, fundo, alpha, selecionado)
                tinta.color = Color.argb(alpha, 12, 19, 28)
                canvas.drawRoundRect(cx - raio * 0.25f, cy - raio * 0.93f, cx + raio * 0.25f, cy + raio * 0.93f, dp(7f), dp(7f), tinta)
                canvas.drawRoundRect(cx - raio * 0.93f, cy - raio * 0.25f, cx + raio * 0.93f, cy + raio * 0.25f, dp(7f), dp(7f), tinta)
                tinta.color = Color.argb(220, 226, 234, 243)
                desenharSeta(canvas, cx, cy - raio * 0.50f, "cima", dp(7f) * item.escala, tinta)
                desenharSeta(canvas, cx, cy + raio * 0.50f, "baixo", dp(7f) * item.escala, tinta)
                desenharSeta(canvas, cx - raio * 0.50f, cy, "esquerda", dp(7f) * item.escala, tinta)
                desenharSeta(canvas, cx + raio * 0.50f, cy, "direita", dp(7f) * item.escala, tinta)
            }

            TipoControleToque.ANALOGICO -> {
                val raio = dp(36f) * item.escala
                desenharBaseCircular(canvas, cx, cy, raio, fundo, alpha, selecionado)
                tinta.color = Color.argb(alpha, 9, 15, 23)
                canvas.drawCircle(cx, cy, raio * 0.70f, tinta)
                val toque = toques.values.firstOrNull { it.idControle == item.id }
                val mx = toque?.x?.coerceIn(cx - raio * 0.56f, cx + raio * 0.56f) ?: cx
                val my = toque?.y?.coerceIn(cy - raio * 0.56f, cy + raio * 0.56f) ?: cy
                tinta.color = Color.argb(230, 116, 132, 150)
                canvas.drawCircle(mx, my, raio * 0.38f, tinta)
                tinta.color = Color.argb(210, 225, 234, 245)
                tinta.style = Paint.Style.STROKE
                tinta.strokeWidth = dp(1.5f)
                canvas.drawCircle(mx, my, raio * 0.38f, tinta)
                tinta.style = Paint.Style.FILL
            }

            TipoControleToque.GATILHO -> {
                val largura = dp(62f) * item.escala
                val altura = dp(29f) * item.escala
                retangulo.set(cx - largura / 2f, cy - altura / 2f, cx + largura / 2f, cy + altura / 2f)
                tinta.color = Color.argb(alpha, Color.red(fundo), Color.green(fundo), Color.blue(fundo))
                canvas.drawRoundRect(retangulo, dp(9f), dp(9f), tinta)
                tinta.color = Color.argb(230, 225, 234, 245)
                tinta.textAlign = Paint.Align.CENTER
                tinta.textSize = dp(11f) * item.escala
                canvas.drawText(item.nome, cx, cy + dp(4f), tinta)
                if (selecionado) desenharSelecaoRetangular(canvas, retangulo, dp(4f))
            }

            TipoControleToque.BOTAO -> {
                val raio = dp(if (item.id == "start" || item.id == "select") 23f else 24f) * item.escala
                desenharBaseCircular(canvas, cx, cy, raio, fundo, alpha, selecionado)
                val corSimbolo = when (item.id) {
                    "triangle" -> Color.rgb(90, 220, 145)
                    "circle" -> Color.rgb(248, 105, 105)
                    "cross" -> Color.rgb(106, 164, 255)
                    "square" -> Color.rgb(226, 132, 217)
                    else -> Color.rgb(239, 244, 250)
                }
                tinta.color = corSimbolo
                tinta.textAlign = Paint.Align.CENTER
                tinta.textSize = dp(8f) * item.escala
                tinta.typeface = Typeface.DEFAULT_BOLD
                val simboloRaio = raio * 0.42f
                when (item.id) {
                    "triangle" -> {
                        val simbolo = Path().apply {
                            moveTo(cx, cy - simboloRaio)
                            lineTo(cx - simboloRaio * 0.88f, cy + simboloRaio * 0.70f)
                            lineTo(cx + simboloRaio * 0.88f, cy + simboloRaio * 0.70f)
                            close()
                        }
                        tinta.style = Paint.Style.STROKE
                        tinta.strokeWidth = dp(2f)
                        canvas.drawPath(simbolo, tinta)
                    }
                    "circle" -> {
                        tinta.style = Paint.Style.STROKE
                        tinta.strokeWidth = dp(2f)
                        canvas.drawCircle(cx, cy, simboloRaio * 0.78f, tinta)
                    }
                    "cross" -> {
                        tinta.style = Paint.Style.STROKE
                        tinta.strokeWidth = dp(3f)
                        tinta.strokeCap = Paint.Cap.ROUND
                        canvas.drawLine(cx - simboloRaio * 0.72f, cy - simboloRaio * 0.72f, cx + simboloRaio * 0.72f, cy + simboloRaio * 0.72f, tinta)
                        canvas.drawLine(cx + simboloRaio * 0.72f, cy - simboloRaio * 0.72f, cx - simboloRaio * 0.72f, cy + simboloRaio * 0.72f, tinta)
                    }
                    "square" -> {
                        tinta.style = Paint.Style.STROKE
                        tinta.strokeWidth = dp(2f)
                        retangulo.set(cx - simboloRaio * 0.72f, cy - simboloRaio * 0.72f, cx + simboloRaio * 0.72f, cy + simboloRaio * 0.72f)
                        canvas.drawRoundRect(retangulo, dp(2f), dp(2f), tinta)
                    }
                    else -> {
                        tinta.style = Paint.Style.FILL
                        val rotulo = if (item.id == "start") "START" else if (item.id == "select") "SELECT" else item.nome
                        canvas.drawText(rotulo, cx, cy + tinta.textSize * 0.34f, tinta)
                    }
                }
                tinta.style = Paint.Style.FILL
            }
        }
        canvas.restore()
    }


    private fun desenharSeta(canvas: Canvas, cx: Float, cy: Float, direcao: String, tamanho: Float, paint: Paint) {
        val caminho = Path().apply {
            when (direcao) {
                "cima" -> {
                    moveTo(cx, cy - tamanho)
                    lineTo(cx - tamanho * 0.72f, cy + tamanho * 0.55f)
                    lineTo(cx + tamanho * 0.72f, cy + tamanho * 0.55f)
                }
                "baixo" -> {
                    moveTo(cx, cy + tamanho)
                    lineTo(cx - tamanho * 0.72f, cy - tamanho * 0.55f)
                    lineTo(cx + tamanho * 0.72f, cy - tamanho * 0.55f)
                }
                "esquerda" -> {
                    moveTo(cx - tamanho, cy)
                    lineTo(cx + tamanho * 0.55f, cy - tamanho * 0.72f)
                    lineTo(cx + tamanho * 0.55f, cy + tamanho * 0.72f)
                }
                else -> {
                    moveTo(cx + tamanho, cy)
                    lineTo(cx - tamanho * 0.55f, cy - tamanho * 0.72f)
                    lineTo(cx - tamanho * 0.55f, cy + tamanho * 0.72f)
                }
            }
            close()
        }
        paint.style = Paint.Style.FILL
        canvas.drawPath(caminho, paint)
    }

    private fun desenharBaseCircular(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        raio: Float,
        cor: Int,
        alpha: Int,
        selecionado: Boolean,
    ) {
        tinta.color = Color.argb(alpha, Color.red(cor), Color.green(cor), Color.blue(cor))
        canvas.drawCircle(cx, cy, raio, tinta)
        tinta.color = Color.argb(210, 39, 166, 255)
        tinta.style = Paint.Style.STROKE
        tinta.strokeWidth = dp(1.5f)
        canvas.drawCircle(cx, cy, raio, tinta)
        tinta.style = Paint.Style.FILL
        if (selecionado) desenharSelecao(canvas, cx, cy, raio + dp(5f))
    }

    private fun desenharSelecao(canvas: Canvas, cx: Float, cy: Float, raio: Float) {
        tinta.color = Color.rgb(28, 181, 255)
        tinta.style = Paint.Style.STROKE
        tinta.strokeWidth = dp(2.6f)
        canvas.drawCircle(cx, cy, raio, tinta)
        tinta.style = Paint.Style.FILL
    }

    private fun desenharSelecaoRetangular(canvas: Canvas, base: RectF, margem: Float) {
        tinta.color = Color.rgb(26, 159, 255)
        tinta.style = Paint.Style.STROKE
        tinta.strokeWidth = dp(2f)
        retangulo.set(base.left - margem, base.top - margem, base.right + margem, base.bottom + margem)
        canvas.drawRoundRect(retangulo, dp(11f), dp(11f), tinta)
        tinta.style = Paint.Style.FILL
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val indice = event.actionIndex
                val pointerId = event.getPointerId(indice)
                val x = event.getX(indice)
                val y = event.getY(indice)
                if (modoEdicao) {
                    parent?.requestDisallowInterceptTouchEvent(true)
                    val item = encontrarControle(x, y)
                    selecionadoId = item?.id
                    ponteiroEdicao = pointerId
                    if (item != null) {
                        deslocamentoX = x - item.x * width
                        deslocamentoY = y - item.y * height
                    }
                    onSelecaoAlterada?.invoke(item)
                    invalidate()
                } else {
                    val item = encontrarControle(x, y)
                    if (item != null) {
                        toques[pointerId] = ToqueAtivo(item.id, x, y)
                        atualizarEntrada()
                        invalidate()
                    }
                }
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (modoEdicao && ponteiroEdicao >= 0) {
                    val indice = (0 until event.pointerCount).firstOrNull { event.getPointerId(it) == ponteiroEdicao }
                    if (indice != null) {
                        val itemIndice = controles.indexOfFirst { it.id == selecionadoId }
                        if (itemIndice >= 0) {
                            val nx = ((event.getX(indice) - deslocamentoX) / width.coerceAtLeast(1)).coerceIn(0.035f, 0.965f)
                            val ny = ((event.getY(indice) - deslocamentoY) / height.coerceAtLeast(1)).coerceIn(0.07f, 0.94f)
                            controles[itemIndice] = controles[itemIndice].copy(x = nx, y = ny)
                            invalidate()
                        }
                    }
                } else if (!modoEdicao) {
                    for (indice in 0 until event.pointerCount) {
                        val id = event.getPointerId(indice)
                        toques[id]?.let {
                            it.x = event.getX(indice)
                            it.y = event.getY(indice)
                        }
                    }
                    atualizarEntrada()
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_POINTER_UP, MotionEvent.ACTION_UP -> {
                val id = event.getPointerId(event.actionIndex)
                if (modoEdicao) {
                    if (id == ponteiroEdicao) {
                        ponteiroEdicao = -1
                        onLayoutAlterado?.invoke(obterControles())
                    }
                    parent?.requestDisallowInterceptTouchEvent(false)
                } else {
                    toques.remove(id)
                    atualizarEntrada()
                    invalidate()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                ponteiroEdicao = -1
                toques.clear()
                parent?.requestDisallowInterceptTouchEvent(false)
                atualizarEntrada()
                invalidate()
                return true
            }
        }
        return true
    }

    private fun encontrarControle(x: Float, y: Float): ControleToque? = controles.asReversed().firstOrNull { item ->
        val cx = item.x * width
        val cy = item.y * height
        when (item.tipo) {
            TipoControleToque.GATILHO -> {
                val metadeLargura = dp(36f) * item.escala * escalaSuperficie()
                val metadeAltura = dp(20f) * item.escala * escalaSuperficie()
                abs(x - cx) <= metadeLargura && abs(y - cy) <= metadeAltura
            }
            TipoControleToque.DIRECIONAL -> hypot(x - cx, y - cy) <= dp(52f) * item.escala * escalaSuperficie()
            TipoControleToque.ANALOGICO -> hypot(x - cx, y - cy) <= dp(48f) * item.escala * escalaSuperficie()
            TipoControleToque.BOTAO -> hypot(x - cx, y - cy) <= dp(31f) * item.escala * escalaSuperficie()
        }
    }

    private fun atualizarEntrada() {
        var botoes = 0
        var lx = 128f
        var ly = 128f
        var rx = 128f
        var ry = 128f
        var analogicosAtivos = false

        toques.values.forEach { toque ->
            val item = controles.firstOrNull { it.id == toque.idControle } ?: return@forEach
            val cx = item.x * width
            val cy = item.y * height
            when (item.tipo) {
                TipoControleToque.BOTAO, TipoControleToque.GATILHO -> botoes = botoes or item.bit
                TipoControleToque.DIRECIONAL -> {
                    val raio = dp(43f) * item.escala * escalaSuperficie()
                    val dx = (toque.x - cx) / raio
                    val dy = (toque.y - cy) / raio
                    if (dx < -0.22f) botoes = botoes or PadInput.LEFT
                    if (dx > 0.22f) botoes = botoes or PadInput.RIGHT
                    if (dy < -0.22f) botoes = botoes or PadInput.UP
                    if (dy > 0.22f) botoes = botoes or PadInput.DOWN
                }
                TipoControleToque.ANALOGICO -> {
                    analogicosAtivos = true
                    val raio = dp(34f) * item.escala * escalaSuperficie()
                    val dx = ((toque.x - cx) / raio).coerceIn(-1f, 1f)
                    val dy = ((toque.y - cy) / raio).coerceIn(-1f, 1f)
                    if (item.id == "left-stick") {
                        lx = PadInput.eixoParaByte(dx, zonaMorta).toFloat()
                        ly = PadInput.eixoParaByte(dy, zonaMorta).toFloat()
                    } else {
                        rx = PadInput.eixoParaByte(dx, zonaMorta).toFloat()
                        ry = PadInput.eixoParaByte(dy, zonaMorta).toFloat()
                    }
                    if (hypot(dx, dy) < 0.22f) botoes = botoes or item.bit
                }
            }
        }

        val eixoLX = if (inverterEixos.getOrNull(0) == true) PadInput.inverterEixo(lx.toInt()) else lx.toInt()
        val eixoLY = if (inverterEixos.getOrNull(1) == true) PadInput.inverterEixo(ly.toInt()) else ly.toInt()
        val eixoRX = if (inverterEixos.getOrNull(2) == true) PadInput.inverterEixo(rx.toInt()) else rx.toInt()
        val eixoRY = if (inverterEixos.getOrNull(3) == true) PadInput.inverterEixo(ry.toInt()) else ry.toInt()
        val pacote = PadInput.empacotar(eixoLX, eixoLY, eixoRX, eixoRY)
        onInputChanged?.invoke(botoes, pacote, analogicosAtivos)
    }

    private fun escalaSuperficie(): Float {
        val densidade = resources.displayMetrics.density
        val larguraDp = width / densidade
        val alturaDp = height / densidade
        val menorLado = minOf(larguraDp, alturaDp)
        val maiorLado = maxOf(larguraDp, alturaDp)
        return minOf(menorLado / 360f, maiorLado / 800f).coerceIn(0.35f, 1.25f)
    }

    private fun dp(valor: Float): Float = valor * resources.displayMetrics.density
}
