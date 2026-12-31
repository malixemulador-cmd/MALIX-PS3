package com.malix.ps3

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.activity.ComponentActivity

/**
 * Tela de jogo: roda o núcleo em uma thread de fundo e mostra o quadro da GPU.
 *
 * Toda chamada ao núcleo acontece na thread de fundo. A entrada dos controlos físicos e
 * virtuais chega na thread de UI e é guardada em campos voláteis, lidos a cada lote de rodadas.
 *
 * Os ajustes (resolução, memória, perfil de velocidade, suavização e escala) são lidos ao
 * abrir a tela e mudam só o que o app pede ao núcleo e como exibe o quadro; a lógica do
 * emulador não muda.
 */
class PlayActivity : ComponentActivity() {

    private val principal = Handler(Looper.getMainLooper())
    @Volatile private var rodando = false
    private var thread: Thread? = null

    @Volatile private var botoesTeclas = 0
    @Volatile private var botoesHat = 0
    @Volatile private var botoesToque = 0
    @Volatile private var analogicos = PadInput.empacotar(128, 128, 128, 128)
    @Volatile private var analogicosToque = PadInput.empacotar(128, 128, 128, 128)
    @Volatile private var analogicosToqueAtivos = false

    private lateinit var imagem: ImageView
    private var zonaMorta = 0.1f
    private var mapaTeclas: Map<Int, Int> = emptyMap()
    private var invertidos = BooleanArray(4)
    private var mostrarFps = false
    private var suavizar = true
    private var largura = MalixNative.WIDTH
    private var altura = MalixNative.HEIGHT
    private var memoriaBytes = 256L * 1024L * 1024L
    private var perfil = Ajustes.PERFIS.first { it.id == Ajustes.ID_EQUILIBRADO }
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val ajustes = Ajustes(this)
        val resolucao = ajustes.resolucaoAtual
        zonaMorta = ajustes.zonaMorta / 100f
        mostrarFps = ajustes.mostrarFps
        mapaTeclas = ajustes.mapaTeclas()
        invertidos = booleanArrayOf(
            ajustes.inverter("esq_x"),
            ajustes.inverter("esq_y"),
            ajustes.inverter("dir_x"),
            ajustes.inverter("dir_y"),
        )
        suavizar = ajustes.suavizar
        largura = resolucao.largura
        altura = resolucao.altura
        memoriaBytes = ajustes.memoriaMb.toLong() * 1024L * 1024L
        perfil = ajustes.perfilEfetivo()

        imagem = ImageView(this).apply {
            scaleType = if (ajustes.preencherTela) ImageView.ScaleType.CENTER_CROP else ImageView.ScaleType.FIT_CENTER
            setBackgroundColor(Color.BLACK)
        }
        // Sobreposições no estilo Steam Deck: pílula grafite translúcida de cantos arredondados.
        status = TextView(this).apply {
            setTextColor(Color.rgb(240, 242, 245))
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 28f
                setColor(Color.argb(215, 26, 31, 37))
            }
            setPadding(32, 16, 32, 16)
            text = "Carregando…"
        }
        val sair = Button(this).apply {
            text = "Sair"
            textSize = 14f
            setTextColor(Color.rgb(240, 242, 245))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 28f
                setColor(Color.argb(215, 42, 46, 51))
            }
            setPadding(40, 14, 40, 14)
            setOnClickListener { finish() }
        }

        val raiz = FrameLayout(this).apply {
            addView(imagem, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            if (ajustes.controlesVirtuaisAtivos) {
                addView(
                    TouchPadView(this@PlayActivity).apply {
                        opacidade = ajustes.opacidadeControles
                        zonaMorta = ajustes.zonaMorta / 100f
                        inverterEixos = invertidos.copyOf()
                        definirControles(ajustes.layoutControlesToque())
                        onInputChanged = { botoes, eixos, eixosAtivos ->
                            botoesToque = botoes
                            analogicosToque = eixos
                            analogicosToqueAtivos = eixosAtivos
                        }
                    },
                    FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT),
                )
            }
            addView(status, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.START).apply { setMargins(28, 28, 28, 28) })
            addView(sair, FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply { setMargins(28, 28, 28, 28) })
        }
        setContentView(raiz)

        val uri = intent.getStringExtra(EXTRA_URI)?.let(Uri::parse)
        val nome = intent.getStringExtra(EXTRA_NOME) ?: "jogo"
        when {
            !MalixNative.disponivel -> status.text = "Este aparelho não tem o núcleo (requer 64 bits)."
            uri == null -> status.text = "Nenhum jogo selecionado."
            else -> iniciar(uri, nome)
        }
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

            val handle = MalixNative.create(largura, altura, memoriaBytes)
            if (handle == 0L) {
                mostrar("Falha ao criar a máquina ($largura×$altura, ${memoriaBytes / (1024 * 1024)} MB).")
                return@Thread
            }
            try {
                val carga = MalixNative.loadElf(handle, bytes)
                if (carga != MalixNative.OK) {
                    mostrar("$nome: arquivo não suportado (código $carga).")
                    return@Thread
                }
                val pixels = IntArray(largura * altura)
                val lote = perfil.lote
                val pausa = perfil.intervaloMs
                val extremo = perfil.extremo
                var quadros = 0
                var fps = 0
                var janela = System.nanoTime()
                var ultimoStatus = 0L
                while (rodando) {
                    val botoesCombinados = botoesTeclas or botoesHat or botoesToque
                    val eixosAtuais = if (analogicosToqueAtivos) analogicosToque else analogicos
                    MalixNative.setPad(handle, botoesCombinados, eixosAtuais)
                    val code = MalixNative.run(handle, lote)
                    if (code != MalixNative.OK) {
                        mostrar("$nome parou: ${descreverErro(code)}.")
                        break
                    }
                    val copiados = MalixNative.frame(handle, pixels)
                    if (copiados > 0) {
                        val bitmap = Bitmap.createBitmap(largura, altura, Bitmap.Config.ARGB_8888)
                        bitmap.setPixels(pixels, 0, largura, 0, 0, largura, altura)
                        val filtro = suavizar
                        principal.post {
                            if (rodando) {
                                imagem.setImageBitmap(bitmap)
                                (imagem.drawable as? BitmapDrawable)?.setFilterBitmap(filtro)
                            }
                        }
                        quadros++
                    }
                    val agora = System.nanoTime()
                    if (agora - janela >= 1_000_000_000L) {
                        fps = quadros
                        quadros = 0
                        janela = agora
                    }
                    // Na otimização extrema o texto de estado é refeito só duas vezes por segundo.
                    if (ultimoStatus == 0L || !extremo || agora - ultimoStatus >= 500_000_000L) {
                        ultimoStatus = agora
                        val rodadas = MalixNative.stat(handle, 0)
                        val linha = buildString {
                            append(nome)
                            if (extremo) append(" · EXTREMO")
                            if (mostrarFps) append(" · ").append(fps).append(" fps")
                            append(" · rodadas: ").append(rodadas)
                        }
                        principal.post { if (rodando) status.text = linha }
                    }
                    if (pausa > 0L) Thread.sleep(pausa)
                }
            } finally {
                MalixNative.destroy(handle)
            }
        }.apply { start() }
    }

    /** Teclas e botões do controle: guardam o estado para a thread de fundo. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val bit = PadInput.bitDoBotao(event.keyCode, mapaTeclas)
        if (bit == 0) return super.dispatchKeyEvent(event)
        when (event.action) {
            KeyEvent.ACTION_DOWN -> botoesTeclas = botoesTeclas or bit
            KeyEvent.ACTION_UP -> botoesTeclas = botoesTeclas and bit.inv()
        }
        return true
    }

    /** Analógicos e cruz digital de um controle. */
    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        val controle = (event.source and InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK
        if (!controle) return super.dispatchGenericMotionEvent(event)
        fun eixo(id: Int, indice: Int): Int {
            val v = PadInput.eixoParaByte(event.getAxisValue(id), zonaMorta)
            return if (invertidos[indice]) PadInput.inverterEixo(v) else v
        }
        analogicos = PadInput.empacotar(
            eixo(MotionEvent.AXIS_X, 0),
            eixo(MotionEvent.AXIS_Y, 1),
            eixo(MotionEvent.AXIS_Z, 2),
            eixo(MotionEvent.AXIS_RZ, 3),
        )
        botoesHat = PadInput.botoesDoHat(
            event.getAxisValue(MotionEvent.AXIS_HAT_X),
            event.getAxisValue(MotionEvent.AXIS_HAT_Y),
        )
        return true
    }

    private fun mostrar(texto: String) {
        principal.post { status.text = texto }
    }

    private fun descreverErro(code: Int): String = when (code) {
        MalixNative.PPU_ERROR -> "instrução não suportada pela PPU"
        MalixNative.SPU_ERROR -> "instrução não suportada pelo SPU"
        MalixNative.GPU_FIFO_ERROR -> "comando inválido para a GPU"
        MalixNative.MEMORY_FAULT -> "acesso à memória fora dos limites"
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
    }
}
