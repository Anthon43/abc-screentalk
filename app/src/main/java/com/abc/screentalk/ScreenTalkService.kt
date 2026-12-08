package com.abc.screentalk

import android.accessibilityservice.AccessibilityGestureEvent
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.content.Context
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.ContactsContract
import android.speech.tts.TextToSpeech
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class ScreenTalkService : AccessibilityService(), TextToSpeech.OnInitListener {

    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var ttsSecondary: TextToSpeech? = null
    private var ttsSecondaryReady = false
    private var lastText = ""
    private var lastTime = 0L
    private val wordBuffer = StringBuilder()

    // Mga salitang karaniwan sa Tagalog, ginagamit para tantiyahin kung
    // Tagalog ang isang pangungusap (para sa "depende sa wika" na paglipat)
    private val tagalogHints = setOf(
        "ang", "ng", "mga", "sa", "ko", "mo", "siya", "hindi", "oo", "at",
        "na", "para", "ito", "iyon", "ako", "ikaw", "kami", "tayo", "kayo",
        "nang", "din", "rin", "lang", "naman", "po", "opo"
    )

    private var ignoreNextFocusEvent = false

    companion object {
        @Volatile var instance: ScreenTalkService? = null
        @Volatile var volumeKeySliderCallback: ((delta: Int) -> Unit)? = null
        // Ginagamit ng SettingsActivity para mag-announce ng porsyento
        // gamit ang TTS ng service (mas maaasahan kaysa announceForAccessibility).
        fun announcePercent(percent: Int) {
            instance?.speak("$percent%", true)
        }
    }
    private val ignoreFocusHandler = Handler(Looper.getMainLooper())
    private var ignoreFocusResetRunnable: Runnable? = null

    // Itinatakda ang suppress-flag nang may takdang oras na lang, para hindi
    // ito mabitin kung sakaling hindi dumating ang inaasahang event ng sistema
    private fun armIgnoreNextFocusEvent() {
        ignoreNextFocusEvent = true
        ignoreFocusResetRunnable?.let { ignoreFocusHandler.removeCallbacks(it) }
        val r = Runnable { ignoreNextFocusEvent = false }
        ignoreFocusResetRunnable = r
        ignoreFocusHandler.postDelayed(r, 700)
    }

    private var lastNavText = ""
    private var lastNavTime = 0L

    private lateinit var prefs: android.content.SharedPreferences
    private val timeHandler = Handler(Looper.getMainLooper())
    private var timeRunnable: Runnable? = null

    private var telephonyManager: TelephonyManager? = null
    private var phoneStateListener: PhoneStateListener? = null

    private var currentEnginePackage: String? = null
    private var currentSecondaryEnginePackage: String? = null
    private val prefsListener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { sharedPrefs, key ->
        when (key) {
            "engine" -> reloadTtsEngine()
            "secondary_engine" -> reloadSecondaryTtsEngine()
            "rate" -> {
                val r = sharedPrefs.getFloat("rate", 1.0f)
                tts?.setSpeechRate(r)
                ttsSecondary?.setSpeechRate(r)
            }
            "pitch" -> {
                val p = sharedPrefs.getFloat("pitch", 1.0f)
                tts?.setPitch(p)
                ttsSecondary?.setPitch(p)
            }
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        prefs = getSharedPreferences("abc_screentalk_settings", Context.MODE_PRIVATE)

        applyTouchExplorationSetting()

        // Tiyakin na naka-on ang key event filtering para ma-intercept ang
        // volume keys (ginagamit sa Settings para i-adjust ang Speech Rate/Pitch).
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        serviceInfo = info

        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        reloadTtsEngine()
        reloadSecondaryTtsEngine()

        startTimeAnnouncementLoop()
        startCallerReadingIfEnabled()
    }

    private fun reloadSecondaryTtsEngine() {
        val engineName = prefs.getString("secondary_engine", null)
        if (engineName == currentSecondaryEnginePackage && (ttsSecondary != null || engineName == null)) return
        currentSecondaryEnginePackage = engineName

        ttsSecondaryReady = false
        ttsSecondary?.stop()
        ttsSecondary?.shutdown()
        ttsSecondary = if (engineName != null) {
            TextToSpeech(this, { status ->
                ttsSecondaryReady = status == TextToSpeech.SUCCESS
                if (ttsSecondaryReady) {
                    ttsSecondary?.setLanguage(Locale.getDefault())
                    ttsSecondary?.setSpeechRate(prefs.getFloat("rate", 1.0f))
                    ttsSecondary?.setPitch(prefs.getFloat("pitch", 1.0f))
                }
            }, engineName)
        } else {
            null
        }
    }

    // Binubuo (o binubuo ulit) ang TextToSpeech gamit ang kasalukuyang napiling engine.
    // Tinatawag ito sa simula, at muli kapag binago ng user ang TTS Engine sa Settings,
    // para hindi na kailangang i-restart ang service bago mag-apply ang bagong engine.
    private fun reloadTtsEngine() {
        var engineName = prefs.getString("engine", null)
        if (engineName == null) {
            val available = EngineUtils.listEngines(packageManager)
            engineName = EngineUtils.pickDefault(available)?.packageName
        }

        if (engineName == currentEnginePackage && tts != null) return
        currentEnginePackage = engineName

        ttsReady = false
        tts?.stop()
        tts?.shutdown()
        tts = if (engineName != null) TextToSpeech(this, this, engineName) else TextToSpeech(this, this)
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
    // Pagsasabi ng oras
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

                timeHandler.postDelayed(this, if (enabled) intervalMs else 60_000L)
            }
        }
        timeRunnable = runnable
        timeHandler.postDelayed(runnable, 60_000L)
    }

    // ---------------------------------------------------------------
    // Caller Reading: binabasa ang pangalan/numero ng tumatawag
    // ---------------------------------------------------------------

    private fun startCallerReadingIfEnabled() {
        val enabled = prefs.getBoolean("caller_reading_enabled", false)
        if (!enabled) return

        val hasPhonePermission = checkSelfPermission(android.Manifest.permission.READ_PHONE_STATE) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasPhonePermission) return

        telephonyManager = getSystemService(TelephonyManager::class.java)

        phoneStateListener = object : PhoneStateListener() {
            @Suppress("DEPRECATION")
            override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                if (state == TelephonyManager.CALL_STATE_RINGING) {
                    announceIncomingCall(phoneNumber)
                }
            }
        }

        @Suppress("DEPRECATION")
        telephonyManager?.listen(phoneStateListener, PhoneStateListener.LISTEN_CALL_STATE)
    }

    private fun announceIncomingCall(number: String?) {
        if (number.isNullOrBlank()) {
            speak("Incoming call", true)
            return
        }

        val name = lookupContactName(number)
        val text = if (name != null) "Incoming call from $name" else "Incoming call from $number"
        speak(text, true)
    }

    private fun lookupContactName(phoneNumber: String): String? {
        val hasContacts = checkSelfPermission(android.Manifest.permission.READ_CONTACTS) ==
            PackageManager.PERMISSION_GRANTED
        if (!hasContacts) return null

        var cursor: Cursor? = null
        try {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phoneNumber)
            )
            cursor = contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null, null, null
            )
            if (cursor != null && cursor.moveToFirst()) {
                val idx = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                if (idx >= 0) return cursor.getString(idx)
            }
        } catch (e: Exception) {
            // Walang permission o hindi available; babalik lang sa numero
        } finally {
            cursor?.close()
        }
        return null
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

    override fun onKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) return false
        if (event.keyCode != KeyEvent.KEYCODE_VOLUME_UP && event.keyCode != KeyEvent.KEYCODE_VOLUME_DOWN) return false
        val cb = volumeKeySliderCallback ?: return false
        val delta = if (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP) 5 else -5
        cb(delta)
        return true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !ttsReady) return

        val elementsReadingOn = prefs.getBoolean("elements_reading_enabled", true)
        val autoReadNotifications = prefs.getBoolean("auto_read_notifications", true)

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> {
                if (ignoreNextFocusEvent) {
                    ignoreNextFocusEvent = false
                    return
                }
                if (!elementsReadingOn) return
                val node = event.source
                if (node != null) speakNav(describeNode(node))
            }

            AccessibilityEvent.TYPE_VIEW_HOVER_ENTER -> {
                if (!elementsReadingOn) return
                // Sa loob ng maikling sandali matapos ang swipe, sarili nating
                // focus action ang gumagalaw, kaya huwag nang sumawsaw dito
                if (System.currentTimeMillis() - lastNavTime < 400) return
                val node = event.source
                if (node != null) focusUnder(node)
            }

            AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED -> {
                if (!elementsReadingOn) return
                speak(describeEvent(event), true)
            }

            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                if (!autoReadNotifications) return
                speak(describeEvent(event), false, isNotification = true)
            }

            AccessibilityEvent.TYPE_VIEW_TEXT_CHANGED -> {
                handleTyping(event)
            }

            AccessibilityEvent.TYPE_VIEW_CLICKED -> {
                if (prefs.getBoolean("feedback_sound", false)) {
                    FeedbackSound.play(FeedbackSound.Kind.CLICK, feedbackVolume(), soundScheme())
                }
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

    // Kung naka-on ang "invert swipe gestures," ipinagpapalit ang kahulugan
    // ng swipe pakanan at pakaliwa
    private fun effectiveGestureId(gestureId: Int): Int {
        val invert = prefs.getBoolean("invert_gestures", false)
        if (!invert) return gestureId
        return when (gestureId) {
            AccessibilityService.GESTURE_SWIPE_RIGHT -> AccessibilityService.GESTURE_SWIPE_LEFT
            AccessibilityService.GESTURE_SWIPE_LEFT -> AccessibilityService.GESTURE_SWIPE_RIGHT
            else -> gestureId
        }
    }

    private fun handleGesture(rawGestureId: Int): Boolean {
        val gestureId = effectiveGestureId(rawGestureId)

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

        // Kung naka-off ang "use custom gestures," gamitin palagi ang default
        val useCustom = prefs.getBoolean("use_custom_gestures", true)
        val action = if (useCustom) {
            val scheme = prefs.getString("active_gesture_scheme", null)
            val schemeKey = if (scheme != null) "scheme_${scheme}_$prefKey" else prefKey
            prefs.getString(schemeKey, defaultAction) ?: defaultAction
        } else {
            defaultAction
        }

        return performAction(action)
    }

    private fun feedbackVolume(): Int = prefs.getInt("feedback_volume", 60)
    private fun soundScheme(): String = prefs.getString("sound_scheme", "classic") ?: "classic"

    private fun performAction(action: String): Boolean {
        val soundOn = prefs.getBoolean("feedback_sound", false)
        val vol = feedbackVolume()
        when (action) {
            "next_item" -> {
                if (soundOn) FeedbackSound.play(FeedbackSound.Kind.NEXT, vol, soundScheme())
                move(true)
            }
            "previous_item" -> {
                if (soundOn) FeedbackSound.play(FeedbackSound.Kind.PREVIOUS, vol, soundScheme())
                move(false)
            }
            "stop_speech" -> {
                if (soundOn) FeedbackSound.play(FeedbackSound.Kind.STOP, vol, soundScheme())
                tts?.stop()
            }
            "read_from_top" -> {
                if (soundOn) FeedbackSound.play(FeedbackSound.Kind.READ_FROM_TOP, vol, soundScheme())
                readFromTop()
            }
            "notifications" -> {
                if (soundOn) FeedbackSound.play(FeedbackSound.Kind.NOTIFICATIONS, vol, soundScheme())
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            }
            "none" -> { /* walang gagawin */ }
        }
        return true
    }

    private fun readFromTop() {
        val root = rootInActiveWindow
        // Huwag magsalita kapag wala pang aktibong window: madalas itong
        // nangyayari habang nag-a-animate pa lang ang app o bagong bukas,
        // at nakakaistorbo ang "Nothing on screen" sa ganitong pagkakataon.
        if (root == null) return
        val items = ArrayList<AccessibilityNodeInfo>()
        collect(root, items, false)
        if (items.isEmpty()) {
            speak("No items", true)
            return
        }
        val full = items.joinToString(". ") { describeNode(it) }
        speak(full, true)
        armIgnoreNextFocusEvent()
        items[0].performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
    }

    private fun move(forward: Boolean): Boolean {
        val root = rootInActiveWindow
        // Tahimik lang kapag wala pang aktibong window (transient sa pagbukas)
        if (root == null) return true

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

        val targetNode = items[next]
        speakNav(describeNode(targetNode))
        armIgnoreNextFocusEvent()
        targetNode.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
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

    private fun hasLabel(node: AccessibilityNodeInfo): Boolean {
        return !node.text.isNullOrBlank() ||
            !node.contentDescription.isNullOrBlank() ||
            resourceNameLabel(node) != null
    }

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

    // ---------------------------------------------------------------
    // Pag-type: binabasa ayon sa napiling granularity (titik/salita/linya/pangungusap)
    // ---------------------------------------------------------------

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
        val granularity = prefs.getString("reading_granularity", "word") ?: "word"

        when (granularity) {
            "character" -> {
                speak(added, true)
            }
            "word" -> {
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
            "line", "paragraph" -> {
                if (added == "\n") {
                    if (wordBuffer.isNotEmpty()) {
                        speak(wordBuffer.toString(), true)
                        wordBuffer.clear()
                    }
                } else {
                    wordBuffer.append(added)
                }
            }
            "sentence" -> {
                wordBuffer.append(added)
                if (added in listOf(".", "!", "?")) {
                    speak(wordBuffer.toString(), true)
                    wordBuffer.clear()
                }
            }
        }
    }

    // Bumabasa ng item habang nag-navigate. Hindi na inuulit ang kaparehong
    // teksto nang sunod-sunod (2.5s), kaya hindi na "doble" ang naririnig
    // kapag may focus event pa na dumating pagkatapos ng sariling move().
    private fun speakNav(text: String) {
        val now = System.currentTimeMillis()
        if (text == lastNavText && now - lastNavTime < 2500) return
        lastNavText = text
        lastNavTime = now
        speak(text, true)
    }

    private fun speak(rawText: String, interrupt: Boolean, isNotification: Boolean = false) {
        if (rawText.isBlank()) return
        val text = TextProcessing.process(this, prefs, rawText)
        if (text.isBlank()) return

        val now = System.currentTimeMillis()
        if (text == lastText && now - lastTime < 900) return
        lastText = text
        lastTime = now

        val mode = if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        chooseEngine(text, isNotification)?.speak(text, mode, null, "abc-screentalk")
    }

    // Pinipili kung Main o Secondary TTS ang gagamitin, ayon sa tatlong tuntunin:
    // (A) kung nabigo ang Main, gamitin ang Secondary bilang backup
    // (B) kung mukhang Tagalog ang teksto, gamitin ang Secondary (kung naka-set)
    // (C) kung notification o purong numero ang teksto, gamitin ang Secondary (kung naka-set)
    private fun chooseEngine(text: String, isNotification: Boolean): TextToSpeech? {
        val secondaryAvailable = ttsSecondary != null && ttsSecondaryReady

        // (A) Backup: kung hindi gumagana ang Main, gamitin na lang ang Secondary
        if (!ttsReady) {
            return if (secondaryAvailable) ttsSecondary else null
        }

        if (secondaryAvailable) {
            if (isNotification) return ttsSecondary
            if (looksAllNumeric(text)) return ttsSecondary
            if (looksTagalog(text)) return ttsSecondary
        }

        return tts
    }

    private fun looksAllNumeric(text: String): Boolean {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return false
        return trimmed.all { it.isDigit() || it == ' ' || it == '.' || it == ',' || it == ':' }
    }

    private fun looksTagalog(text: String): Boolean {
        val words = text.lowercase(Locale.getDefault()).split(Regex("\\W+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return false
        val hits = words.count { it in tagalogHints }
        return hits >= 2
    }

    override fun onInterrupt() {
        tts?.stop()
    }

    override fun onDestroy() {
        prefs.unregisterOnSharedPreferenceChangeListener(prefsListener)
        timeRunnable?.let { timeHandler.removeCallbacks(it) }
        @Suppress("DEPRECATION")
        phoneStateListener?.let { telephonyManager?.listen(it, PhoneStateListener.LISTEN_NONE) }
        tts?.stop()
        tts?.shutdown()
        tts = null
        ttsSecondary?.stop()
        ttsSecondary?.shutdown()
        ttsSecondary = null
        super.onDestroy()
    }
}
