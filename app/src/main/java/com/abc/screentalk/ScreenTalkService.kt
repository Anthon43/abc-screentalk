package com.abc.screentalk

import android.accessibilityservice.AccessibilityService
import android.speech.tts.TextToSpeech
import android.view.accessibility.AccessibilityEvent
import java.util.Locale

class ScreenTalkService : AccessibilityService(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var lastText = ""
    private var lastTime = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        tts = TextToSpeech(this, this)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.setLanguage(Locale.getDefault())
            ttsReady = true
            speak("ABC ScreenTalk is on", true)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !ttsReady) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_FOCUSED,
            AccessibilityEvent.TYPE_VIEW_SELECTED,
            AccessibilityEvent.TYPE_VIEW_CLICKED,
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                speak(describe(event), true)
            }

            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                speak(describe(event), false)
            }

            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                speak(typedText(event), true)
            }
        }
    }

    // Binubuo ang sasabihin: pangalan ng elemento + uri nito + estado
    private fun describe(event: AccessibilityEvent): String {
        val parts = mutableListOf<String>()

        event.text?.forEach { t ->
            if (!t.isNullOrBlank()) parts.add(t.toString())
        }

        if (parts.isEmpty()) {
            val desc = event.contentDescription
            if (!desc.isNullOrBlank()) parts.add(desc.toString())
        }

        if (parts.isEmpty()) {
            val node = event.source
            if (node != null) {
                val t = node.text
                val d = node.contentDescription
                if (!t.isNullOrBlank()) parts.add(t.toString())
                else if (!d.isNullOrBlank()) parts.add(d.toString())
            }
        }

        val cls = event.className?.toString() ?: ""
        val role = when {
            cls.contains("Button") -> "button"
            cls.contains("EditText") -> "edit box"
            cls.contains("Switch") -> "switch"
            cls.contains("CheckBox") -> "check box"
            cls.contains("ImageView") -> "image"
            else -> ""
        }
        if (role.isNotEmpty()) parts.add(role)

        if (role == "switch" || role == "check box") {
            parts.add(if (event.isChecked) "on" else "off")
        }

        return parts.joinToString(", ")
    }

    // Binabasa ang bagong titik na tinype
    private fun typedText(event: AccessibilityEvent): String {
        if (event.isPassword) return "star"
        val full = event.text?.joinToString("") ?: return ""
        val start = event.fromIndex
        val end = start + event.addedCount
        return if (event.addedCount in 1..20 && start >= 0 && end <= full.length) {
            full.substring(start, end)
        } else {
            ""
        }
    }

    private fun speak(text: String, interrupt: Boolean) {
        if (text.isBlank()) return

        // Iwasan ang paulit-ulit na pagbasa ng parehong teksto nang sunod-sunod
        val now = System.currentTimeMillis()
        if (text == lastText && now - lastTime < 500) return
        lastText = text
        lastTime = now

        val mode = if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        tts?.speak(text, mode, null, "abc-screentalk")
    }

    override fun onInterrupt() {
        tts?.stop()
    }

    override fun onDestroy() {
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }
}
