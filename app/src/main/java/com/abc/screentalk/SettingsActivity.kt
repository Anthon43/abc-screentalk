package com.abc.screentalk

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

// Buong settings ng screen reader.
// Walang Save button: bawat pagbabago ay agad na nase-save.
// Walang drop down list: ita-tap lang ang option at pipili sa listahan.
class SettingsActivity : Activity() {

    companion object {
        private const val DEVELOPER_UNLOCK_KEY = "ABCSCREENTALK2026"
        private const val PERMISSION_REQUEST_CALLER = 2
        private const val SLIDER_STEP = 5
    }

    private lateinit var prefs: android.content.SharedPreferences
    private var tts: TextToSpeech? = null
    private var engines: List<EngineUtils.EngineEntry> = emptyList()

    private var engineIndex = 0
    private var secondaryIndex = 0

    private lateinit var rateBar: SeekBar
    private lateinit var pitchBar: SeekBar
    private var focusedSlider: SeekBar? = null
    private val sliderMeta = mutableMapOf<SeekBar, Pair<Int, (Int) -> Unit>>()

    private val schemeIds = listOf("A", "B", "C")
    private val soundSchemeIds = listOf("classic", "soft", "chime")
    private val symbolModeIds = listOf("none", "some", "all")
    private val granularityIds = listOf("character", "word", "line", "sentence", "paragraph")
    private val numberModeIds = listOf("normal", "digits", "pairs")
    private val intervalMinutesValues = listOf(5, 10, 15, 30, 45, 60)
    private val timeLanguageIds = listOf("default", "tl")

    private val gestureKeys = listOf(
        "gesture_swipe_right" to "next_item",
        "gesture_swipe_left" to "previous_item",
        "gesture_swipe_up" to "stop_speech",
        "gesture_swipe_down" to "read_from_top",
        "gesture_two_finger_down" to "notifications"
    )
    private val gestureLabelsRes = listOf(
        R.string.gesture_swipe_right,
        R.string.gesture_swipe_left,
        R.string.gesture_swipe_up,
        R.string.gesture_swipe_down,
        R.string.gesture_two_finger_down
    )
    private val actionIds = listOf("next_item", "previous_item", "stop_speech", "read_from_top", "notifications", "none")
    private val actionLabelsRes = listOf(
        R.string.action_next_item,
        R.string.action_previous_item,
        R.string.action_stop_speech,
        R.string.action_read_from_top,
        R.string.action_notifications,
        R.string.action_none
    )
    private val gestureButtons = mutableListOf<Button>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("abc_screentalk_settings", Context.MODE_PRIVATE)

        engines = EngineUtils.listEngines(packageManager)
        loadSavedEngineIndices()

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        val backButton = Button(this).apply {
            text = getString(R.string.back_button)
            setOnClickListener { finish() }
        }

        val aboutButton = Button(this).apply {
            text = getString(R.string.about_button)
            setOnClickListener { startActivity(Intent(this@SettingsActivity, AboutActivity::class.java)) }
        }

        val whatsNewButton = Button(this).apply {
            text = getString(R.string.whats_new_button)
            setOnClickListener { startActivity(Intent(this@SettingsActivity, WhatsNewActivity::class.java)) }
        }

        val screenReaderTitle = TextView(this).apply {
            text = getString(R.string.screen_reader_settings_title)
            textSize = 24f
            setPadding(0, 32, 0, 8)
        }

        // ============== GENERAL SETTINGS ==============
        val generalTitle = sectionTitle(getString(R.string.general_settings_title))

        val setupWizardButton = Button(this).apply {
            text = getString(R.string.setup_wizard_button)
            setOnClickListener { startActivity(Intent(this@SettingsActivity, TutorialActivity::class.java)) }
        }

        val allowElementsCheck = autoCheck(getString(R.string.allow_elements_reading_toggle), "elements_reading_enabled", true)
        val autoReadNotifCheck = autoCheck(getString(R.string.auto_read_notifications_toggle), "auto_read_notifications", true)
        val invertGesturesCheck = autoCheck(getString(R.string.invert_gestures_toggle), "invert_gestures", false)
        val screenStateCheck = autoCheck(getString(R.string.screen_state_announce_toggle), "screen_state_announce_enabled", true)
        val useCustomGesturesCheck = autoCheck(getString(R.string.use_custom_gestures_toggle), "use_custom_gestures", true)

        val schemeButton = choiceButton(
            getString(R.string.gesture_scheme_label),
            schemeIds.map { getString(R.string.scheme_a).replace("A", it) },
            schemeIds.indexOf(prefs.getString("active_gesture_scheme", "A") ?: "A").coerceAtLeast(0)
        ) { index ->
            saveString("active_gesture_scheme", schemeIds[index])
            refreshGestureButtons()
        }

        // ============== VOICE SETTINGS ==============
        val voiceTitle = sectionTitle(getString(R.string.voice_settings_title))

        val rateLabel = TextView(this).apply { text = getString(R.string.speech_rate_label) }
        rateBar = SeekBar(this).apply {
            max = 275
            progress = (prefs.getFloat("rate", 1.0f) * 100).toInt() - 25
            isFocusable = true
        }
        val rateRow = sliderRow(rateBar, getString(R.string.speech_rate_label)) { percent ->
            saveFloat("rate", percent / 100f)
        }

        val pitchLabel = TextView(this).apply { text = getString(R.string.pitch_label) }
        pitchBar = SeekBar(this).apply {
            max = 275
            progress = (prefs.getFloat("pitch", 1.0f) * 100).toInt() - 25
            isFocusable = true
        }
        val pitchRow = sliderRow(pitchBar, getString(R.string.pitch_label)) { percent ->
            saveFloat("pitch", percent / 100f)
        }

        val engineNames = if (engines.isEmpty()) listOf("Default") else engines.map { it.label }
        val engineButton = choiceButton(getString(R.string.engine_label), engineNames, engineIndex) { index ->
            engineIndex = index
            if (index in engines.indices) saveString("engine", engines[index].packageName)
        }
        val engineNote = TextView(this).apply {
            textSize = 14f
            setPadding(0, 4, 0, 8)
            val onlyGoogle = engines.size <= 1 || engines.all { it.packageName.contains("google", ignoreCase = true) }
            text = if (prefs.getString("engine", null) == null) {
                if (onlyGoogle) getString(R.string.engine_note_google_only)
                else getString(R.string.engine_note_auto_selected)
            } else ""
        }

        val testButton = Button(this).apply {
            text = getString(R.string.test_voice)
            setOnClickListener { testVoice() }
        }

        val secondaryEngineLabel = TextView(this).apply {
            text = getString(R.string.secondary_engine_label)
            setPadding(0, 16, 0, 0)
        }
        val secondaryEngineDesc = TextView(this).apply {
            text = getString(R.string.secondary_engine_desc)
            textSize = 14f
        }
        val secondaryOptions = mutableListOf(getString(R.string.secondary_engine_none))
        secondaryOptions.addAll(engineNames)
        val secondaryButton = choiceButton(
            getString(R.string.secondary_engine_label), secondaryOptions, secondaryIndex
        ) { index ->
            secondaryIndex = index
            if (index == 0) removeKey("secondary_engine")
            else if (index - 1 in engines.indices) saveString("secondary_engine", engines[index - 1].packageName)
        }

        // ============== DOWNLOAD TTS ==============
        val downloadTitle = sectionTitle(getString(R.string.download_tts_title))
        val downloadDesc = TextView(this).apply {
            text = getString(R.string.download_tts_desc)
            setPadding(0, 0, 0, 8)
        }
        val downloadTtsButton = Button(this).apply {
            text = getString(R.string.download_tts_button)
            setOnClickListener { showUnlockDialog { openPlayStoreSearch("text to speech") } }
        }

        // ============== DOWNLOAD SOUND SKINS ==============
        val downloadSoundsTitle = sectionTitle(getString(R.string.download_sounds_title))
        val downloadSoundsDesc = TextView(this).apply {
            text = getString(R.string.download_sounds_desc)
            setPadding(0, 0, 0, 8)
        }
        val downloadSoundsButton = Button(this).apply {
            text = getString(R.string.download_sounds_button)
            setOnClickListener { showUnlockDialog { openPlayStoreSearch("sound effects") } }
        }

        // ============== TOUCH EXPLORATION ==============
        val touchTitle = sectionTitle(getString(R.string.touch_explore_title))
        val touchDesc = TextView(this).apply {
            text = getString(R.string.touch_explore_desc)
            setPadding(0, 0, 0, 8)
        }
        val touchExploreCheck = autoCheck(getString(R.string.touch_explore_title), "touch_exploration", true)

        // ============== READING SETTINGS ==============
        val readingTitle = sectionTitle(getString(R.string.reading_settings_title))
        val readEmojiCheck = autoCheck(getString(R.string.read_emoji_toggle), "read_emoji", true)

        val exclusionsLabel = TextView(this).apply { text = getString(R.string.word_exclusions_label) }
        val wordExclusionsField = EditText(this).apply {
            hint = getString(R.string.word_exclusions_hint)
            setText(prefs.getString("word_exclusions", ""))
            addTextChangedListener(autoText("word_exclusions"))
        }

        val symbolButton = choiceButton(
            getString(R.string.symbol_handling_label),
            listOf(getString(R.string.symbol_none), getString(R.string.symbol_some), getString(R.string.symbol_all)),
            symbolModeIds.indexOf(prefs.getString("symbol_handling", "some") ?: "some").coerceAtLeast(0)
        ) { index -> saveString("symbol_handling", symbolModeIds[index]) }

        val granularityButton = choiceButton(
            getString(R.string.granularity_label),
            listOf(
                getString(R.string.granularity_character), getString(R.string.granularity_word),
                getString(R.string.granularity_line), getString(R.string.granularity_sentence),
                getString(R.string.granularity_paragraph)
            ),
            granularityIds.indexOf(prefs.getString("reading_granularity", "word") ?: "word").coerceAtLeast(0)
        ) { index -> saveString("reading_granularity", granularityIds[index]) }

        val numberButton = choiceButton(
            getString(R.string.number_reading_label),
            listOf(getString(R.string.number_normal), getString(R.string.number_digits), getString(R.string.number_pairs)),
            numberModeIds.indexOf(prefs.getString("number_reading_mode", "normal") ?: "normal").coerceAtLeast(0)
        ) { index -> saveString("number_reading_mode", numberModeIds[index]) }

        // ============== FEEDBACK SETTINGS ==============
        val feedbackTitle = sectionTitle(getString(R.string.feedback_settings_title))
        val feedbackSoundCheck = autoCheck(getString(R.string.feedback_sound_toggle), "feedback_sound", false)

        val feedbackVolumeLabel = TextView(this).apply { text = getString(R.string.feedback_volume_label) }
        val feedbackVolumeBar = SeekBar(this).apply {
            max = 100
            progress = prefs.getInt("feedback_volume", 60)
        }
        val feedbackVolumeRow = sliderRow(feedbackVolumeBar, getString(R.string.feedback_volume_label), min = 0) { percent ->
            saveInt("feedback_volume", percent)
        }

        val soundSchemeButton = choiceButton(
            getString(R.string.sound_scheme_label),
            listOf(
                getString(R.string.sound_scheme_classic),
                getString(R.string.sound_scheme_soft),
                getString(R.string.sound_scheme_chime)
            ),
            soundSchemeIds.indexOf(prefs.getString("sound_scheme", "classic") ?: "classic").coerceAtLeast(0)
        ) { index -> saveString("sound_scheme", soundSchemeIds[index]) }

        // ============== TIME ANNOUNCEMENT ==============
        val timeTitle = sectionTitle(getString(R.string.time_announce_title))
        val timeAnnounceCheck = autoCheck(getString(R.string.time_announce_toggle), "time_announce_enabled", false)

        val intervalButton = choiceButton(
            getString(R.string.time_announce_interval_label),
            listOf(
                getString(R.string.interval_5), getString(R.string.interval_10), getString(R.string.interval_15),
                getString(R.string.interval_30), getString(R.string.interval_45), getString(R.string.interval_60)
            ),
            intervalMinutesValues.indexOf(prefs.getInt("time_announce_interval", 30)).coerceAtLeast(0)
        ) { index -> saveInt("time_announce_interval", intervalMinutesValues[index]) }

        val timeVoiceOptions = mutableListOf(getString(R.string.time_voice_same))
        timeVoiceOptions.addAll(engineNames)
        val savedTimeEngine = prefs.getString("time_voice_engine", null)
        val timeVoiceIndex = if (savedTimeEngine == null) 0
        else engines.indexOfFirst { it.packageName == savedTimeEngine }.let { if (it >= 0) it + 1 else 0 }
        val timeVoiceButton = choiceButton(
            getString(R.string.time_voice_label), timeVoiceOptions, timeVoiceIndex
        ) { index ->
            if (index == 0) removeKey("time_voice_engine")
            else if (index - 1 in engines.indices) saveString("time_voice_engine", engines[index - 1].packageName)
        }

        val timeLanguageButton = choiceButton(
            getString(R.string.time_voice_language_label),
            listOf(getString(R.string.time_language_default), getString(R.string.time_language_tagalog)),
            timeLanguageIds.indexOf(prefs.getString("time_voice_language", "default") ?: "default").coerceAtLeast(0)
        ) { index -> saveString("time_voice_language", timeLanguageIds[index]) }

        // ============== CALLER READING ==============
        val callerTitle = sectionTitle(getString(R.string.caller_reading_title))
        val callerDesc = TextView(this).apply {
            text = getString(R.string.caller_reading_desc)
            setPadding(0, 0, 0, 8)
        }
        val callerReadingCheck = CheckBox(this).apply {
            text = getString(R.string.caller_reading_toggle)
            isChecked = prefs.getBoolean("caller_reading_enabled", false)
            setOnCheckedChangeListener { _, checked ->
                saveBoolean("caller_reading_enabled", checked)
                if (checked) requestCallerReadingPermissions()
            }
        }

        // ============== GESTURE SETTINGS ==============
        val gestureTitle = sectionTitle(getString(R.string.gesture_settings_title))

        // ============== DEVELOPER KEY ==============
        val devKeyLabel = sectionTitle(getString(R.string.developer_key_label))
        val developerKeyField = EditText(this).apply {
            hint = getString(R.string.developer_key_hint)
            setText(prefs.getString("developer_api_key", ""))
            addTextChangedListener(autoText("developer_api_key"))
        }

        content.addView(backButton)
        content.addView(aboutButton)
        content.addView(whatsNewButton)
        content.addView(screenReaderTitle)

        content.addView(generalTitle)
        content.addView(setupWizardButton)
        content.addView(allowElementsCheck)
        content.addView(autoReadNotifCheck)
        content.addView(invertGesturesCheck)
        content.addView(screenStateCheck)
        content.addView(useCustomGesturesCheck)
        content.addView(schemeButton)

        content.addView(voiceTitle)
        content.addView(rateLabel)
        content.addView(rateRow)
        content.addView(pitchLabel)
        content.addView(pitchRow)
        content.addView(engineButton)
        content.addView(engineNote)
        content.addView(testButton)
        content.addView(secondaryEngineLabel)
        content.addView(secondaryEngineDesc)
        content.addView(secondaryButton)

        content.addView(downloadTitle)
        content.addView(downloadDesc)
        content.addView(downloadTtsButton)

        content.addView(downloadSoundsTitle)
        content.addView(downloadSoundsDesc)
        content.addView(downloadSoundsButton)

        content.addView(touchTitle)
        content.addView(touchDesc)
        content.addView(touchExploreCheck)

        content.addView(readingTitle)
        content.addView(readEmojiCheck)
        content.addView(exclusionsLabel)
        content.addView(wordExclusionsField)
        content.addView(symbolButton)
        content.addView(granularityButton)
        content.addView(numberButton)

        content.addView(feedbackTitle)
        content.addView(feedbackSoundCheck)
        content.addView(feedbackVolumeLabel)
        content.addView(feedbackVolumeRow)
        content.addView(soundSchemeButton)

        content.addView(timeTitle)
        content.addView(timeAnnounceCheck)
        content.addView(intervalButton)
        content.addView(timeVoiceButton)
        content.addView(timeLanguageButton)

        content.addView(callerTitle)
        content.addView(callerDesc)
        content.addView(callerReadingCheck)

        content.addView(gestureTitle)
        for (i in gestureKeys.indices) {
            val (key, defaultAction) = gestureKeys[i]
            val label = TextView(this).apply { text = getString(gestureLabelsRes[i]) }
            val button = choiceButton(
                getString(gestureLabelsRes[i]),
                actionLabelsRes.map { getString(it) },
                actionIds.indexOf(prefs.getString(key, defaultAction)).coerceAtLeast(0)
            ) { index -> saveGesture(key, actionIds[index]) }
            gestureButtons.add(button)
            content.addView(label)
            content.addView(button)
        }

        content.addView(devKeyLabel)
        content.addView(developerKeyField)

        val scrollView = ScrollView(this).apply { addView(content) }
        setContentView(scrollView)

        tts = TextToSpeech(this) { }

        // Volume key: i-adjust ang focused (o rate) slider, 5% bawat pindot.
        ScreenTalkService.volumeKeySliderCallback = { delta ->
            runOnUiThread {
                val target = focusedSlider ?: rateBar
                adjustSlider(target, delta)
            }
        }
    }

    // ---------------------------------------------------------------
    // Mga tulong sa UI at sa auto-save
    // ---------------------------------------------------------------

    private fun sectionTitle(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 20f
            setPadding(0, 32, 0, 8)
        }
    }

    private fun saveString(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
    }

    private fun saveBoolean(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
    }

    private fun saveInt(key: String, value: Int) {
        prefs.edit().putInt(key, value).apply()
    }

    private fun saveFloat(key: String, value: Float) {
        prefs.edit().putFloat(key, value).apply()
    }

    private fun removeKey(key: String) {
        prefs.edit().remove(key).apply()
    }

    // Check box na agad nase-save
    private fun autoCheck(label: String, key: String, default: Boolean): CheckBox {
        return CheckBox(this).apply {
            text = label
            isChecked = prefs.getBoolean(key, default)
            setOnCheckedChangeListener { _, checked -> saveBoolean(key, checked) }
        }
    }

    // Text field na agad nase-save
    private fun autoText(key: String): TextWatcher {
        return object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                saveString(key, s?.toString() ?: "")
            }
        }
    }

    // Button na pag-tap ay nagbubukas ng listahan. Walang drop down.
    private fun choiceButton(
        label: String,
        options: List<String>,
        selected: Int,
        onSelected: (Int) -> Unit
    ): Button {
        var current = selected.coerceIn(0, (options.size - 1).coerceAtLeast(0))

        fun caption(): String =
            if (current in options.indices) "$label: ${options[current]}" else label

        val button = Button(this).apply {
            isAllCaps = false
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            text = caption()
            contentDescription = caption()
            setOnClickListener {
                AlertDialog.Builder(this@SettingsActivity)
                    .setTitle(label)
                    .setSingleChoiceItems(options.toTypedArray(), current) { dialog, which ->
                        current = which
                        val newCaption = if (which in options.indices) "$label: ${options[which]}" else label
                        text = newCaption
                        contentDescription = newCaption
                        onSelected(which)
                        dialog.dismiss()
                    }
                    .setNegativeButton(getString(R.string.cancel_button), null)
                    .show()
            }
        }
        return button
    }

    // Slider na may minus/plus at numeric na field. Agad nase-save ang value.
    private fun sliderRow(slider: SeekBar, label: String, min: Int = 25, onValue: (Int) -> Unit): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val offset = if (min == 25) 25 else 0
        val maxPercent = if (min == 25) 300 else 100
        sliderMeta[slider] = offset to onValue

        val valueField = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_NUMBER
            setText((slider.progress + offset).toString())
            setSingleLine(true)
        }

        val minusButton = Button(this).apply {
            text = "-"
            contentDescription = getString(R.string.slider_decrease)
            setOnClickListener { adjustSlider(slider, -SLIDER_STEP) }
        }
        val plusButton = Button(this).apply {
            text = "+"
            contentDescription = getString(R.string.slider_increase)
            setOnClickListener { adjustSlider(slider, SLIDER_STEP) }
        }

        slider.contentDescription = label
        slider.isFocusable = true
        slider.isFocusableInTouchMode = true

        slider.accessibilityDelegate = object : android.view.View.AccessibilityDelegate() {
            override fun sendAccessibilityEvent(host: android.view.View, eventType: Int) {
                when (eventType) {
                    android.view.accessibility.AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUSED ->
                        focusedSlider = slider
                    android.view.accessibility.AccessibilityEvent.TYPE_VIEW_ACCESSIBILITY_FOCUS_CLEARED ->
                        if (focusedSlider === slider) focusedSlider = null
                }
                super.sendAccessibilityEvent(host, eventType)
            }
        }

        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar, progress: Int, fromUser: Boolean) {
                val percent = progress + offset
                slider.contentDescription = "$label, $percent"
                if (valueField.text.toString() != percent.toString()) {
                    valueField.setText(percent.toString())
                }
                if (fromUser) onValue(percent)
            }

            override fun onStartTrackingTouch(sb: SeekBar) {}

            override fun onStopTrackingTouch(sb: SeekBar) {
                val percent = sb.progress + offset
                slider.announceForAccessibility("$percent")
                ScreenTalkService.announcePercent(percent)
                onValue(percent)
            }
        })

        val applyInput = {
            val typed = valueField.text.toString().toIntOrNull()
            if (typed != null) {
                val clamped = typed.coerceIn(min, maxPercent)
                slider.progress = clamped - offset
                valueField.setText(clamped.toString())
                onValue(clamped)
                slider.announceForAccessibility("$clamped")
                ScreenTalkService.announcePercent(clamped)
            } else {
                valueField.setText((slider.progress + offset).toString())
            }
        }
        valueField.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) {
                applyInput(); true
            } else false
        }
        valueField.setOnFocusChangeListener { _, hasFocus -> if (!hasFocus) applyInput() }

        row.addView(minusButton)
        row.addView(slider, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(plusButton)
        row.addView(valueField, LinearLayout.LayoutParams(160, LinearLayout.LayoutParams.WRAP_CONTENT))
        return row
    }

    private fun adjustSlider(slider: SeekBar, delta: Int) {
        val meta = sliderMeta[slider]
        val offset = meta?.first ?: 25
        val newValue = (slider.progress + delta).coerceIn(0, slider.max)
        slider.progress = newValue
        val percent = newValue + offset
        meta?.second?.invoke(percent)
        slider.announceForAccessibility("$percent")
        ScreenTalkService.announcePercent(percent)
    }

    private fun loadSavedEngineIndices() {
        val savedEngine = prefs.getString("engine", null)
        engineIndex = if (savedEngine != null) {
            engines.indexOfFirst { it.packageName == savedEngine }.coerceAtLeast(0)
        } else {
            val suggested = EngineUtils.pickDefault(engines)
            engines.indexOf(suggested).coerceAtLeast(0)
        }

        val savedSecondary = prefs.getString("secondary_engine", null)
        secondaryIndex = if (savedSecondary != null) {
            engines.indexOfFirst { it.packageName == savedSecondary }.let { if (it >= 0) it + 1 else 0 }
        } else 0
    }

    private fun saveGesture(key: String, action: String) {
        val editor = prefs.edit()
        editor.putString(key, action)
        val scheme = prefs.getString("active_gesture_scheme", "A") ?: "A"
        editor.putString("scheme_${scheme}_$key", action)
        editor.apply()
    }

    private fun refreshGestureButtons() {
        val scheme = prefs.getString("active_gesture_scheme", "A") ?: "A"
        for (i in gestureKeys.indices) {
            if (i >= gestureButtons.size) return
            val (key, defaultAction) = gestureKeys[i]
            val saved = prefs.getString("scheme_${scheme}_$key", prefs.getString(key, defaultAction))
            val index = actionIds.indexOf(saved)
            if (index >= 0) {
                val label = getString(gestureLabelsRes[i])
                val actionLabel = getString(actionLabelsRes[index])
                gestureButtons[i].text = "$label: $actionLabel"
                gestureButtons[i].contentDescription = "$label: $actionLabel"
            }
        }
    }

    private fun requestCallerReadingPermissions() {
        val needed = mutableListOf<String>()
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.READ_PHONE_STATE)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALL_LOG) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.READ_CALL_LOG)
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CONTACTS) != PackageManager.PERMISSION_GRANTED) {
            needed.add(Manifest.permission.READ_CONTACTS)
        }
        if (needed.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, needed.toTypedArray(), PERMISSION_REQUEST_CALLER)
        }
    }

    private fun showUnlockDialog(onUnlocked: () -> Unit) {
        val input = EditText(this).apply { hint = getString(R.string.unlock_key_hint) }

        AlertDialog.Builder(this)
            .setTitle(getString(R.string.unlock_dialog_title))
            .setView(input)
            .setPositiveButton(getString(R.string.unlock_button)) { _, _ ->
                if (input.text.toString().trim() == DEVELOPER_UNLOCK_KEY) {
                    onUnlocked()
                } else {
                    Toast.makeText(this, getString(R.string.unlock_wrong_key), Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(getString(R.string.cancel_button), null)
            .show()
    }

    private fun openPlayStoreSearch(query: String) {
        val encoded = Uri.encode(query)
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=$query&c=apps")))
        } catch (e: Exception) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=$encoded&c=apps")))
        }
    }

    private var testEnginePackage: String? = null

    private fun testVoice() {
        val rate = (rateBar.progress + 25) / 100f
        val pitch = (pitchBar.progress + 25) / 100f

        val selectedPackage = if (engineIndex in engines.indices) engines[engineIndex].packageName else null

        if (selectedPackage != testEnginePackage || tts == null) {
            testEnginePackage = selectedPackage
            tts?.stop()
            tts?.shutdown()
            val listener = { status: Int ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.setSpeechRate(rate)
                    tts?.setPitch(pitch)
                    tts?.speak(getString(R.string.test_voice_text), TextToSpeech.QUEUE_FLUSH, null, "test")
                }
            }
            tts = if (selectedPackage != null) TextToSpeech(this, listener, selectedPackage)
            else TextToSpeech(this, listener)
        } else {
            tts?.setSpeechRate(rate)
            tts?.setPitch(pitch)
            tts?.speak(getString(R.string.test_voice_text), TextToSpeech.QUEUE_FLUSH, null, "test")
        }
    }

    override fun onDestroy() {
        ScreenTalkService.volumeKeySliderCallback = null
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
