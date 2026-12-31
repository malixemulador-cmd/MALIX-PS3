package com.malix.ps3

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ComposeShader
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.view.View

class PadDiagram(context: Context) : View(context) {

    var destaque: Int = 0
        set(valor) {
            field = valor
            invalidate()
        }

    private fun preencheCorpo(w: Float): Paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        shader = ComposeShader(
            LinearGradient(0f, 0f, 0f, ALTURA, CORPO_CLARO, CORPO_ESCURO, Shader.TileMode.CLAMP),
            LinearGradient(0f, 0f, w, 0f, Color.argb(50, 26, 159, 255), Color.TRANSPARENT, Shader.TileMode.CLAMP),
            PorterDuff.Mode.SRC_OVER,
        )
    }

    private val peca = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(52, 58, 66) }
    private val pecaClara = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(66, 74, 84) }
    private val ativo = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = COR_ACENTO }
    private val centro = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(24, 28, 34) }
    private val contorno = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 26, 159, 255)
        style = Paint.Style.STROKE
        strokeWidth = 3f
    }
    private val traco = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(236, 240, 245)
        style = Paint.Style.STROKE
        strokeWidth = 3.2f
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val tracoAtivo = Paint(traco).apply { color = Color.rgb(9, 11, 16) }
    private val rotulo = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(236, 240, 245)
        textAlign = Paint.Align.CENTER
        typeface = Typeface.DEFAULT_BOLD
    }
    private val anel = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(132, 140, 156)
        style = Paint.Style.STROKE
        strokeWidth = 2.6f
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val escala = minOf(w / LARGURA, h / ALTURA)
        if (escala <= 0f) return

        canvas.save()
        canvas.translate((w - LARGURA * escala) / 2f, (h - ALTURA * escala) / 2f)
        canvas.scale(escala, escala)

        val corpo = Path().apply {
            addRoundRect(RectF(22f, 44f, 438f, 178f), 66f, 66f, Path.Direction.CW)
            op(Path().apply { addOval(RectF(10f, 118f, 132f, 262f), Path.Direction.CW) }, Path.Op.UNION)
            op(Path().apply { addOval(RectF(328f, 118f, 450f, 262f), Path.Direction.CW) }, Path.Op.UNION)
        }
        canvas.drawPath(corpo, preencheCorpo(w))
        canvas.drawPath(corpo, contorno)

        pilula(canvas, RectF(54f, 14f, 126f, 38f), PadInput.L2, "L2", 13f)
        pilula(canvas, RectF(64f, 42f, 132f, 64f), PadInput.L1, "L1", 13f)
        pilula(canvas, RectF(334f, 14f, 406f, 38f), PadInput.R2, "R2", 13f)
        pilula(canvas, RectF(328f, 42f, 396f, 64f), PadInput.R1, "R1", 13f)

        bloco(canvas, RectF(112f, 78f, 138f, 104f), PadInput.UP)
        bloco(canvas, RectF(86f, 104f, 112f, 130f), PadInput.LEFT)
        bloco(canvas, RectF(112f, 104f, 138f, 130f), 0)
        bloco(canvas, RectF(138f, 104f, 164f, 130f), PadInput.RIGHT)
        bloco(canvas, RectF(112f, 130f, 138f, 156f), PadInput.DOWN)

        acao(canvas, 322f, 78f, PadInput.TRIANGLE, VERDE_TRIANGULO) { p, cor ->
            p.color = cor
            val t = Path().apply {
                moveTo(322f, 66f)
                lineTo(333f, 86f)
                lineTo(311f, 86f)
                close()
            }
            canvas.drawPath(t, p)
        }
        acao(canvas, 356f, 112f, PadInput.CIRCLE, VERMELHO_CIRCULO) { p, cor ->
            p.color = cor
            canvas.drawCircle(356f, 112f, 9f, p)
        }
        acao(canvas, 322f, 146f, PadInput.CROSS, AZUL_CRUZ) { p, cor ->
            p.color = cor
            canvas.drawLine(313f, 137f, 331f, 155f, p)
            canvas.drawLine(331f, 137f, 313f, 155f, p)
        }
        acao(canvas, 288f, 112f, PadInput.SQUARE, ROSA_QUADRADO) { p, cor ->
            p.color = cor
            canvas.drawRoundRect(RectF(279f, 103f, 297f, 121f), 3f, 3f, p)
        }

        pilula(canvas, RectF(186f, 112f, 232f, 132f), PadInput.SELECT, "SELECT", 9f)
        pilula(canvas, RectF(238f, 112f, 284f, 132f), PadInput.START, "START", 9f)

        stick(canvas, 218f, 168f, PadInput.L3)
        stick(canvas, 252f, 168f, PadInput.R3)

        canvas.restore()
    }

    private fun halo(canvas: Canvas, cx: Float, cy: Float, raio: Float) {
        val brilho = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(90, 26, 159, 255)
        }
        canvas.drawCircle(cx, cy, raio, brilho)
    }

    private fun bloco(canvas: Canvas, r: RectF, bit: Int) {
        val aceso = bit != 0 && destaque == bit
        if (aceso) halo(canvas, r.centerX(), r.centerY(), 26f)
        canvas.drawRoundRect(r, 6f, 6f, if (aceso) ativo else peca)
    }

    private fun acao(canvas: Canvas, cx: Float, cy: Float, bit: Int, cor: Int, simbolo: (Paint, Int) -> Unit) {
        val aceso = destaque == bit
        if (aceso) halo(canvas, cx, cy, 24f)
        canvas.drawCircle(cx, cy, 15f, if (aceso) ativo else pecaClara)
        simbolo(if (aceso) tracoAtivo.apply { style = Paint.Style.FILL_AND_STROKE } else traco, cor)
    }

    private fun stick(canvas: Canvas, cx: Float, cy: Float, bit: Int) {
        val aceso = destaque == bit
        if (aceso) halo(canvas, cx, cy, 28f)
        canvas.drawCircle(cx, cy, 17f, if (aceso) ativo else peca)
        anel.color = if (aceso) COR_ESCURO else Color.rgb(132, 140, 156)
        canvas.drawCircle(cx, cy, 17f, anel)
        canvas.drawCircle(cx, cy, 7f, if (aceso) ativo else centro)
    }

    private fun pilula(canvas: Canvas, r: RectF, bit: Int, texto: String, tamanho: Float) {
        val aceso = destaque == bit
        if (aceso) halo(canvas, r.centerX(), r.centerY(), 26f)
        canvas.drawRoundRect(r, 10f, 10f, if (aceso) ativo else peca)
        rotulo.textSize = tamanho
        rotulo.color = if (aceso) COR_ESCURO else Color.rgb(236, 240, 245)
        canvas.drawText(texto, r.centerX(), r.centerY() + tamanho * 0.36f, rotulo)
    }

    private companion object {
        const val LARGURA = 460f
        const val ALTURA = 280f
        const val COR_ESCURO = Color.rgb(9, 11, 16)
        const val COR_ACENTO = Color.rgb(26, 159, 255)
        const val CORPO_CLARO = Color.rgb(46, 52, 60)
        const val CORPO_ESCURO = Color.rgb(24, 28, 34)
        const val VERDE_TRIANGULO = Color.rgb(60, 200, 120)
        const val VERMELHO_CIRCULO = Color.rgb(235, 90, 90)
        const val AZUL_CRUZ = Color.rgb(90, 150, 235)
        const val ROSA_QUADRADO = Color.rgb(225, 120, 200)
    }
}
