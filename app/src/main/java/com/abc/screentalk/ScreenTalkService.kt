package com.abc.screentalk

import android.accessibilityservice.AccessibilityGestureEvent
import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.AccessibilityServiceInfo
import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.database.Cursor
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.PowerManager
import android.provider.ContactsContract
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.telephony.PhoneStateListener
import android.telephony.TelephonyManager
import android.util.Log
import android.view.KeyEvent
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

class ScreenTalkService : AccessibilityService(), TextToSpeech.OnInitListener {

    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    @Volatile private var ttsSecondary: TextToSpeech? = null
    @Volatile private var ttsSecondaryReady = false

    // Hiwalay na boses para sa time announcement, para pwedeng magkaiba
    // ang wika nito (halimbawa Tagalog) sa pangunahing boses.
    @Volatile private var ttsTime: TextToSpeech? = null
    @Volatile private var ttsTimeReady = false
    private var currentTimeEngine: String? = ""
    private var currentTimeLanguage: String? = ""
    private var lastText = ""
    private var lastTime = 0L

    // Pansukat: gaano katagal bago tumunog ang boses mula nang hingin
    @Volatile private var lastSpeakRequestAt = 0L
    @Volatile private var lastSpeakEngine = "main"
    private val utteranceListener = object : UtteranceProgressListener() {
        override fun onStart(utteranceId: String?) {
            val delay = System.currentTimeMillis() - lastSpeakRequestAt
            if (delay > 250) Log.d("ScreenTalk", "audio start after $delay ms ($lastSpeakEngine)")
        }

        override fun onDone(utteranceId: String?) {
            // walang gagawin
        }

        @Deprecated("Deprecated in Java")
        override fun onError(utteranceId: String?) {
            Log.d("ScreenTalk", "tts error on $utteranceId")
        }
    }
    private val wordBuffer = StringBuilder()

    // Mga salitang karaniwan sa Tagalog, ginagamit para tantiyahin kung
    // Tagalog ang isang pangungusap (para sa "depende sa wika" na paglipat)
    private val tagalogHints = setOf(
        "ang", "ng", "mga", "sa", "ko", "mo", "siya", "hindi", "oo", "at",
        "na", "para", "ito", "iyon", "ako", "ikaw", "kami", "tayo", "kayo",
        "nang", "din", "rin", "lang", "naman", "po", "opo"
    )

    @Volatile private var ignoreNextFocusEvent = false

    companion object {
        @Volatile var instance: ScreenTalkService? = null
        @Volatile var volumeKeySliderCallback: ((delta: Int) -> Unit)? = null
        // Ginagamit ng SettingsActivity para mag-announce ng porsyento
        // gamit ang TTS ng service (mas maaasahan kaysa announceForAccessibility).
        fun announcePercent(percent: Int) {
            instance?.speak("$percent%", true)
        }

        // Pinapatay ng app ang sariling service. Kaya hindi na kailangang
        // pumunta sa Accessibility settings ng phone para ito i-off.
        fun turnOff() {
            val s = instance
            s?.stopAllSpeech()
            s?.disableSelf()
            instance = null
        }
    }
    private val ignoreFocusHandler = Handler(Looper.getMainLooper())
    private var ignoreFocusResetRunnable: Runnable? = null

    // Itinatakda ang suppress-flag nang may takdang oras na lang, para hindi
    // ito mabitin kung sakaling hindi dumating ang inaasahang event ng sistema
    private fun armIgnoreNextFocusEvent() {
        lastMoveAt = System.currentTimeMillis()
        ignoreNextFocusEvent = true
        ignoreFocusResetRunnable?.let { ignoreFocusHandler.removeCallbacks(it) }
        val r = Runnable { ignoreNextFocusEvent = false }
        ignoreFocusResetRunnable = r
        ignoreFocusHandler.postDelayed(r, 1200)
    }

    @Volatile private var lastNavText = ""
    @Volatile private var lastNavTime = 0L
    // Oras ng huling focus na inilipat ng app mismo (swipe). Ito lang ang
    // hinaharang. Ang touch ng daliri ay hindi hinaharang, kaya walang
    // delay kapag mabilis ang pag-type.
    @Volatile private var lastMoveAt = 0L

    // ---------------------------------------------------------------
    // Background worker: lahat ng mabigat na trabaho (pagbasa ng node
    // tree, focus action, at TTS) ay hindi tumatakbo sa main thread.
    // Ito ang dahilan ng pag-hang noon kapag nagsasalita pa at nag-swipe
    // agad: naipit ang main thread sa mabagal na tawag sa system.
    // ---------------------------------------------------------------
    private var workerThread: HandlerThread? = null
    @Volatile private var worker: Handler? = null

    // Hiwalay na thread para sa boses. Kaya hindi naghihintay ang
    // pag-navigate sa speech engine.
    private var speechThread: HandlerThread? = null
    @Volatile private var speaker: Handler? = null
    private val speechLock = Any()
    private var pendingSpeak: Runnable? = null

    private val navLock = Any()
    private var navRunning = false
    private var pendingNav: (() -> Unit)? = null

    private fun startWorker() {
        if (worker == null) {
            val thread = HandlerThread("abc-screentalk-worker")
            thread.start()
            workerThread = thread
            worker = Handler(thread.looper)
        }
        if (speaker == null) {
            val thread = HandlerThread("abc-screentalk-speech")
            thread.start()
            speechThread = thread
            speaker = Handler(thread.looper)
        }
    }

    private fun postSpeech(block: () -> Unit) {
        speaker?.post {
            try {
                block()
            } catch (e: Throwable) {
                // Balewala ang error sa boses
            }
        }
    }

    private fun stopSpeech() {
        val h = speaker
        synchronized(speechLock) {
            pendingSpeak?.let { h?.removeCallbacks(it) }
            pendingSpeak = null
        }
        h?.post {
            try {
                tts?.stop()
            } catch (e: Throwable) {
            }
        }
    }

    // Kapag may tunog muna bago magsalita, kailangang hintayin ang tunog.
    private fun postSpeechDelayed(delayMs: Long, block: () -> Unit) {
        speaker?.postDelayed({
            try {
                block()
            } catch (e: Throwable) {
                // Balewala ang error sa boses
            }
        }, delayMs)
    }

    private fun postWork(block: () -> Unit) {
        worker?.post {
            try {
                block()
            } catch (e: Throwable) {
                // Huwag hayaang mamatay ang worker dahil sa isang error
            }
        }
    }

    // Isang navigation lang ang tumatakbo sa isang pagkakataon.
    // Ang pinakahuling swipe lang ang susundin, kaya hindi nagbabara
    // ang mga request at hindi na nag-hang ang pag-swipe.
    private fun requestNav(block: () -> Unit) {
        synchronized(navLock) {
            pendingNav = block
            if (navRunning) return
            navRunning = true
        }
        runNextNav()
    }

    private fun runNextNav() {
        val w = worker
        if (w == null) {
            synchronized(navLock) {
                navRunning = false
                pendingNav = null
            }
            return
        }
        w.post {
            val started = System.currentTimeMillis()
            val block: (() -> Unit)?
            synchronized(navLock) {
                block = pendingNav
                pendingNav = null
                if (block == null) {
                    navRunning = false
                    return@post
                }
            }
            try {
                block?.invoke()
            } catch (e: Throwable) {
                // Balewala ang error; huwag hayaang mabara ang serbisyo
            }
            val more = synchronized(navLock) {
                if (pendingNav == null) {
                    navRunning = false
                    false
                } else {
                    true
                }
            }
            if (more) runNextNav()
        }
    }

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
            "time_voice_engine", "time_voice_language" -> reloadTimeTts()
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

        startWorker()

        applyTouchExplorationSetting()

        // Tiyakin na naka-on ang key event filtering para ma-intercept ang
        // volume keys (ginagamit sa Settings para i-adjust ang Speech Rate/Pitch).
        val info = serviceInfo ?: AccessibilityServiceInfo()
        info.flags = info.flags or AccessibilityServiceInfo.FLAG_REQUEST_FILTER_KEY_EVENTS
        serviceInfo = info

        prefs.registerOnSharedPreferenceChangeListener(prefsListener)
        prefs.edit().putBoolean("service_enabled_once", true).apply()

        // Itigil ang pagsasalita kapag nag-lock o nag-off ang screen
        registerScreenStateReceiver()

        reloadTtsEngine()
        reloadSecondaryTtsEngine()
        reloadTimeTts()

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
                    ttsSecondary?.setOnUtteranceProgressListener(utteranceListener)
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

    // ---------------------------------------------------------------
    // Boses para sa oras: pwedeng ibang engine at pwedeng Tagalog
    // ---------------------------------------------------------------

    private fun reloadTimeTts() {
        val engine = prefs.getString("time_voice_engine", null)
        val language = prefs.getString("time_voice_language", "default") ?: "default"

        if (engine == currentTimeEngine && language == currentTimeLanguage && ttsTime != null) return
        currentTimeEngine = engine
        currentTimeLanguage = language

        ttsTimeReady = false
        ttsTime?.stop()
        ttsTime?.shutdown()

        val listener = TextToSpeech.OnInitListener { status ->
            ttsTimeReady = status == TextToSpeech.SUCCESS
            if (ttsTimeReady) {
                val locale = if (language == "tl") Locale("fil", "PH") else Locale.getDefault()
                val result = ttsTime?.setLanguage(locale)
                if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
                    ttsTime?.setLanguage(Locale.getDefault())
                }
                ttsTime?.setSpeechRate(prefs.getFloat("rate", 1.0f))
                ttsTime?.setPitch(prefs.getFloat("pitch", 1.0f))
            }
        }
        ttsTime = if (engine != null) {
            TextToSpeech(this, listener, engine)
        } else {
            TextToSpeech(this, listener)
        }
    }

    private fun announceTime(formatted: String) {
        if (isScreenLocked()) return
        val timeTts = if (ttsTimeReady) ttsTime else null
        val text = TextProcessing.process(this, prefs, formatted)
        if (text.isBlank()) return

        // Tunog muna. Pagkatapos ng tunog, saka magsasalita ang boses.
        // Kaya malinaw kung anong oras ang sasabihin.
        FeedbackSound.play(FeedbackSound.Kind.TIME, feedbackVolume(), soundScheme())

        if (timeTts == null) {
            postSpeechDelayed(450) { doSpeak(text, true) }
            return
        }
        postSpeechDelayed(450) {
            timeTts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "abc-time")
        }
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
    // Tulong: cache ng item, posisyon, at kalagayan ng screen
    // ---------------------------------------------------------------

    // Dami ng item sa bawat bahagi ng "read from top"
    private val READ_CHUNK_SIZE = 6

    // Huling posisyon sa listahan. Gamit ito kapag hindi mahanap ng system
    // ang accessibility focus, para hindi mag-stuck sa parehong item.
    private var lastIndex = -1
    private var lastRootKey = ""
    private var lastAnchorLabel = ""
    private var lastListSize = 0

    private var cachedKey = ""
    private var cachedItems: List<AccessibilityNodeInfo> = emptyList()
    private var cacheTime = 0L
    @Volatile private var cacheDirty = false

    private var screenReceiver: BroadcastReceiver? = null

    private fun rootKey(root: AccessibilityNodeInfo): String =
        "${root.windowId}|${root.packageName}|${root.childCount}"

    // Isang beses lang bubuo ng listahan sa loob ng maikling panahon, para
    // mabilis ang sunod-sunod na swipe at scroll.
    private fun itemsFor(root: AccessibilityNodeInfo): List<AccessibilityNodeInfo> {
        if (cacheDirty) {
            cacheDirty = false
            clearCacheNow()
        }
        val key = rootKey(root)
        val now = System.currentTimeMillis()
        if (key == cachedKey && now - cacheTime < 1200 && cachedItems.isNotEmpty()) {
            return cachedItems
        }
        val list = ArrayList<AccessibilityNodeInfo>()
        collect(root, list, false)

        // Maraming launcher ay may dalawang node para sa isang icon: ang
        // lalagyan at ang texto. Kapag kinolekta silang dalawa, dalawang
        // swipe ang kailangan para lumipat ng isang icon, at tahimik ang
        // isang swipe dahil pareho ang pangalan. Kaya pinagsasama ang
        // magkadikit na item na pareho ang pangalan.
        // Isa pang uri ng doble: "Camera" at "Camera, image". Pareho ang
        // icon pero magkaiba ang teksto. Kaya ang unang bahagi lang bago
        // ang kuwit ang ihahambing, at ang mas maikling teksto ang ititira.
        val clean = ArrayList<AccessibilityNodeInfo>(list.size)
        var previousKey = ""
        for (node in list) {
            var label = labelOf(node, 0).trim()
            if (label.isEmpty()) label = resourceNameLabel(node)?.trim() ?: ""
            // Pangalang parang code, gaya ng "backgroundContainer". Hindi
            // ito pangalan ng app, kaya hindi na babasahin.
            if (!label.contains(' ') && label.matches(Regex("^[a-z]+[A-Z][a-zA-Z0-9]*$"))) {
                label = ""
            }
            val key = labelBareKey(label)
            if (key.isNotEmpty() && key == previousKey) {
                val lastIndex = clean.size - 1
                if (lastIndex >= 0) {
                    var lastLabel = labelOf(clean[lastIndex], 0).trim()
                    if (lastLabel.isEmpty()) lastLabel = resourceNameLabel(clean[lastIndex])?.trim() ?: ""
                    if (label.length in 1 until lastLabel.length) clean[lastIndex] = node
                }
                continue
            }
            if (key.isNotEmpty()) previousKey = key
            clean.add(node)
        }

        cachedKey = key
        cachedItems = clean
        cacheTime = now
        return clean
    }

    // Simpleng flag lang; walang ipinopost. Kaya hindi bumubuhos ang
    // napakaraming gawain sa worker kapag maraming event ang dumating.
    private fun invalidateCache() {
        cacheDirty = true
    }

    private fun clearCacheNow() {
        cachedKey = ""
        cachedItems = emptyList()
        cacheTime = 0L
    }

    private fun registerScreenStateReceiver() {
        if (screenReceiver != null) return
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context?, intent: Intent?) {
                when (intent?.action) {
                    Intent.ACTION_SCREEN_ON -> {
                        lockState = false
                        lockCheckedAt = System.currentTimeMillis()
                        // Huwag agad sabihin. Baka mag-unlock din ka agad, at
                        // doble ang maririnig mo. Kaya hintayin ng 800 ms.
                        pendingScreenOn?.let { screenHandler.removeCallbacks(it) }
                        val task = Runnable {
                            pendingScreenOn = null
                            announceScreenState(getString(R.string.screen_on_announce))
                        }
                        pendingScreenOn = task
                        screenHandler.postDelayed(task, 800)
                    }
                    Intent.ACTION_SCREEN_OFF -> {
                        lockState = true
                        lockCheckedAt = System.currentTimeMillis()
                        pendingScreenOn?.let { screenHandler.removeCallbacks(it) }
                        pendingScreenOn = null
                        stopAllSpeech()
                        // Hintayin ang boses: 4 na segundo ang wake lock para
                        // hindi agad makatulog ang phone bago magsalita.
                        lockAnnounceUntil = System.currentTimeMillis() + 4000
                        holdAwakeBriefly()
                        announceScreenState(getString(R.string.screen_locked_announce))
                    }
                    Intent.ACTION_USER_PRESENT -> {
                        lockState = false
                        lockCheckedAt = System.currentTimeMillis()
                        pendingScreenOn?.let { screenHandler.removeCallbacks(it) }
                        pendingScreenOn = null
                        stopAllSpeech()
                        announceScreenState(getString(R.string.screen_unlocked_announce))
                    }
                }
            }
        }
        screenReceiver = receiver
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        registerReceiver(receiver, filter)
    }

    // Sinasabi ang screen on, lock at unlock kung naka-on ang setting.
    // Gabi na ang oras ng pag-bigkas, kaya hindi na kailangan ng mabilis.
    @Volatile private var pendingScreenOn: Runnable? = null
    private val screenHandler = Handler(Looper.getMainLooper())

    @Volatile private var lockAnnounceUntil = 0L

    // Panatilihing gising ang CPU ng 4 na segundo, para matapos ang boses
    // bago tuluyang mag-sleep ang phone.
    private fun holdAwakeBriefly() {
        try {
            val power = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            val lock = power.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ScreenTalk:lockAnnounce")
            lock.acquire(4000L)
        } catch (e: Throwable) {
            // Walang wake lock; susubukan pa rin magsalita
        }
    }

    private fun announceScreenState(text: String) {
        if (!prefs.getBoolean("screen_state_announce_enabled", true)) return
        speak(text, true)
    }

    private fun unregisterScreenStateReceiver() {
        screenReceiver?.let {
            try {
                unregisterReceiver(it)
            } catch (e: Exception) {
                // Hindi naka-register; walang problema
            }
        }
        screenReceiver = null
    }

    // Totoo kapag naka-lock ang phone o patay ang screen.
    // Naka-cache ng 300ms: maraming event ang dumarating bawat segundo, at
    // bawat tsek ay isang tawag sa system. Kaya hindi ito bumabagal.
    @Volatile private var lockCheckedAt = 0L
    @Volatile private var lockState = false

    private fun isScreenLocked(): Boolean {
        val now = System.currentTimeMillis()
        if (now - lockCheckedAt < 300) return lockState
        val power = getSystemService(Context.POWER_SERVICE) as? PowerManager
        val locked = if (power != null && !power.isInteractive) {
            true
        } else {
            val keyguard = getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            keyguard?.isKeyguardLocked == true
        }
        lockState = locked
        lockCheckedAt = now
        return locked
    }

    private fun stopAllSpeech() {
        stopSpeech()
        lastNavText = ""
        lastNavTime = 0L
        synchronized(recentNav) { recentNav.clear() }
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
                    announceTime(formatted)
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
            tts?.setOnUtteranceProgressListener(utteranceListener)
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

        // Huwag magsalita habang naka-lock o patay ang screen
        if (isScreenLocked()) {
            // Huwag patayin ang "Screen locked" na sinasabi ngayon lang.
            if (System.currentTimeMillis() > lockAnnounceUntil) stopAllSpeech()
            return
        }

        if (event.eventType == AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED) {
            invalidateCache()
            return
        }

        val elementsReadingOn = prefs.getBoolean("elements_reading_enabled", true)
        val autoReadNotifications = prefs.getBoolean("auto_read_notifications", true)

        when (event.eventType) {
            AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED -> {
                if (ignoreNextFocusEvent) {
                    ignoreNextFocusEvent = false
                    return
                }
                // Bagong focus agad pagkatapos ng sarili nating move:
                // hindi na ito babasahin ulit para walang doble
                if (System.currentTimeMillis() - lastMoveAt < 300) return
                if (!elementsReadingOn) return
                // Ang pagkuha ng node (event.source) ay mabigat na tawag sa
                // system. Kaya sa worker thread ito ginagawa, hindi sa main.
                postWork {
                    try {
                        val node = event.source ?: return@postWork
                        val text = describeNode(node)
                        // Kung ito ang item na binasa na natin, galing lang
                        // ito sa sarili nating focus action. Huwag ulitin.
                        if (labelBareKey(text) == labelBareKey(lastNavText)) return@postWork
                        speakNav(text)
                    } catch (e: Throwable) {
                        // Luma na ang node; walang babasahin
                    }
                }
            }

            AccessibilityEvent.TYPE_VIEW_HOVER_ENTER -> {
                if (!elementsReadingOn) return
                // Sa loob ng maikling sandali matapos ang swipe, sarili nating
                // focus action ang gumagalaw, kaya huwag nang sumawsaw dito
                if (System.currentTimeMillis() - lastMoveAt < 300) return
                // Basahin agad ang teksto ng hinawakang bagay.
                val hoverLabel = event.text.joinToString("")
                    .ifEmpty { event.contentDescription?.toString() ?: "" }
                    .trim()
                if (hoverLabel.isNotEmpty()) {
                    speakNav(hoverLabel)
                } else {
                    postWork {
                        try {
                            val node = event.source ?: return@postWork
                            val text = describeNode(node)
                            if (labelBareKey(text) != labelBareKey(lastNavText)) speakNav(text)
                        } catch (e: Throwable) {
                            // Luma na ang node; walang gagawin
                        }
                    }
                }

                // Ilipat ang focus sa bagay sa ilalim ng daliri. Kailangan
                // ito para may ma-click ang double tap. Hindi ito gagawin
                // sa loob ng keyboard, dahil doon bumagal ang pag-type.
                val hoverPkg = event.packageName?.toString()
                if (hoverPkg != null && hoverPkg == currentImePackage()) return
                postWork {
                    try {
                        val node = event.source ?: return@postWork
                        focusUnder(node)
                    } catch (e: Throwable) {
                        // Luma na ang node; walang gagawin
                    }
                }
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
        // Huwag gumalaw at huwag magsalita habang naka-lock ang phone
        if (isScreenLocked()) return true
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
                requestNav { move(true) }
            }
            "previous_item" -> {
                if (soundOn) FeedbackSound.play(FeedbackSound.Kind.PREVIOUS, vol, soundScheme())
                requestNav { move(false) }
            }
            "stop_speech" -> {
                if (soundOn) FeedbackSound.play(FeedbackSound.Kind.STOP, vol, soundScheme())
                stopSpeech()
            }
            "read_from_top" -> {
                if (soundOn) FeedbackSound.play(FeedbackSound.Kind.READ_FROM_TOP, vol, soundScheme())
                requestNav { readFromTop() }
            }
            "notifications" -> {
                if (soundOn) FeedbackSound.play(FeedbackSound.Kind.NOTIFICATIONS, vol, soundScheme())
                performGlobalAction(AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)
            }
            "none" -> { /* walang gagawin */ }
        }
        return true
    }

    // Binabasa ang screen mula sa itaas, pira-piraso, para mabilis magsimula
    // ang boses at hindi mabigat sa TTS ang napakahabang teksto.
    private fun readFromTop() {
        val root = rootInActiveWindow ?: return
        val items = itemsFor(root)
        if (items.isEmpty()) return

        lastIndex = 0
        lastRootKey = rootKey(root)
        lastListSize = items.size
        lastAnchorLabel = labelOf(items[0], 0)

        var buffer = StringBuilder()
        var count = 0
        var first = true
        for (item in items) {
            val d = describeNode(item)
            if (d.isBlank()) continue
            if (buffer.isNotEmpty()) buffer.append(". ")
            buffer.append(d)
            count++
            if (count >= READ_CHUNK_SIZE) {
                speak(buffer.toString(), first)
                first = false
                buffer = StringBuilder()
                count = 0
            }
        }
        if (buffer.isNotEmpty()) speak(buffer.toString(), first)

        armIgnoreNextFocusEvent()
        items[0].performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
    }

    private fun move(forward: Boolean): Boolean {
        val root = rootInActiveWindow ?: return true
        val items = itemsFor(root)
        if (items.isEmpty()) return true

        val key = rootKey(root)
        var index = -1
        val current = root.findFocus(AccessibilityNodeInfo.FOCUS_ACCESSIBILITY)

        // Kapag nagbago ang dami ng item (may idinagdag o inalis ang app),
        // nagbabago ang posisyon ng focus. Kaya hanapin muna ang huling
        // item sa bagong listahan, para hindi tumalon ang pag-swipe.
        if (key == lastRootKey && lastListSize != 0 && lastListSize != items.size &&
            lastAnchorLabel.isNotEmpty()
        ) {
            index = items.indexOfFirst { labelOf(it, 0) == lastAnchorLabel }
        }

        if (index == -1 && current != null) {
            var n: AccessibilityNodeInfo? = current
            while (n != null && index == -1) {
                index = items.indexOf(n)
                n = n.parent
            }
        }

        // Kung hindi mahanap ang focus, gamitin ang huling posisyon.
        // Ito ang dahilan ng pag-stuck sa parehong item noon.
        if (index == -1 && key == lastRootKey && lastIndex in items.indices) {
            index = lastIndex
        }

        var next = when {
            index == -1 -> if (forward) 0 else items.size - 1
            forward -> index + 1
            else -> index - 1
        }

        // Kung hindi inilipat ng app ang focus, babalik sa parehong item
        // ang susunod na hakbang. Kaya lumaktaw ng isa para hindi mag-stuck.
        if (key == lastRootKey && next == lastIndex) {
            next = if (forward) next + 1 else next - 1
        }

        if (next < 0 || next >= items.size) {
            if (scrollFrom(current ?: items[0], forward)) {
                focusAfterScroll(forward)
            } else {
                speakNav(if (forward) "End of screen" else "Start of screen")
            }
            return true
        }

        lastIndex = next
        lastRootKey = key
        val targetNode = items[next]
        val text = describeNode(targetNode)
        lastAnchorLabel = labelOf(targetNode, 0)
        lastListSize = items.size
        speakNav(text)
        armIgnoreNextFocusEvent()
        targetNode.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        return true
    }

    // Pagkatapos ng scroll, hintayin ng kaunti ang bagong nilalaman at
    // basahin ang unang item (o huling item kapag pataas).
    private fun focusAfterScroll(forward: Boolean) {
        val w = worker ?: return
        w.postDelayed({
            val root = rootInActiveWindow ?: return@postDelayed
            clearCacheNow()
            val items = itemsFor(root)
            if (items.isEmpty()) return@postDelayed
            val target = if (forward) items[0] else items[items.size - 1]
            lastIndex = if (forward) 0 else items.size - 1
            lastRootKey = rootKey(root)
            lastListSize = items.size
            lastAnchorLabel = labelOf(target, 0)
            speakNav(describeNode(target))
            armIgnoreNextFocusEvent()
            target.performAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS)
        }, 150)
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
        if (out.size >= MAX_ITEMS) return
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

    // Huling buong teksto ng field. Gamit ito, lahat ng nadagdag mula noon
    // ang sasabihin, kaya hindi nawawala ang letra kapag may event na
    // hindi dumating.
    private var lastTypedFull = ""

    private fun handleTyping(event: AccessibilityEvent) {
        if (event.isPassword) {
            speakTyped("star")
            return
        }

        val full = event.text.joinToString("")
        val added: String = if (full.startsWith(lastTypedFull) && full.length > lastTypedFull.length) {
            full.substring(lastTypedFull.length)
        } else {
            val start = event.fromIndex
            val end = start + event.addedCount
            if (event.addedCount in 1..20 && start >= 0 && end <= full.length) {
                full.substring(start, end)
            } else {
                ""
            }
        }
        lastTypedFull = full
        if (added.isEmpty()) return
        val piece = added.take(40)
        // Kung ang letra ay sinabi na noong hinawakan ang key, huwag nang
        // ulitin. Dito napuputol ang boses dati.
        if (piece.length == 1 &&
            labelBareKey(piece) == labelBareKey(lastNavText) &&
            System.currentTimeMillis() - lastNavTime < 1500
        ) {
            wordBuffer.append(piece)
            return
        }
        val granularity = prefs.getString("reading_granularity", "word") ?: "word"

        when (granularity) {
            "character" -> {
                speakTyped(piece)
            }
            "word" -> {
                if (piece.contains(' ') || piece.contains('\n')) {
                    if (wordBuffer.isNotEmpty()) {
                        speakTyped(wordBuffer.toString())
                        wordBuffer.clear()
                    }
                } else if (piece.length == 1) {
                    wordBuffer.append(piece)
                    speakTyped(piece)
                } else {
                    wordBuffer.clear()
                    speakTyped(piece)
                }
            }
            "line", "paragraph" -> {
                if (piece.contains('\n')) {
                    if (wordBuffer.isNotEmpty()) {
                        speakTyped(wordBuffer.toString())
                        wordBuffer.clear()
                    }
                } else {
                    wordBuffer.append(piece)
                }
            }
            "sentence" -> {
                wordBuffer.append(piece)
                if (piece.any { it in ".!?" }) {
                    speakTyped(wordBuffer.toString())
                    wordBuffer.clear()
                }
            }
        }
    }

    // Pangalan ng keyboard app. Para hindi basahin ang mga key nito, dahil
    // ang letra ay binabasa na habang nagta-type.
    @Volatile private var imePkgCache: String? = null
    @Volatile private var imePkgAt = 0L

    private fun currentImePackage(): String? {
        val now = System.currentTimeMillis()
        if (imePkgCache != null && now - imePkgAt < 5000) return imePkgCache
        val pkg = try {
            android.provider.Settings.Secure.getString(
                contentResolver,
                android.provider.Settings.Secure.DEFAULT_INPUT_METHOD
            )?.substringBefore("/")
        } catch (e: Throwable) {
            null
        }
        imePkgCache = pkg
        imePkgAt = now
        return pkg
    }

    // Bumabasa ng item habang nag-navigate. Hindi na inuulit ang kaparehong
    // teksto nang sunod-sunod (2.5s), kaya hindi na "doble" ang naririnig
    // kapag may focus event pa na dumating pagkatapos ng sariling move().
    private val recentNav = ArrayDeque<Pair<String, Long>>()

    // Hangganan ng item sa isang screen, para hindi masyadong mabigat
    // ang pag-scan kapag napakalaki ng window.
    private val MAX_ITEMS = 500

    // Buong teksto ang ihahambing, pero walang puwang sa dulo at hindi
    // sensitibo sa malaki o maliit na titik.
    private fun navKey(text: String): String = text.trim().lowercase(Locale.getDefault())

    // Pangalan lang ng item, bago ang kuwit. Ganito hinahanap ang "Camera"
    // at "Camera, image" bilang isang item.
    private fun labelBareKey(label: String): String =
        label.substringBefore(",").trim().lowercase(Locale.getDefault())

    // Hindi binabasa ulit ang kaparehong teksto na narinig na kamakailan.
    // Kaya hindi na umuulit-ulit ang sinasabi kapag maraming event.
    private fun speakNav(text: String) {
        if (text.isBlank()) return
        val now = System.currentTimeMillis()
        val key = labelBareKey(text)
        synchronized(recentNav) {
            // Kung ito rin ang huling item sa loob ng 350 ms, huwag nang
            // ulitin. Maikli lang ito, kaya kapag hinawakan mong muli ang
            // parehong key, maririnig mo agad itong muli.
            val last = recentNav.lastOrNull()
            if (last != null && labelBareKey(last.first) == key && now - last.second < 350) return
            recentNav.addLast(text to now)
            while (recentNav.size > 3) recentNav.removeFirst()
        }

        lastNavText = text
        lastNavTime = now
        speakLatest(text)
    }

    // Laging sa speech thread pinapadala ang TTS.
    private fun speak(rawText: String, interrupt: Boolean, isNotification: Boolean = false) {
        if (rawText.isBlank()) return
        if (speaker == null) return
        postSpeech { doSpeak(rawText, interrupt, isNotification) }
    }

    // Buffer para sa pag-type. Pinagsasama ang magkadikit na letra at isang
    // beses lang binibigkas. Kaya hindi napuputol ang boses sa gitna ng
    // letra kapag mabilis ang pag-type.
    private val typedLock = Any()
    private val typedPending = StringBuilder()
    private var typedTask: Runnable? = null

    // Boses para sa bawat letra habang nagta-type. Hindi ito dumadaan sa
    // dedupe, para hindi mawala ang magkaparehong letra.
    private fun speakTyped(text: String) {
        if (text.isBlank()) return
        val h = speaker ?: return
        synchronized(typedLock) {
            typedPending.append(text)
            typedTask?.let { h.removeCallbacks(it) }
            lateinit var task: Runnable
            task = Runnable {
                val toSay = synchronized(typedLock) {
                    if (typedTask === task) typedTask = null
                    val s = typedPending.toString()
                    typedPending.setLength(0)
                    s
                }
                if (toSay.isNotBlank()) {
                    doSpeak(toSay, true, false, true)
                }
            }
            typedTask = task
            h.postDelayed(task, 80)
        }
    }

    // Para sa mabilis na swipe: pinakabagong item lang ang sasabihin.
    // Kinakansela ang hindi pa naisasalitang teksto, kaya hindi nagbabara
    // ang pila at hindi na laging huli ang sinasabi.
    private fun speakLatest(rawText: String) {
        if (rawText.isBlank()) return
        val h = speaker ?: return
        lateinit var task: Runnable
        task = Runnable {
            synchronized(speechLock) {
                if (pendingSpeak === task) pendingSpeak = null
            }
            doSpeak(rawText, true, false)
        }
        synchronized(speechLock) {
            pendingSpeak?.let { h.removeCallbacks(it) }
            pendingSpeak = task
            h.post(task)
        }
    }

    private fun doSpeak(
        rawText: String,
        interrupt: Boolean,
        isNotification: Boolean = false,
        skipDedupe: Boolean = false
    ) {
        val text = TextProcessing.process(this, prefs, rawText)
        if (text.isBlank()) return

        val now = System.currentTimeMillis()
        // Sa pag-type, hindi puwedeng laktawan ang magkaparehong letra:
        // kapag nag-type ng "oo", dapat marinig ang dalawa.
        if (!skipDedupe && text == lastText && now - lastTime < 900) return
        lastText = text
        lastTime = now

        val mode = if (interrupt) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
        lastSpeakEngine = if (chooseEngine(text, isNotification) === ttsSecondary) "secondary" else "main"
        lastSpeakRequestAt = System.currentTimeMillis()
        val started = System.currentTimeMillis()
        chooseEngine(text, isNotification)?.speak(text, mode, null, "abc-screentalk")
        val spent = System.currentTimeMillis() - started
        if (spent > 200) Log.d("ScreenTalk", "tts speak took $spent ms")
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
        workerThread?.quitSafely()
        worker = null
        workerThread = null
        speechThread?.quitSafely()
        speaker = null
        speechThread = null
        unregisterScreenStateReceiver()
        ignoreFocusResetRunnable?.let { ignoreFocusHandler.removeCallbacks(it) }
        invalidateCache()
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
        ttsTime?.stop()
        ttsTime?.shutdown()
        ttsTime = null
        super.onDestroy()
    }
}
