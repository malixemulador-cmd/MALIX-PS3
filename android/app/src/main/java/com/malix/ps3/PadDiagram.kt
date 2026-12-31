package com.malix.ps3

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View

/**
 * Desenho do controle do PS3 usado na tela de mapeamento. O botão que está esperando uma
 * tecla ([destaque]) acende em âmbar, para o usuário ver onde a tecla vai cair.
 *
 * O desenho é feito num espaço de 300 × 196 e escalado para o tamanho da view, então os
 * botões ficam grandes em telas de qualquer densidade.
 */
class PadDiagram(context: Context) : View(context) {

    /** Bit do botão aguardando nova tecla (0 = nenhum). */
    var destaque: Int = 0
        set(valor) {
            field = valor
            invalidate()
        }

    private val preenchimento = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(29, 35, 48) }
    private val contorno = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(46, 196, 182)
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val peca = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(44, 52, 68) }
    private val ativo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(240, 170, 70) }
    private val centro = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(19, 23, 32) }
    private val traco = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(236, 240, 245)
        style = Paint.Style.STROKE
        strokeWidth = 2.6f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val tracoAtivo = Paint(traco).apply { color = COR_ESCURO }
    private val rotulo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(236, 240, 245)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val anel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = COR_ANEL
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val escala = minOf(w / LARGURA, h / ALTURA)
        if (escala <= 0f) return

        canvas.save()
        canvas.translate((w - LARGURA * escala) / 2f, (h - ALTURA * escala) / 2f)
        canvas.scale(escala, escala)

        // Silhueta: corpo arredondado unido às duas alças.
        val corpo = Path().apply {
            addRoundRect(RectF(16f, 28f, 284f, 130f), 46f, 46f, Path.Direction.CW)
            op(Path().apply { addOval(RectF(18f, 78f, 88f, 186f), Path.Direction.CW) }, Path.Op.UNION)
            op(Path().apply { addOval(RectF(212f, 78f, 282f, 186f), Path.Direction.CW) }, Path.Op.UNION)
        }
        canvas.drawPath(corpo, preenchimento)
        canvas.drawPath(corpo, contorno)

        // Gatilhos (L2/R2) e ombros (L1/R1).
        pilula(canvas, RectF(36f, 10f, 96f, 28f), PadInput.L2, "L2", 10f)
        pilula(canvas, RectF(44f, 28f, 104f, 46f), PadInput.L1, "L1", 10f)
        pilula(canvas, RectF(204f, 10f, 264f, 28f), PadInput.R2, "R2", 10f)
        pilula(canvas, RectF(196f, 28f, 256f, 46f), PadInput.R1, "R1", 10f)

        // Direcional.
        bloco(canvas, RectF(70f, 52f, 90f, 72f), PadInput.UP)
        bloco(canvas, RectF(50f, 72f, 70f, 92f), PadInput.LEFT)
        bloco(canvas, RectF(70f, 72f, 90f, 92f), 0)
        bloco(canvas, RectF(90f, 72f, 110f, 92f), PadInput.RIGHT)
        bloco(canvas, RectF(70f, 92f, 90f, 112f), PadInput.DOWN)

        // Botões de ação: triângulo, círculo, X e quadrado.
        acao(canvas, 220f, 56f, PadInput.TRIANGLE) { p ->
            val t = Path().apply {
                moveTo(220f, 48f)
                lineTo(228f, 62f)
                lineTo(212f, 62f)
                close()
            }
            canvas.drawPath(t, p)
        }
        acao(canvas, 246f, 82f, PadInput.CIRCLE) { p -> canvas.drawCircle(246f, 82f, 7f, p) }
        acao(canvas, 220f, 108f, PadInput.CROSS) { p ->
            canvas.drawLine(213f, 101f, 227f, 115f, p)
            canvas.drawLine(227f, 101f, 213f, 115f, p)
        }
        acao(canvas, 194f, 82f, PadInput.SQUARE) { p ->
            canvas.drawRoundRect(RectF(187f, 75f, 201f, 89f), 2f, 2f, p)
        }

        // Select e Start, no centro e acima dos analógicos.
        pilula(canvas, RectF(112f, 78f, 144f, 92f), PadInput.SELECT, "SELECT", 6.5f)
        pilula(canvas, RectF(148f, 78f, 180f, 92f), PadInput.START, "START", 6.5f)

        // Analógicos: L3 e R3.
        stick(canvas, 128f, 108f, PadInput.L3)
        stick(canvas, 172f, 108f, PadInput.R3)

        canvas.restore()
    }

    /** Quadrado do direcional; o centro (bit 0) nunca acende. */
    private fun bloco(canvas: Canvas, r: RectF, bit: Int) {
        canvas.drawRoundRect(r, 5f, 5f, if (bit != 0 && destaque == bit) ativo else peca)
    }

    /** Botão redondo de ação com o símbolo desenhado dentro. */
    private fun acao(canvas: Canvas, cx: Float, cy: Float, bit: Int, simbolo: (Paint) -> Unit) {
        val aceso = destaque == bit
        canvas.drawCircle(cx, cy, 13f, if (aceso) ativo else peca)
        simbolo(if (aceso) tracoAtivo else traco)
    }

    /** Analógico com anel; o anel acende quando L3 ou R3 estão sendo mapeados. */
    private fun stick(canvas: Canvas, cx: Float, cy: Float, bit: Int) {
        val aceso = destaque == bit
        canvas.drawCircle(cx, cy, 13f, if (aceso) ativo else peca)
        anel.color = if (aceso) COR_ESCURO else COR_ANEL
        canvas.drawCircle(cx, cy, 13f, anel)
        canvas.drawCircle(cx, cy, 5f, if (aceso) ativo else centro)
    }

    /** Pílula com rótulo (L1, R1, L2, R2, Start, Select). */
    private fun pilula(canvas: Canvas, r: RectF, bit: Int, texto: String, tamanho: Float) {
        val aceso = destaque == bit
        canvas.drawRoundRect(r, 8f, 8f, if (aceso) ativo else peca)
        rotulo.textSize = tamanho
        rotulo.color = if (aceso) COR_ESCURO else Color.rgb(236, 240, 245)
        canvas.drawText(texto, r.centerX(), r.centerY() + tamanho * 0.36f, rotulo)
    }

    private companion object {
        const val LARGURA = 300f
        const val ALTURA = 196f
        val COR_ESCURO = Color.rgb(9, 11, 16)
        val COR_ANEL = Color.rgb(132, 140, 156)
    }
}
