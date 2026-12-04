package com.abc.screentalk

import android.accessibilityservice.AccessibilityGestureEvent
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class ScreenTalkService : AccessibilityService(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var lastText = ""
    private var lastTime = 0L
    private val wordBuffer = StringBuilder()

    private lateinit var prefs: android.content.SharedPreferences
    private val timeHandler = Handler(Looper.getMainLooper())
    private var timeRunnable: Runnable? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        prefs = getSharedPreferences("abc_screentalk_settings", Context.MODE_PRIVATE)

        applyTouchExplorationSetting()

        var engineName = prefs.getString("engine", null)
        if (engineName == null) {
            val available = EngineUtils.listEngines(packageManager)
            engineName = EngineUtils.pickDefault(available)?.packageName
        }

        tts = if (engineName != null) TextToSpeech(this, this, engineName) else TextToSpeech(this, this)

        startTimeAnnouncementLoop()
    }

    private fun applyTouchExplorationSetting() {
        val enabled = prefs.getBoolean("touch_exploration", true)
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.flags = if (enabled) {
            info.flags or AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE
        } else {
            info.flags and AccessibilityServiceInfo.FLAG_REQUEST_TOUCH_EXPLORATION_MODE.inv()
        }
        serviceInfo = info
    }

    // ---------------------------------------------------------------
    // Pagsasabi ng oras sa regular na interval
    // ---------------------------------------------------------------

    private fun startTimeAnnouncementLoop() {
        timeRunnable?.let { timeHandler.removeCallbacks(it) }

        val runnable = object : Runnable {
            override fun run() {
                val enabled = prefs.getBoolean("time_announce_enabled", false)
                val intervalMinutes = prefs.getInt("time_announce_interval", 30)
                val intervalMs = intervalMinutes * 60 * 1000L

                if (enabled && ttsReady) {
                    val now = Calendar.getInstance().time
                    val formatted = SimpleDateFormat("h:mm a", Locale.getDefault()).format(now)
                    speak(formatted, false)
                }

                // Muling mag-iskedyul gamit ang kasalukuyang setting, kahit nagbago ito
                timeHandler.postDelayed(this, if (enabled) intervalMs else 60_000L)
            }
        }
        timeRunnable = runnable
        timeHandler.postDelayed(runnable, 60_000L)
    }

    override fun onInit(status: Int) {
        if (status == TextToSpeech.SUCCESS) {
            tts?.setLanguage(Locale.getDefault())
            tts?.setSpeechRate(prefs.getFloat("rate", 1.0f))
            tts?.setPitch(prefs.getFloat("pitch", 1.0f))
            ttsReady = true
            speak("ABC ScreenTalk is on", true)
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !ttsReady) return

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> {
                val node = event.source
                if (node != null) speak(describeNode(node), true)
            }

            AccessibilityEvent.TYPE_VIEW_HOVER_ENTER -> {
                val node = event.source
                if (node != null) focusUnder(node)
            }

            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                speak(describeEvent(event), true)
            }

            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                speak(describeEvent(event), false)
            }

            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                handleTyping(event)
            }
        }
    }

    override fun onGesture(gestureEvent: AccessibilityGestureEvent): Boolean {
        return handleGesture(gestureEvent.gestureId)
    }

    @Suppress("OVERRIDE_DEPRECATION")
    override fun onGesture(gestureId: Int): Boolean {
        return handleGesture(gestureId)
    }

    private fun handleGesture(gestureId: Int): Boolean {
        when (gestureId) {
            AccessibilityService.GESTURE_SWIPE_UP_AND_LEFT -> {
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
                return true
            }
            AccessibilityService.GESTURE_SWIPE_DOWN_AND_LEFT -> {
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME)
                return true
            }
        }

        val prefKey = when (gestureId) {
            AccessibilityService.GESTURE_SWIPE_RIGHT -> "gesture_swipe_right"
            AccessibilityService.GESTURE_SWIPE_LEFT -> "gesture_swipe_left"
            AccessibilityService.GESTURE_SWIPE_UP -> "gesture_swipe_up"
            AccessibilityService.GESTURE_SWIPE_DOWN -> "gesture_swipe_down"
            AccessibilityService.GESTURE_2_FINGER_SWIPE_DOWN -> "gesture_two_finger_down"
            else -> return false
        }

        val defaultAction = when (prefKey) {
            "gesture_swipe_right" -> "next_item"
            "gesture_swipe_left" -> "previous_item"
            "gesture_swipe_up" -> "stop_speech"
            "gesture_swipe_down" -> "read_from_top"
            else -> "notifications"
        }

        val action = prefs.getString(prefKey, defaultAction)
        return performAction(action ?: defaultAction)
    }

    private fun performAction(action: String): Boolean {
        when (action) {
            "next_item" -> move(true)
            "previous_item" -> move(false)
            "stop_speech" -> tts?.stop()
            "read_from_top" -> readFromTop()
            "notifications" -> performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            "none" -> { /* walang gagawin */ }
        }
        return true
    }

    private fun readFromTop() {
        val root = rootInActiveWindow
        if (root == null) {
            speak("Nothing on screen", true)
            return
        }
        val items = ArrayList<AccessibilityNodeInfo>()
        collect(root, items, false)
        if (items.isEmpty()) {
            speak("No items", true)
            return
        }
        val full = items.joinToString(". ") { describeNode(it) }
        speak(full, true)
        items[0].performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
    }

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

    // May label na ba, kasama na ang posibleng magamit na resource id
    private fun hasLabel(node: AccessibilityNodeInfo): Boolean {
        return !node.text.isNullOrBlank() ||
            !node.contentDescription.isNullOrBlank() ||
            resourceNameLabel(node) != null
    }

    // Kinukuha ang "pangalan" ng button mula sa internal na resource id nito
    // Halimbawa: "com.example.app:id/btn_submit" -> "submit"
    private fun resourceNameLabel(node: AccessibilityNodeInfo): String? {
        val id = node.viewIdResourceName ?: return null
        val entry = id.substringAfterLast("/", "")
        if (entry.isBlank()) return null

        val cleaned = entry
            .replace(Regex("(?i)^(btn|button|img|icon|iv|tv|txt)_?"), "")
            .replace("_", " ")
            .trim()

        return if (cleaned.isNotBlank()) cleaned else null
    }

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

    private fun describeNode(node: AccessibilityNodeInfo): String {
        val parts = mutableListOf<String>()

        val label = if (node.isPassword) {
            node.hintText?.toString() ?: ""
        } else {
            val primary = labelOf(node, 0)
            primary.ifBlank { resourceNameLabel(node) ?: "" }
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

    private fun describeEvent(event: AccessibilityEvent): String {
        val parts = mutableListOf<String>()

        event.text.forEach { t ->
            if (!t.isNullOrBlank()) parts.add(t.toString())
        }

        if (parts.isEmpty()) {
            val desc = event.contentDescription
            if (!desc.isNullOrBlank()) parts.add(desc.toString())
        }

        return parts.joinToString(", ")
    }

    private fun handleTyping(event: AccessibilityEvent) {
        if (event.isPassword) {
            speak("star", true)
            return
        }

        val full = event.text.joinToString("")
        val start = event.fromIndex
        val end = start + event.addedCount
        if (event.addedCount !in 1..20 || start < 0 || end > full.length) return

        val added = full.substring(start, end)

        if (added == " " || added == "\n") {
            if (wordBuffer.isNotEmpty()) {
                speak(wordBuffer.toString(), true)
                wordBuffer.clear()
            }
        } else if (event.addedCount == 1) {
            wordBuffer.append(added)
            speak(added, true)
        } else {
            wordBuffer.clear()
            speak(added, true)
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
        timeRunnable?.let { timeHandler.removeCallbacks(it) }
        tts?.stop()
        tts?.shutdown()
        tts = null
        super.onDestroy()
    }
}
