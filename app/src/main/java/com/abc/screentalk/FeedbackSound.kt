package com.abc.screentalk

import android.media.AudioManager
import android.media.ToneGenerator

// Mga generated na tunog para sa feedback, may tatlong napipiling "family":
// Classic, Soft, at Chime. Bawat isa ay may sariling bersyon ng anim na tunog.
object FeedbackSound {

    private var toneGenerator: ToneGenerator? = null
    private var currentVolume = -1

    private fun getGenerator(volume: Int): ToneGenerator? {
        if (toneGenerator == null || currentVolume != volume) {
            try {
                toneGenerator?.release()
                toneGenerator = ToneGenerator(AudioManager.STREAM_ACCESSIBILITY, volume)
                currentVolume = volume
            } catch (e: Exception) {
                return null
            }
        }
        return toneGenerator
    }

    enum class Kind { NEXT, PREVIOUS, STOP, READ_FROM_TOP, NOTIFICATIONS, CLICK, TIME }

    // Bawat kind ay may kaukulang tono at tagal (milliseconds), depende sa scheme
    private fun toneFor(scheme: String, kind: Kind): Pair<Int, Int> {
        return when (scheme) {
            "soft" -> when (kind) {
                Kind.NEXT -> ToneGenerator.TONE_SUP_PIP to 35
                Kind.PREVIOUS -> ToneGenerator.TONE_SUP_PIP to 35
                Kind.STOP -> ToneGenerator.TONE_CDMA_PIP to 60
                Kind.READ_FROM_TOP -> ToneGenerator.TONE_SUP_CONFIRM to 70
                Kind.NOTIFICATIONS -> ToneGenerator.TONE_SUP_CONFIRM to 90
                Kind.CLICK -> ToneGenerator.TONE_SUP_PIP to 25
                Kind.TIME -> ToneGenerator.TONE_SUP_PIP to 45
            }
            "chime" -> when (kind) {
                Kind.NEXT -> ToneGenerator.TONE_CDMA_ALERT_NETWORK_LITE to 90
                Kind.PREVIOUS -> ToneGenerator.TONE_CDMA_ALERT_AUTOREDIAL_LITE to 90
                Kind.STOP -> ToneGenerator.TONE_CDMA_ONE_MIN_BEEP to 90
                Kind.READ_FROM_TOP -> ToneGenerator.TONE_CDMA_DIAL_TONE_LITE to 80
                Kind.NOTIFICATIONS -> ToneGenerator.TONE_CDMA_CONFIRM to 100
                Kind.CLICK -> ToneGenerator.TONE_CDMA_PIP to 40
                Kind.TIME -> ToneGenerator.TONE_CDMA_CONFIRM to 110
            }
            else -> when (kind) { // "classic" (default)
                Kind.NEXT -> ToneGenerator.TONE_PROP_BEEP to 60
                Kind.PREVIOUS -> ToneGenerator.TONE_PROP_BEEP2 to 60
                Kind.STOP -> ToneGenerator.TONE_PROP_NACK to 80
                Kind.READ_FROM_TOP -> ToneGenerator.TONE_PROP_ACK to 80
                Kind.NOTIFICATIONS -> ToneGenerator.TONE_PROP_PROMPT to 100
                Kind.CLICK -> ToneGenerator.TONE_PROP_BEEP to 40
                Kind.TIME -> ToneGenerator.TONE_PROP_ACK to 90
            }
        }
    }

    fun play(kind: Kind, volume: Int = 60, scheme: String = "classic") {
        val gen = getGenerator(volume.coerceIn(0, 100)) ?: return
        val (tone, duration) = toneFor(scheme, kind)
        gen.startTone(tone, duration)
    }
}
