package com.malix.ps3

import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/**
 * Tela mínima: escolher um ELF64 PPC64, criar a máquina, executar rodadas e ver os contadores.
 */
class MainActivity : ComponentActivity() {

    private var handle: Long = 0L
    private var arquivoCarregado: String? = null
    private lateinit var status: TextView

    /** Abre o seletor do sistema e recebe o endereço do arquivo escolhido. */
    private val escolherArquivo = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) carregar(uri)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        status = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.START
            setTextColor(0xFFF0F2F5.toInt())
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 24f
                setColor(android.graphics.Color.argb(255, 26, 31, 37))
            }
            setPadding(32, 24, 32, 24)
            text = "Nenhum arquivo carregado."
        }

        val escolher = Button(this).apply {
            text = "Escolher arquivo ELF"
            textSize = 15f
            setTextColor(android.graphics.Color.rgb(240, 242, 245))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 40f
                setColor(android.graphics.Color.rgb(42, 46, 51))
            }
            setPadding(40, 24, 40, 24)
            setOnClickListener {
                if (!MalixNative.disponivel) {
                    status.text = "Núcleo indisponível neste aparelho (requer 64 bits)."
                    return@setOnClickListener
                }
                escolherArquivo.launch(arrayOf("*/*"))
            }
        }

        val executar = Button(this).apply {
            text = "Executar 1000 rodadas"
            textSize = 15f
            setTextColor(android.graphics.Color.rgb(240, 242, 245))
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            background = android.graphics.drawable.GradientDrawable().apply {
                cornerRadius = 40f
                setColor(android.graphics.Color.rgb(26, 159, 255))
            }
            setPadding(40, 24, 40, 24)
            setOnClickListener {
                if (!MalixNative.disponivel) {
                    status.text = "Núcleo indisponível neste aparelho (requer 64 bits)."
                    return@setOnClickListener
                }
                if (handle == 0L) {
                    status.text = "Carregue um arquivo primeiro."
                    return@setOnClickListener
                }
                val code = MalixNative.run(handle, 1000L)
                status.text = if (code == MalixNative.OK) {
                    "Arquivo: $arquivoCarregado\n" + resumo()
                } else {
                    "Erro na execução: ${descreverErro(code)}"
                }
            }
        }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(android.graphics.Color.rgb(13, 17, 23))
            setPadding(48, 48, 48, 48)
            addView(escolher)
            addView(executar)
            addView(status)
        })
    }

    /** Lê o arquivo escolhido, cria uma máquina nova e carrega o ELF nela. */
    private fun carregar(uri: Uri) {
        val bytes = try {
            contentResolver.openInputStream(uri)?.use { it.readBytes() }
        } catch (e: Exception) {
            null
        }
        if (bytes == null) {
            status.text = "Não foi possível ler o arquivo."
            return
        }

        if (handle != 0L) MalixNative.destroy(handle)
        handle = MalixNative.create(1280, 720, 256L * 1024 * 1024)
        if (handle == 0L) {
            status.text = "Falha ao criar a máquina."
            return
        }

        val code = MalixNative.loadElf(handle, bytes)
        if (code != MalixNative.OK) {
            MalixNative.destroy(handle)
            handle = 0L
            status.text = "ELF inválido ou incompatível: ${descreverErro(code)}"
            return
        }

        arquivoCarregado = uri.lastPathSegment ?: "arquivo"
        status.text = "Carregado: $arquivoCarregado (${bytes.size} bytes)."
    }

    private fun descreverErro(code: Int): String = when (code) {
        MalixNative.NULL_POINTER -> "ponteiro nulo"
        MalixNative.LOAD_ERROR -> "erro ao carregar o ELF"
        MalixNative.PPU_ERROR -> "instrução não suportada pela PPU"
        MalixNative.SPU_ERROR -> "instrução não suportada pelo SPU"
        MalixNative.GPU_FIFO_ERROR -> "comando inválido para a GPU"
        MalixNative.MEMORY_FAULT -> "acesso à memória fora dos limites"
        MalixNative.PANIC -> "erro interno"
        else -> "código $code"
    }

    private fun resumo(): String = buildString {
        appendLine("Rodadas: ${MalixNative.stat(handle, 0)}")
        appendLine("Passos PPU: ${MalixNative.stat(handle, 1)}")
        appendLine("Comandos GPU: ${MalixNative.stat(handle, 4)}")
        appendLine("Quadros: ${MalixNative.stat(handle, 8)}")
        append("Tempo GPU (ns): ${MalixNative.stat(handle, 7)}")
    }

    override fun onDestroy() {
        if (handle != 0L) MalixNative.destroy(handle)
        handle = 0L
        super.onDestroy()
    }
}
