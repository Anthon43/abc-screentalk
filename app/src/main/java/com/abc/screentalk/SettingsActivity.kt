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
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

// Dito na nilipat ang buong settings ng screen reader, para ang unang
// screen (MainActivity) ay manatiling simple: On/Off at Settings na lang.
class SettingsActivity : Activity() {

    companion object {
        private const val DEVELOPER_UNLOCK_KEY = "ABCSCREENTALK2026"
        private const val PERMISSION_REQUEST_CALLER = 2
    }

    private lateinit var prefs: android.content.SharedPreferences
    private var tts: TextToSpeech? = null
    private var engines: List<EngineUtils.EngineEntry> = emptyList()

    // General
    private lateinit var allowElementsCheck: CheckBox
    private lateinit var autoReadNotifCheck: CheckBox
    private lateinit var invertGesturesCheck: CheckBox
    private lateinit var useCustomGesturesCheck: CheckBox
    private lateinit var gestureSchemeSpinner: Spinner
    private val schemeIds = listOf("A", "B", "C")

    // Voice
    private lateinit var rateBar: SeekBar
    private lateinit var pitchBar: SeekBar
    private lateinit var engineSpinner: Spinner
    private lateinit var engineNote: TextView
    private lateinit var secondaryEngineSpinner: Spinner
    private val sliderStep = 5
    private var focusedSlider: SeekBar? = null

    // Touch / feedback
    private lateinit var touchExploreCheck: CheckBox
    private lateinit var feedbackSoundCheck: CheckBox
    private lateinit var feedbackVolumeBar: SeekBar
    private lateinit var soundSchemeSpinner: Spinner
    private val soundSchemeIds = listOf("classic", "soft", "chime")

    // Reading settings
    private lateinit var readEmojiCheck: CheckBox
    private lateinit var wordExclusionsField: EditText
    private lateinit var symbolHandlingSpinner: Spinner
    private val symbolModeIds = listOf("none", "some", "all")
    private lateinit var granularitySpinner: Spinner
    private val granularityIds = listOf("character", "word", "line", "sentence", "paragraph")
    private lateinit var numberReadingSpinner: Spinner
    private val numberModeIds = listOf("normal", "digits", "pairs")

    // Time announcement
    private lateinit var timeAnnounceCheck: CheckBox
    private lateinit var intervalSpinner: Spinner
    private val intervalMinutesValues = listOf(5, 10, 15, 30, 45, 60)
    private val intervalLabelsRes = listOf(
        R.string.interval_5, R.string.interval_10, R.string.interval_15,
        R.string.interval_30, R.string.interval_45, R.string.interval_60
    )

    // Caller reading
    private lateinit var callerReadingCheck: CheckBox

    private lateinit var developerKeyField: EditText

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
    private val gestureSpinners = mutableListOf<Spinner>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = getSharedPreferences("abc_screentalk_settings", Context.MODE_PRIVATE)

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

        allowElementsCheck = CheckBox(this).apply {
            text = getString(R.string.allow_elements_reading_toggle)
            isChecked = prefs.getBoolean("elements_reading_enabled", true)
        }
        autoReadNotifCheck = CheckBox(this).apply {
            text = getString(R.string.auto_read_notifications_toggle)
            isChecked = prefs.getBoolean("auto_read_notifications", true)
        }
        invertGesturesCheck = CheckBox(this).apply {
            text = getString(R.string.invert_gestures_toggle)
            isChecked = prefs.getBoolean("invert_gestures", false)
        }
        useCustomGesturesCheck = CheckBox(this).apply {
            text = getString(R.string.use_custom_gestures_toggle)
            isChecked = prefs.getBoolean("use_custom_gestures", true)
        }

        val schemeLabel = TextView(this).apply { text = getString(R.string.gesture_scheme_label) }
        gestureSchemeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf(getString(R.string.scheme_a), getString(R.string.scheme_b), getString(R.string.scheme_c))
            )
            val saved = prefs.getString("active_gesture_scheme", "A") ?: "A"
            val idx = schemeIds.indexOf(saved)
            if (idx >= 0) setSelection(idx)
        }
        val saveSchemeButton = Button(this).apply {
            text = getString(R.string.save_to_scheme_button)
            setOnClickListener { saveCurrentGesturesToScheme() }
        }

        // ============== VOICE SETTINGS ==============
        val voiceTitle = sectionTitle(getString(R.string.voice_settings_title))
        val rateLabel = TextView(this).apply { text = getString(R.string.speech_rate_label) }
        val rateValueField = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(((prefs.getFloat("rate", 1.0f) * 100).toInt()).toString())
            setSingleLine(true)
        }
        rateBar = SeekBar(this).apply {
            max = 275
            progress = (prefs.getFloat("rate", 1.0f) * 100).toInt() - 25
            isFocusable = true
            contentDescription = getString(R.string.speech_rate_label)
        }
        val rateRow = sliderAdjustRow(rateBar, getString(R.string.speech_rate_label), rateValueField)

        val pitchLabel = TextView(this).apply { text = getString(R.string.pitch_label) }
        val pitchValueField = EditText(this).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
            setText(((prefs.getFloat("pitch", 1.0f) * 100).toInt()).toString())
            setSingleLine(true)
        }
        pitchBar = SeekBar(this).apply {
            max = 275
            progress = (prefs.getFloat("pitch", 1.0f) * 100).toInt() - 25
            isFocusable = true
            contentDescription = getString(R.string.pitch_label)
        }
        val pitchRow = sliderAdjustRow(pitchBar, getString(R.string.pitch_label), pitchValueField)

        val engineLabel = TextView(this).apply { text = getString(R.string.engine_label) }
        engineSpinner = Spinner(this)
        engineNote = TextView(this).apply { textSize = 14f; setPadding(0, 4, 0, 8) }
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
        secondaryEngineSpinner = Spinner(this)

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
        touchExploreCheck = CheckBox(this).apply {
            text = getString(R.string.touch_explore_title)
            isChecked = prefs.getBoolean("touch_exploration", true)
        }

        // ============== READING SETTINGS ==============
        val readingTitle = sectionTitle(getString(R.string.reading_settings_title))
        readEmojiCheck = CheckBox(this).apply {
            text = getString(R.string.read_emoji_toggle)
            isChecked = prefs.getBoolean("read_emoji", true)
        }
        val exclusionsLabel = TextView(this).apply { text = getString(R.string.word_exclusions_label) }
        wordExclusionsField = EditText(this).apply {
            hint = getString(R.string.word_exclusions_hint)
            setText(prefs.getString("word_exclusions", ""))
        }
        val symbolLabel = TextView(this).apply { text = getString(R.string.symbol_handling_label) }
        symbolHandlingSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf(getString(R.string.symbol_none), getString(R.string.symbol_some), getString(R.string.symbol_all))
            )
            val saved = prefs.getString("symbol_handling", "some") ?: "some"
            val idx = symbolModeIds.indexOf(saved)
            if (idx >= 0) setSelection(idx)
        }
        val granularityLabel = TextView(this).apply { text = getString(R.string.granularity_label) }
        granularitySpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf(
                    getString(R.string.granularity_character), getString(R.string.granularity_word),
                    getString(R.string.granularity_line), getString(R.string.granularity_sentence),
                    getString(R.string.granularity_paragraph)
                )
            )
            val saved = prefs.getString("reading_granularity", "word") ?: "word"
            val idx = granularityIds.indexOf(saved)
            if (idx >= 0) setSelection(idx)
        }
        val numberLabel = TextView(this).apply { text = getString(R.string.number_reading_label) }
        numberReadingSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf(getString(R.string.number_normal), getString(R.string.number_digits), getString(R.string.number_pairs))
            )
            val saved = prefs.getString("number_reading_mode", "normal") ?: "normal"
            val idx = numberModeIds.indexOf(saved)
            if (idx >= 0) setSelection(idx)
        }

        // ============== FEEDBACK SETTINGS ==============
        val feedbackTitle = sectionTitle(getString(R.string.feedback_settings_title))
        feedbackSoundCheck = CheckBox(this).apply {
            text = getString(R.string.feedback_sound_toggle)
            isChecked = prefs.getBoolean("feedback_sound", false)
        }
        val feedbackVolumeLabel = TextView(this).apply { text = getString(R.string.feedback_volume_label) }
        feedbackVolumeBar = SeekBar(this).apply {
            max = 100
            progress = prefs.getInt("feedback_volume", 60)
        }
        val soundSchemeLabel = TextView(this).apply { text = getString(R.string.sound_scheme_label) }
        soundSchemeSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                listOf(getString(R.string.sound_scheme_classic), getString(R.string.sound_scheme_soft), getString(R.string.sound_scheme_chime))
            )
            val saved = prefs.getString("sound_scheme", "classic") ?: "classic"
            val idx = soundSchemeIds.indexOf(saved)
            if (idx >= 0) setSelection(idx)
        }

        // ============== TIME ANNOUNCEMENT ==============
        val timeTitle = sectionTitle(getString(R.string.time_announce_title))
        timeAnnounceCheck = CheckBox(this).apply {
            text = getString(R.string.time_announce_toggle)
            isChecked = prefs.getBoolean("time_announce_enabled", false)
        }
        val intervalLabel = TextView(this).apply { text = getString(R.string.time_announce_interval_label) }
        intervalSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item,
                intervalLabelsRes.map { getString(it) }
            )
            val savedInterval = prefs.getInt("time_announce_interval", 30)
            val idx = intervalMinutesValues.indexOf(savedInterval)
            if (idx >= 0) setSelection(idx)
        }

        // ============== CALLER READING ==============
        val callerTitle = sectionTitle(getString(R.string.caller_reading_title))
        val callerDesc = TextView(this).apply {
            text = getString(R.string.caller_reading_desc)
            setPadding(0, 0, 0, 8)
        }
        callerReadingCheck = CheckBox(this).apply {
            text = getString(R.string.caller_reading_toggle)
            isChecked = prefs.getBoolean("caller_reading_enabled", false)
            setOnCheckedChangeListener { _, checked ->
                if (checked) requestCallerReadingPermissions()
            }
        }

        // ============== GESTURE SETTINGS ==============
        val gestureTitle = sectionTitle(getString(R.string.gesture_settings_title))

        // ============== DEVELOPER KEY (for future online features) ==============
        val devKeyLabel = sectionTitle(getString(R.string.developer_key_label))
        developerKeyField = EditText(this).apply {
            hint = getString(R.string.developer_key_hint)
            setText(prefs.getString("developer_api_key", ""))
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
        content.addView(useCustomGesturesCheck)
        content.addView(schemeLabel)
        content.addView(gestureSchemeSpinner)
        content.addView(saveSchemeButton)

        content.addView(voiceTitle)
        content.addView(rateLabel)
        content.addView(rateRow)
        content.addView(pitchLabel)
        content.addView(pitchRow)
        content.addView(engineLabel)
        content.addView(engineSpinner)
        content.addView(engineNote)
        content.addView(testButton)
        content.addView(secondaryEngineLabel)
        content.addView(secondaryEngineDesc)
        content.addView(secondaryEngineSpinner)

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
        content.addView(symbolLabel)
        content.addView(symbolHandlingSpinner)
        content.addView(granularityLabel)
        content.addView(granularitySpinner)
        content.addView(numberLabel)
        content.addView(numberReadingSpinner)

        content.addView(feedbackTitle)
        content.addView(feedbackSoundCheck)
        content.addView(feedbackVolumeLabel)
        content.addView(feedbackVolumeBar)
        content.addView(soundSchemeLabel)
        content.addView(soundSchemeSpinner)

        content.addView(timeTitle)
        content.addView(timeAnnounceCheck)
        content.addView(intervalLabel)
        content.addView(intervalSpinner)

        content.addView(callerTitle)
        content.addView(callerDesc)
        content.addView(callerReadingCheck)

        content.addView(gestureTitle)

        val actionLabels = actionLabelsRes.map { getString(it) }
        for (i in gestureKeys.indices) {
            val (key, defaultAction) = gestureKeys[i]
            val label = TextView(this).apply { text = getString(gestureLabelsRes[i]) }
            val spinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@SettingsActivity, android.R.layout.simple_spinner_dropdown_item, actionLabels)
            }
            val savedAction = prefs.getString(key, defaultAction)
            val savedIndex = actionIds.indexOf(savedAction)
            if (savedIndex >= 0) spinner.setSelection(savedIndex)

            content.addView(label)
            content.addView(spinner)
            gestureSpinners.add(spinner)
        }

        content.addView(devKeyLabel)
        content.addView(developerKeyField)

        val saveButton = Button(this).apply {
            text = getString(R.string.save_settings)
            setOnClickListener { saveSettings() }
        }
        content.addView(saveButton)

        val scrollView = ScrollView(this).apply { addView(content) }
        setContentView(scrollView)

        loadEngines()
        tts = TextToSpeech(this) { }

        // Volume key: i-adjust ang focused (o rate) slider, 5% bawat pindot.
        ScreenTalkService.volumeKeySliderCallback = { delta ->
            runOnUiThread {
                val target = focusedSlider ?: rateBar
                adjustSlider(target, delta)
            }
        }
    }

    private fun sectionTitle(text: String): TextView {
        return TextView(this).apply {
            this.text = text
            textSize = 20f
            setPadding(0, 32, 0, 8)
        }
    }

    private fun sliderAdjustRow(slider: SeekBar, label: String, valueField: EditText): LinearLayout {
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val minusButton = Button(this).apply {
            text = "-"
            contentDescription = getString(R.string.slider_decrease)
            setOnClickListener { adjustSlider(slider, -sliderStep) }
        }
        val plusButton = Button(this).apply {
            text = "+"
            contentDescription = getString(R.string.slider_increase)
            setOnClickListener { adjustSlider(slider, sliderStep) }
        }

        slider.contentDescription = label
        slider.isFocusable = true
        slider.isFocusableInTouchMode = true

        // Subaybayan ang accessibility-focused na slider para sa volume key.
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

        // I-sync ang slider at ang numeric na field.
        slider.setOnSeekBarChangeListener(object : android.widget.SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: android.widget.SeekBar, progress: Int, fromUser: Boolean) {
                val percent = progress + 25
                slider.contentDescription = "$label, $percent%"
                if (valueField.text.toString() != percent.toString()) {
                    valueField.setText(percent.toString())
                }
                // Ang anunsyo ay ginagawa sa interaction point (buttons/numeric/drag)
                // para hindi mag-double kapag volume key ang nag-trigger.
            }
            override fun onStartTrackingTouch(sb: android.widget.SeekBar) {}
            override fun onStopTrackingTouch(sb: android.widget.SeekBar) {
                val p = sb.progress + 25
                slider.announceForAccessibility("$p%")
                ScreenTalkService.announcePercent(p)
            }
        })

        // Pag-commit ng numeric na input, i-apply sa slider.
        val applyInput = {
            val typed = valueField.text.toString().toIntOrNull()
            if (typed != null) {
                val clamped = typed.coerceIn(25, 300)
                slider.progress = clamped - 25
                valueField.setText(clamped.toString())
                slider.announceForAccessibility("$clamped%")
                ScreenTalkService.announcePercent(clamped)
            } else {
                valueField.setText((slider.progress + 25).toString())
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
        val newValue = (slider.progress + delta).coerceIn(0, slider.max)
        slider.progress = newValue
        val percent = newValue + 25
        slider.announceForAccessibility("$percent%")
        ScreenTalkService.announcePercent(percent)
    }



    private fun saveCurrentGesturesToScheme() {
        val schemeIdx = gestureSchemeSpinner.selectedItemPosition
        if (schemeIdx !in schemeIds.indices) return
        val scheme = schemeIds[schemeIdx]

        val editor = prefs.edit()
        for (i in gestureKeys.indices) {
            val (key, _) = gestureKeys[i]
            val selected = gestureSpinners[i].selectedItemPosition
            if (selected in actionIds.indices) {
                editor.putString("scheme_${scheme}_$key", actionIds[selected])
            }
        }
        editor.putString("active_gesture_scheme", scheme)
        editor.apply()
        Toast.makeText(this, getString(R.string.scheme_saved), Toast.LENGTH_SHORT).show()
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

    private fun loadEngines() {
        engines = EngineUtils.listEngines(packageManager)
        val names = engines.map { it.label }.toMutableList()
        if (names.isEmpty()) names.add("Default")

        engineSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, names)

        val savedEngine = prefs.getString("engine", null)
        if (savedEngine != null) {
            val savedIndex = engines.indexOfFirst { it.packageName == savedEngine }
            if (savedIndex >= 0) engineSpinner.setSelection(savedIndex)
        } else {
            val suggested = EngineUtils.pickDefault(engines)
            val suggestedIndex = engines.indexOf(suggested)
            if (suggestedIndex >= 0) engineSpinner.setSelection(suggestedIndex)

            val onlyGoogle = engines.size <= 1 || engines.all { it.packageName.contains("google", ignoreCase = true) }
            engineNote.text = if (onlyGoogle) {
                getString(R.string.engine_note_google_only)
            } else {
                getString(R.string.engine_note_auto_selected)
            }
        }

        val secondaryNames = mutableListOf(getString(R.string.secondary_engine_none))
        secondaryNames.addAll(engines.map { it.label })
        secondaryEngineSpinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, secondaryNames)

        val savedSecondary = prefs.getString("secondary_engine", null)
        if (savedSecondary != null) {
            val idx = engines.indexOfFirst { it.packageName == savedSecondary }
            if (idx >= 0) secondaryEngineSpinner.setSelection(idx + 1)
        } else {
            secondaryEngineSpinner.setSelection(0)
        }
    }

    private var testEnginePackage: String? = null

    private fun testVoice() {
        val rate = (rateBar.progress + 25) / 100f
        val pitch = (pitchBar.progress + 25) / 100f

        val selectedIndex = engineSpinner.selectedItemPosition
        val selectedPackage = if (selectedIndex in engines.indices) engines[selectedIndex].packageName else null

        if (selectedPackage != testEnginePackage || tts == null) {
            testEnginePackage = selectedPackage
            tts?.stop()
            tts?.shutdown()
            tts = if (selectedPackage != null) {
                TextToSpeech(this, { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        tts?.setSpeechRate(rate)
                        tts?.setPitch(pitch)
                        tts?.speak(getString(R.string.test_voice_text), TextToSpeech.QUEUE_FLUSH, null, "test")
                    }
                }, selectedPackage)
            } else {
                TextToSpeech(this) { status ->
                    if (status == TextToSpeech.SUCCESS) {
                        tts?.setSpeechRate(rate)
                        tts?.setPitch(pitch)
                        tts?.speak(getString(R.string.test_voice_text), TextToSpeech.QUEUE_FLUSH, null, "test")
                    }
                }
            }
        } else {
            tts?.setSpeechRate(rate)
            tts?.setPitch(pitch)
            tts?.speak(getString(R.string.test_voice_text), TextToSpeech.QUEUE_FLUSH, null, "test")
        }
    }

    private fun saveSettings() {
        val rate = (rateBar.progress + 25) / 100f
        val pitch = (pitchBar.progress + 25) / 100f
        val editor = prefs.edit()

        editor.putFloat("rate", rate)
        editor.putFloat("pitch", pitch)
        editor.putString("developer_api_key", developerKeyField.text.toString())

        editor.putBoolean("elements_reading_enabled", allowElementsCheck.isChecked)
        editor.putBoolean("auto_read_notifications", autoReadNotifCheck.isChecked)
        editor.putBoolean("invert_gestures", invertGesturesCheck.isChecked)
        editor.putBoolean("use_custom_gestures", useCustomGesturesCheck.isChecked)
        val schemeIdx = gestureSchemeSpinner.selectedItemPosition
        if (schemeIdx in schemeIds.indices) {
            editor.putString("active_gesture_scheme", schemeIds[schemeIdx])
        }

        editor.putBoolean("touch_exploration", touchExploreCheck.isChecked)
        editor.putBoolean("feedback_sound", feedbackSoundCheck.isChecked)
        editor.putInt("feedback_volume", feedbackVolumeBar.progress)
        val soundSchemeIdx = soundSchemeSpinner.selectedItemPosition
        if (soundSchemeIdx in soundSchemeIds.indices) editor.putString("sound_scheme", soundSchemeIds[soundSchemeIdx])

        editor.putBoolean("read_emoji", readEmojiCheck.isChecked)
        editor.putString("word_exclusions", wordExclusionsField.text.toString())
        val symbolIdx = symbolHandlingSpinner.selectedItemPosition
        if (symbolIdx in symbolModeIds.indices) editor.putString("symbol_handling", symbolModeIds[symbolIdx])
        val granIdx = granularitySpinner.selectedItemPosition
        if (granIdx in granularityIds.indices) editor.putString("reading_granularity", granularityIds[granIdx])
        val numIdx = numberReadingSpinner.selectedItemPosition
        if (numIdx in numberModeIds.indices) editor.putString("number_reading_mode", numberModeIds[numIdx])

        editor.putBoolean("time_announce_enabled", timeAnnounceCheck.isChecked)
        val intervalIdx = intervalSpinner.selectedItemPosition
        if (intervalIdx in intervalMinutesValues.indices) {
            editor.putInt("time_announce_interval", intervalMinutesValues[intervalIdx])
        }

        editor.putBoolean("caller_reading_enabled", callerReadingCheck.isChecked)

        val selectedIndex = engineSpinner.selectedItemPosition
        if (selectedIndex >= 0 && selectedIndex < engines.size) {
            editor.putString("engine", engines[selectedIndex].packageName)
        }

        val secondaryIndex = secondaryEngineSpinner.selectedItemPosition
        if (secondaryIndex == 0) {
            editor.remove("secondary_engine")
        } else if (secondaryIndex - 1 in engines.indices) {
            editor.putString("secondary_engine", engines[secondaryIndex - 1].packageName)
        }

        for (i in gestureKeys.indices) {
            val (key, _) = gestureKeys[i]
            val selected = gestureSpinners[i].selectedItemPosition
            if (selected in actionIds.indices) {
                editor.putString(key, actionIds[selected])
            }
        }

        editor.apply()
        engineNote.text = ""
        Toast.makeText(this, getString(R.string.saved_message), Toast.LENGTH_SHORT).show()
    }

    override fun onDestroy() {
        ScreenTalkService.volumeKeySliderCallback = null
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
