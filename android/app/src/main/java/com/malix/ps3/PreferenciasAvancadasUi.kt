package com.malix.ps3

import android.content.Context

/**
 * Preferências visuais experimentais da página Avançado.
 * São guardadas apenas na interface: não são enviadas ao núcleo Rust/JNI.
 */
class PreferenciasAvancadasUi(context: Context) {
    private val prefs = context.getSharedPreferences("malix_avancado_ui", Context.MODE_PRIVATE)

    var ppuDecoder: String
        get() = prefs.getString("ppu_decoder", "LLVM (futuro)") ?: "LLVM (futuro)"
        set(value) { prefs.edit().putString("ppu_decoder", value).apply() }

    var spuDecoder: String
        get() = prefs.getString("spu_decoder", "LLVM (futuro)") ?: "LLVM (futuro)"
        set(value) { prefs.edit().putString("spu_decoder", value).apply() }

    var rsxRenderer: String
        get() = prefs.getString("rsx_renderer", "Vulkan (futuro)") ?: "Vulkan (futuro)"
        set(value) { prefs.edit().putString("rsx_renderer", value).apply() }

    var limiteQuadros: String
        get() = prefs.getString("limite_quadros", "30 FPS") ?: "30 FPS"
        set(value) { prefs.edit().putString("limite_quadros", value).apply() }

    var cacheShaders: Boolean
        get() = prefs.getBoolean("cache_shaders", true)
        set(value) { prefs.edit().putBoolean("cache_shaders", value).apply() }

    var diagnosticoDetalhado: Boolean
        get() = prefs.getBoolean("diagnostico_detalhado", false)
        set(value) { prefs.edit().putBoolean("diagnostico_detalhado", value).apply() }
}
