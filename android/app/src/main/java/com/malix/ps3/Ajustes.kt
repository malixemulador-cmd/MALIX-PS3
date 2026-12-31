package com.malix.ps3

import android.content.Context

/** Preferências do usuário, guardadas no aparelho. */
class Ajustes(context: Context) {

    private val prefs = context.getSharedPreferences("ajustes", Context.MODE_PRIVATE)

    // ---- Controles --------------------------------------------------------

    /** Zona morta dos analógicos, em porcentagem do curso (5, 10 ou 20). */
    var zonaMorta: Int
        get() = prefs.getInt("zona_morta", 10)
        set(valor) = prefs.edit().putInt("zona_morta", valor).apply()

    /** Mostra os quadros por segundo sobre a imagem do jogo. */
    var mostrarFps: Boolean
        get() = prefs.getBoolean("mostrar_fps", false)
        set(valor) = prefs.edit().putBoolean("mostrar_fps", valor).apply()

    /** URIs dos jogos marcados como favoritos. */
    fun favoritos(): Set<String> = prefs.getStringSet("favoritos", emptySet())?.toSet() ?: emptySet()

    /** Alterna o favorito de um jogo e devolve se ele ficou marcado. */
    fun alternarFavorito(uri: String): Boolean {
        val atuais = favoritos().toMutableSet()
        val marcado = if (uri in atuais) {
            atuais.remove(uri)
            false
        } else {
            atuais.add(uri)
            true
        }
        prefs.edit().putStringSet("favoritos", atuais).apply()
        return marcado
    }

    /** Tecla Android ligada a um botão do PS3 (keycode), ou o padrão se nunca foi mudada. */
    fun teclaDoBotao(bit: Int, padrao: Int): Int = prefs.getInt("tecla_$bit", padrao)

    /** Mapa completo (bit -> keycode) usado pela tela de jogo. */
    fun mapaTeclas(): Map<Int, Int> = PadInput.BOTOES.associate { it.bit to teclaDoBotao(it.bit, it.padrao) }

    fun definirTecla(bit: Int, keyCode: Int) = prefs.edit().putInt("tecla_$bit", keyCode).apply()

    /** Controlos virtuais desenhados sobre a imagem do jogo. */
    var controlesVirtuaisAtivos: Boolean
        get() = prefs.getBoolean("controles_virtuais_ativos", true)
        set(valor) = prefs.edit().putBoolean("controles_virtuais_ativos", valor).apply()

    /** Opacidade dos controlos virtuais, em percentagem. */
    var opacidadeControles: Int
        get() = prefs.getInt("opacidade_controles", 76).coerceIn(20, 100)
        set(valor) = prefs.edit().putInt("opacidade_controles", valor.coerceIn(20, 100)).apply()

    /** Disposição guardada em coordenadas relativas, para acompanhar mudanças de ecrã. */
    fun layoutControlesToque(): List<ControleToque> = LayoutPadraoToque.controles.map { padrao ->
        padrao.copy(
            x = prefs.getFloat("toque_${padrao.id}_x", padrao.x).coerceIn(0.035f, 0.965f),
            y = prefs.getFloat("toque_${padrao.id}_y", padrao.y).coerceIn(0.07f, 0.94f),
            escala = prefs.getFloat("toque_${padrao.id}_escala", padrao.escala).coerceIn(0.65f, 1.65f),
        )
    }

    fun salvarLayoutControlesToque(controles: List<ControleToque>) {
        val editor = prefs.edit()
        controles.forEach { item ->
            editor.putFloat("toque_${item.id}_x", item.x.coerceIn(0.035f, 0.965f))
            editor.putFloat("toque_${item.id}_y", item.y.coerceIn(0.07f, 0.94f))
            editor.putFloat("toque_${item.id}_escala", item.escala.coerceIn(0.65f, 1.65f))
        }
        editor.apply()
    }

    /** Inversão de um eixo: esq_x, esq_y, dir_x ou dir_y. */
    fun inverter(eixo: String): Boolean = prefs.getBoolean("inv_$eixo", false)

    fun definirInverter(eixo: String, valor: Boolean) = prefs.edit().putBoolean("inv_$eixo", valor).apply()

    /** Volta o comando físico e virtual, as inversões e a zona morta ao padrão. */
    fun restaurarControles() {
        val editor = prefs.edit()
        PadInput.BOTOES.forEach { editor.remove("tecla_${it.bit}") }
        listOf("esq_x", "esq_y", "dir_x", "dir_y").forEach { editor.remove("inv_$it") }
        LayoutPadraoToque.controles.forEach { item ->
            editor.remove("toque_${item.id}_x")
            editor.remove("toque_${item.id}_y")
            editor.remove("toque_${item.id}_escala")
        }
        editor.remove("zona_morta")
            .remove("opacidade_controles")
            .putBoolean("controles_virtuais_ativos", true)
            .apply()
    }

    // ---- Gráficos e vídeo -------------------------------------------------

    /** Resolução do quadro da GPU, uma das [RESOLUCOES]. Vale ao abrir um jogo. */
    var resolucao: String
        get() = prefs.getString("resolucao", RESOLUCAO_PADRAO) ?: RESOLUCAO_PADRAO
        set(valor) = prefs.edit().putString("resolucao", valor).apply()

    /** Resolução escolhida agora, com largura e altura em pixels. */
    val resolucaoAtual: Resolucao
        get() = RESOLUCOES.firstOrNull { it.rotulo == resolucao }
            ?: RESOLUCOES.first { it.rotulo == RESOLUCAO_PADRAO }

    /** Suavização bilinear ao ampliar o quadro (desligada deixa os pixels nítidos). */
    var suavizar: Boolean
        get() = prefs.getBoolean("suavizar", true)
        set(valor) = prefs.edit().putBoolean("suavizar", valor).apply()

    /** Preenche a tela cortando as bordas do quadro (desligado ajusta sem cortar). */
    var preencherTela: Boolean
        get() = prefs.getBoolean("preencher_tela", false)
        set(valor) = prefs.edit().putBoolean("preencher_tela", valor).apply()

    // ---- Áudio ------------------------------------------------------------

    /** Volume da saída de áudio, de 0 a 100. */
    var volume: Int
        get() = prefs.getInt("volume", 80).coerceIn(0, 100)
        set(valor) = prefs.edit().putInt("volume", valor.coerceIn(0, 100)).apply()

    /** Silencia a saída sem perder o volume guardado. */
    var mudo: Boolean
        get() = prefs.getBoolean("mudo", false)
        set(valor) = prefs.edit().putBoolean("mudo", valor).apply()

    /** Estéreo (true) ou mono (false). */
    var estereo: Boolean
        get() = prefs.getBoolean("estereo", true)
        set(valor) = prefs.edit().putBoolean("estereo", valor).apply()

    /** Tamanho do buffer de áudio, em milissegundos (32, 64 ou 128). */
    var bufferAudioMs: Int
        get() = prefs.getInt("buffer_audio_ms", 64)
        set(valor) = prefs.edit().putInt("buffer_audio_ms", valor).apply()

    // ---- Desempenho -------------------------------------------------------

    /** Perfil de velocidade escolhido (um dos [PERFIS]) ou "personalizado". */
    var perfil: String
        get() = prefs.getString("perfil", ID_EQUILIBRADO) ?: ID_EQUILIBRADO
        set(valor) = prefs.edit().putString("perfil", valor).apply()

    /** Rodadas executadas por lote no laço de jogo. */
    var loteRodadas: Long
        get() = prefs.getLong("lote_rodadas", LOTE_PADRAO).coerceIn(500L, LOTE_EXTREMO)
        set(valor) = prefs.edit().putLong("lote_rodadas", valor.coerceIn(500L, LOTE_EXTREMO)).apply()

    /** Pausa entre lotes, em milissegundos (0 = sem pausa). */
    var intervaloMs: Long
        get() = prefs.getLong("intervalo_ms", INTERVALO_PADRAO).coerceIn(0L, 100L)
        set(valor) = prefs.edit().putLong("intervalo_ms", valor.coerceIn(0L, 100L)).apply()

    /** RAM da máquina virtual, em megabytes (128, 256 ou 512). Vale ao abrir um jogo. */
    var memoriaMb: Int
        get() = prefs.getInt("memoria_mb", 256)
        set(valor) = prefs.edit().putInt("memoria_mb", valor).apply()

    /** Otimização extrema: lote máximo, nenhuma pausa e menos trabalho extra por quadro. */
    val otimizacaoExtrema: Boolean
        get() = prefs.getBoolean("otimizacao_extrema", false)

    /** Liga ou desliga a otimização extrema, guardando o perfil anterior para voltar depois. */
    fun definirOtimizacaoExtrema(ligada: Boolean) {
        if (ligada == otimizacaoExtrema) return
        if (ligada) {
            prefs.edit()
                .putString("perfil_anterior", perfil)
                .putString("perfil", ID_EXTREMO)
                .putLong("lote_rodadas", LOTE_EXTREMO)
                .putLong("intervalo_ms", 0L)
                .putBoolean("otimizacao_extrema", true)
                .apply()
        } else {
            val anterior = PERFIS.firstOrNull { it.id == prefs.getString("perfil_anterior", null) } ?: PERFIS.first()
            prefs.edit()
                .putBoolean("otimizacao_extrema", false)
                .putString("perfil", anterior.id)
                .putLong("lote_rodadas", anterior.lote)
                .putLong("intervalo_ms", anterior.intervaloMs)
                .apply()
        }
    }

    /** Aplica um perfil de velocidade: lote e pausa do preset, e desliga a otimização extrema. */
    fun aplicarPerfil(id: String) {
        val p = PERFIS.firstOrNull { it.id == id } ?: return
        prefs.edit()
            .putBoolean("otimizacao_extrema", false)
            .putString("perfil", p.id)
            .putLong("lote_rodadas", p.lote)
            .putLong("intervalo_ms", p.intervaloMs)
            .apply()
    }

    /** Marca que o lote ou a pausa foram ajustados à mão: o perfil vira "personalizado". */
    fun ajusteManual() {
        prefs.edit().putBoolean("otimizacao_extrema", false).putString("perfil", ID_PERSONALIZADO).apply()
    }

    /** Volta o desempenho ao padrão: perfil equilibrado, 256 MB e sem otimização extrema. */
    fun restaurarDesempenho() {
        val p = PERFIS.first { it.id == ID_EQUILIBRADO }
        prefs.edit()
            .putBoolean("otimizacao_extrema", false)
            .remove("perfil_anterior")
            .putString("perfil", p.id)
            .putLong("lote_rodadas", p.lote)
            .putLong("intervalo_ms", p.intervaloMs)
            .putInt("memoria_mb", 256)
            .apply()
    }

    /** Perfil que o laço de jogo deve usar agora, já com a otimização extrema aplicada. */
    fun perfilEfetivo(): PerfilVelocidade {
        if (otimizacaoExtrema) {
            val extremo = PERFIS.first { it.id == ID_EXTREMO }
            return extremo.copy(
                rotulo = "Extremo",
                descricao = "Otimização extrema: lote máximo e nenhuma pausa",
                lote = loteRodadas,
                intervaloMs = intervaloMs,
                extremo = true,
            )
        }
        val preset = PERFIS.firstOrNull { it.id == perfil }
        if (preset != null && preset.lote == loteRodadas && preset.intervaloMs == intervaloMs) return preset
        return PerfilVelocidade(
            ID_PERSONALIZADO,
            "Personalizado",
            "Ajuste manual de lote e pausa",
            loteRodadas,
            intervaloMs,
            false,
        )
    }

    /** Uma resolução de quadro: texto exibido e tamanho em pixels. */
    data class Resolucao(val rotulo: String, val largura: Int, val altura: Int)

    /** Um perfil de velocidade: o que aparece na tela e o par lote/pausa que ele grava. */
    data class PerfilVelocidade(
        val id: String,
        val rotulo: String,
        val descricao: String,
        val lote: Long,
        val intervaloMs: Long,
        val extremo: Boolean,
    )

    companion object {
        const val RESOLUCAO_PADRAO = "1280×720"
        const val ID_EQUILIBRADO = "equilibrado"
        const val ID_EXTREMO = "extremo"
        const val ID_PERSONALIZADO = "personalizado"
        const val LOTE_PADRAO = 2000L
        const val INTERVALO_PADRAO = 33L
        const val LOTE_EXTREMO = 16000L

        /** Resoluções oferecidas, da menor (mais rápida) para a maior (mais nítida). */
        val RESOLUCOES: List<Resolucao> = listOf(
            Resolucao("480×272", 480, 272),
            Resolucao("640×480", 640, 480),
            Resolucao("854×480", 854, 480),
            Resolucao("1280×720", 1280, 720),
            Resolucao("1920×1080", 1920, 1080),
        )

        /** Perfis de velocidade, do mais econômico ao mais rápido. */
        val PERFIS: List<PerfilVelocidade> = listOf(
            PerfilVelocidade("economico", "Econômico", "Poupa bateria e aquece menos", 1000L, 50L, false),
            PerfilVelocidade(ID_EQUILIBRADO, "Equilibrado", "Ritmo padrão, perto de 30 fps", LOTE_PADRAO, INTERVALO_PADRAO, false),
            PerfilVelocidade("rapido", "Rápido", "Lotes maiores e pausa curta", 4000L, 8L, false),
            PerfilVelocidade("extremo", "Extremo", "Sem pausa entre lotes", 8000L, 0L, false),
        )
    }
}
