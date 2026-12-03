package com.abc.screentalk

import android.accessibilityservice.AccessibilityGestureEvent
import android.accessibilityservice.AccessibilityService
import android.speech.tts.TextToSpeech
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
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

    // ---------------------------------------------------------------
    // Mga pangyayari mula sa sistema
    // ---------------------------------------------------------------

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !ttsReady) return

        when (event.eventType) {
            // Kapag nalipat ang focus sa isang elemento, basahin ito
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> {
                val node = event.source
                if (node != null) speak(describeNode(node), true)
            }

            // Kapag hinawakan o ginalaw ng daliri ang screen (touch exploration)
            AccessibilityEvent.TYPE_VIEW_HOVER_ENTER -> {
                val node = event.source
                if (node != null) focusUnder(node)
            }

            // Bagong screen o bagong window
            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                speak(describeEvent(event), true)
            }

            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                speak(describeEvent(event), false)
            }

            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                speak(typedText(event), true)
            }
        }
    }

    // ---------------------------------------------------------------
    // Mga galaw (swipe)
    // ---------------------------------------------------------------

    override fun onGesture(gestureEvent: AccessibilityGestureEvent): Boolean {
        return handleGesture(gestureEvent.gestureId)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onGesture(gestureId: Int): Boolean {
        return handleGesture(gestureId)
    }

    private fun handleGesture(gestureId: Int): Boolean {
        return when (gestureId) {
            // Swipe pakanan: susunod na elemento
            AccessibilityService.GESTURE_SWIPE_RIGHT -> move(true)

            // Swipe pakaliwa: nakaraang elemento
            AccessibilityService.GESTURE_SWIPE_LEFT -> move(false)

            // Swipe pataas, tapos pakaliwa: Back
            AccessibilityService.GESTURE_SWIPE_UP_AND_LEFT -> {
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                true
            }

            // Swipe pababa, tapos pakaliwa: Home
            AccessibilityService.GESTURE_SWIPE_DOWN_AND_LEFT -> {
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                true
            }

            else -> false
        }
    }

    // Lumipat sa susunod o nakaraang elemento
    private fun move(forward: Boolean): Boolean {
        val root = rootInActiveWindow
        if (root == null) {
            speak("Nothing on screen", true)
            return true
        }

        val items = ArrayList<AccessibilityNodeInfo>()
        collect(root, items, false)
        if (items.isEmpty()) {
            speak("No items", true)
            return true
        }

        // Hanapin kung nasaang elemento ang focus ngayon
        var index = -1
        val current = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)
        if (current != null) {
            var n: AccessibilityNodeInfo? = current
            while (n != null && index == -1) {
                index = items.indexOf(n)
                n = n.parent
            }
        }

        val next = if (forward) {
            index + 1
        } else if (index == -1) {
            items.size - 1
        } else {
            index - 1
        }

        // Nasa dulo na: subukang mag-scroll
        if (next < 0 || next >= items.size) {
            val scrolled = scrollFrom(current ?: items[0], forward)
            speak(
                if (scrolled) "Scrolling"
                else if (forward) "End of screen"
                else "Start of screen",
                true
            )
            return true
        }

        items[next].performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        return true
    }

    private fun scrollFrom(start: AccessibilityNodeInfo, forward: Boolean): Boolean {
        var n: AccessibilityNodeInfo? = start
        while (n != null) {
            if (n.isScrollable) {
                val action = if (forward) {
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD
                } else {
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
                }
                return n.performAction(action)
            }
            n = n.parent
        }
        return false
    }

    // ---------------------------------------------------------------
    // Paghahanap ng mga elemento sa screen
    // ---------------------------------------------------------------

    // Kinokolekta ang mga elementong puwedeng i-focus, ayon sa pagkakasunod sa screen
    private fun collect(
        node: AccessibilityNodeInfo,
        out: MutableList<AccessibilityNodeInfo>,
        insideActionable: Boolean
    ) {
        if (!node.isVisibleToUser) return

        val actionable = node.isClickable || node.isCheckable || node.isEditable

        if (!insideActionable) {
            if (actionable || hasLabel(node)) {
                out.add(node)
            }
        }

        val childInside = insideActionable || actionable
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            collect(child, out, childInside)
        }
    }

    // Hanapin ang elementong dapat i-focus kapag hinawakan ang isang bahagi ng screen
    private fun findTarget(start: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var n: AccessibilityNodeInfo? = start
        var depth = 0
        while (n != null && depth < 6) {
            if (n.isClickable || n.isCheckable || n.isEditable) return n
            n = n.parent
            depth++
        }
        return if (hasLabel(start)) start else null
    }

    private fun focusUnder(start: AccessibilityNodeInfo) {
        val target = findTarget(start) ?: return
        if (!target.isAccessibilityFocused) {
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        }
    }

    private fun hasLabel(node: AccessibilityNodeInfo): Boolean {
        return !node.text.isNullOrBlank() || !node.contentDescription.isNullOrBlank()
    }

    // ---------------------------------------------------------------
    // Ang sasabihin
    // ---------------------------------------------------------------

    // Pangalan ng elemento: sariling teksto, o teksto ng mga laman nito
    private fun labelOf(node: AccessibilityNodeInfo, depth: Int): String {
        val t = node.text
        if (!t.isNullOrBlank()) return t.toString()
        val d = node.contentDescription
        if (!d.isNullOrBlank()) return d.toString()
        if (depth >= 4) return ""

        val parts = mutableListOf<String>()
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val s = labelOf(child, depth + 1)
            if (s.isNotBlank()) parts.add(s)
        }
        return parts.joinToString(", ")
    }

    // Pangalan + uri + estado ng elemento
    private fun describeNode(node: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()

        val label = if (node.isPassword) {
            node.hintText?.toString() ?: ""
        } else {
            labelOf(node, 0)
        }
        if (label.isNotBlank()) {
            parts.add(label)
        } else if (!node.isEditable) {
            parts.add("unlabeled")
        }

        val cls = node.className?.toString() ?: ""
        val role = when {
            node.isPassword -> "password edit box"
            node.isEditable -> "edit box"
            cls.contains("Switch") -> "switch"
            cls.contains("CheckBox") -> "check box"
            cls.contains("RadioButton") -> "radio button"
            cls.contains("Button") -> "button"
            cls.contains("ImageView") -> "image"
            cls.contains("SeekBar") -> "slider"
            cls.contains("Spinner") -> "drop down"
            else -> ""
        }
        if (role.isNotEmpty()) parts.add(role)

        if (node.isCheckable) {
            parts.add(if (node.isChecked) "checked" else "not checked")
        }
        if (!node.isEnabled) parts.add("disabled")
        if (node.isSelected) parts.add("selected")

        return parts.joinToString(", ")
    }

    // Para sa pamagat ng bagong screen at mga notification
    private fun describeEvent(event: AccessibilityEvent): String {
        val parts = mutableListOf<String>()

        event.text?.forEach { t ->
            if (!t.isNullOrBlank()) parts.add(t.toString())
        }

        if (parts.isEmpty()) {
            val desc = event.contentDescription
            if (!desc.isNullOrBlank()) parts.add(desc.toString())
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

        val now = System.currentTimeMillis()
        if (text == lastText && now - lastTime < 200) return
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
