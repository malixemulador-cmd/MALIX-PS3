package com.malix.ps3

import android.os.Bundle
import android.app.Activity
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

/** Tela mínima para criar a máquina, executar rodadas e ver os contadores. */
class MainActivity : Activity() {

    private var handle: Long = 0L
    private lateinit var status: TextView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        status = TextView(this).apply {
            textSize = 16f
            gravity = Gravity.START
            text = "Máquina não criada."
        }

        val criar = Button(this).apply {
            text = "Criar máquina"
            setOnClickListener {
                if (handle != 0L) MalixNative.destroy(handle)
                handle = MalixNative.create(1280, 720, 8L * 1024 * 1024)
                status.text = if (handle == 0L) "Falha ao criar a máquina." else "Máquina criada."
            }
        }

        val executar = Button(this).apply {
            text = "Executar 1000 rodadas"
            setOnClickListener {
                if (handle == 0L) {
                    status.text = "Crie a máquina primeiro."
                    return@setOnClickListener
                }
                val code = MalixNative.run(handle, 1000L)
                status.text = if (code == MalixNative.OK) resumo() else "Erro na execução: código $code"
            }
        }

        setContentView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
            addView(criar)
            addView(executar)
            addView(status)
        })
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
