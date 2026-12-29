package com.malix.ps3

import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity

/**
 * Tela de jogo: carrega o ELF escolhido e roda o núcleo em uma thread de fundo,
 * mostrando o quadro da GPU a cada passo. O loop é de fundo; a UI só recebe o bitmap pronto.
 */
class PlayActivity : ComponentActivity() {

    private val principal = Handler(Looper.getMainLooper())
    @Volatile private var rodando = false
    private var thread: Thread? = null

    private lateinit var imagem: ImageView
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        imagem = ImageView(this).apply {
            scaleType = ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
        }
        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            setBackgroundColor(Color.argb(160, 0, 0, 0))
            setPadding(24, 12, 24, 12)
            text = "Carregando…"
        }
        val sair = Button(this).apply {
            text = "Sair"
            setOnClickListener { finish() }
        }

        setContentView(FrameLayout(this).apply {
            addView(imagem, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START))
            addView(sair, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END))
        })

        val uri = intent.getStringExtra(EXTRA_URI)?.let(Uri::parse)
        val nome = intent.getStringExtra(EXTRA_NOME) ?: "jogo"
        if (uri == null) {
            status.text = "Nenhum jogo selecionado."
            return
        }
        iniciar(uri, nome)
    }

    private fun iniciar(uri: Uri, nome: String) {
        rodando = true
        thread = Thread {
            val bytes = try {
                contentResolver.openInputStream(uri)?.use { it.readBytes() }
            } catch (e: Exception) {
                null
            }
            if (bytes == null) {
                mostrar("Não foi possível ler $nome.")
                return@Thread
            }

            val largura = MalixNative.WIDTH
            val altura = MalixNative.HEIGHT
            val handle = MalixNative.create(largura, altura, 256L * 1024 * 1024)
            if (handle == 0L) {
                mostrar("Falha ao criar a máquina.")
                return@Thread
            }
            try {
                val carga = MalixNative.loadElf(handle, bytes)
                if (carga != MalixNative.OK) {
                    mostrar("$nome: arquivo não suportado (código $carga).")
                    return@Thread
                }
                val pixels = IntArray(largura * altura)
                while (rodando) {
                    val code = MalixNative.run(handle, LOTE_DE_RODADAS)
                    if (code != MalixNative.OK) {
                        mostrar("$nome parou: ${descreverErro(code)}.")
                        break
                    }
                    val copiados = MalixNative.frame(handle, pixels)
                    if (copiados > 0) {
                        val bitmap = Bitmap.createBitmap(largura, altura, Bitmap.Config.ARGB_8888)
                        bitmap.setPixels(pixels, 0, largura, 0, 0, largura, altura)
                        principal.post { if (rodando) imagem.setImageBitmap(bitmap) }
                    }
                    val rodadas = MalixNative.stat(handle, 0)
                    principal.post { if (rodando) status.text = "$nome · rodadas: $rodadas" }
                    Thread.sleep(INTERVALO_MS)
                }
            } finally {
                MalixNative.destroy(handle)
            }
        }.apply { start() }
    }

    private fun mostrar(texto: String) {
        principal.post { status.text = texto }
    }

    private fun descreverErro(code: Int): String = when (code) {
        MalixNative.PPU_ERROR -> "instrução não suportada pela PPU"
        MalixNative.SPU_ERROR -> "instrução não suportada pelo SPU"
        MalixNative.GPU_FIFO_ERROR -> "comando inválido para a GPU"
        MalixNative.PANIC -> "erro interno"
        else -> "código $code"
    }

    override fun onDestroy() {
        rodando = false
        thread?.join(500) // a thread libera a máquina ao terminar
        super.onDestroy()
    }

    companion object {
        const val EXTRA_URI = "uri"
        const val EXTRA_NOME = "nome"
        private const val LOTE_DE_RODADAS = 2000L
        private const val INTERVALO_MS = 33L
    }
}
