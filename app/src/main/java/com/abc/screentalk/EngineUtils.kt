package com.abc.screentalk

import android.speech.tts.TextToSpeech

// Tumutulong pumili ng default na TTS engine na hindi Google,
// para iba ang boses ng ABC ScreenTalk kumpara sa TalkBack
object EngineUtils {

    fun pickDefault(engines: List<TextToSpeech.EngineInfo>): TextToSpeech.EngineInfo? {
        if (engines.isEmpty()) return null

        // Hanapin muna ang unang engine na hindi mula sa Google
        val nonGoogle = engines.firstOrNull { !it.name.contains("google", ignoreCase = true) }
        return nonGoogle ?: engines.first()
    }
}
