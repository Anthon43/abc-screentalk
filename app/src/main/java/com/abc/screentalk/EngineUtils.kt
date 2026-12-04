package com.abc.screentalk

import android.content.Intent
import android.content.pm.PackageManager
import android.speech.tts.TextToSpeech

// Pampublikong paraan para hanapin ang mga naka-install na TTS engine sa phone,
// sa halip na gumamit ng panloob na klase ng Android na hindi dapat gamitin ng mga app
object EngineUtils {

    data class EngineEntry(val packageName: String, val label: String)

    fun listEngines(pm: PackageManager): List<EngineEntry> {
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        val resolveInfos = pm.queryIntentServices(intent, PackageManager.GET_META_DATA)
        return resolveInfos.mapNotNull { ri ->
            val pkg = ri.serviceInfo?.packageName ?: return@mapNotNull null
            val label = ri.loadLabel(pm)?.toString() ?: pkg
            EngineEntry(pkg, label)
        }.distinctBy { it.packageName }
    }

    // Hanapin ang unang engine na hindi mula sa Google
    fun pickDefault(engines: List<EngineEntry>): EngineEntry? {
        if (engines.isEmpty()) return null
        val nonGoogle = engines.firstOrNull { !it.packageName.contains("google", ignoreCase = true) }
        return nonGoogle ?: engines.first()
    }
}
