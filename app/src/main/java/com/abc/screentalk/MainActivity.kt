package com.abc.screentalk

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.speech.tts.TextToSpeech
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {

    private lateinit var prefs: android.content.SharedPreferences
    private var tts: TextToSpeech? = null
    private var engines: List<EngineUtils.EngineEntry> = emptyList()

    private lateinit var rateBar: SeekBar
    private lateinit var pitchBar: SeekBar
    private lateinit var engineSpinner: Spinner
    private lateinit var engineNote: TextView
    private lateinit var touchExploreCheck: CheckBox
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

        if (!prefs.getBoolean("tutorial_done", false)) {
            startActivity(Intent(this, TutorialActivity::class.java))
            finish()
            return
        }

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        val info = TextView(this).apply {
            text = getString(R.string.main_info)
            textSize = 18f
        }

        val openSettingsButton = Button(this).apply {
            text = getString(R.string.open_settings)
            setOnClickListener {
                startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            }
        }

        val aboutButton = Button(this).apply {
            text = getString(R.string.about_button)
            setOnClickListener { startActivity(Intent(this@MainActivity, AboutActivity::class.java)) }
        }

        val whatsNewButton = Button(this).apply {
            text = getString(R.string.whats_new_button)
            setOnClickListener { startActivity(Intent(this@MainActivity, WhatsNewActivity::class.java)) }
        }

        val voiceTitle = TextView(this).apply {
            text = getString(R.string.voice_settings_title)
            textSize = 20f
            setPadding(0, 48, 0, 16)
        }
        val rateLabel = TextView(this).apply { text = getString(R.string.speech_rate_label) }
        rateBar = SeekBar(this).apply {
            max = 275
            progress = (prefs.getFloat("rate", 1.0f) * 100).toInt() - 25
        }
        val pitchLabel = TextView(this).apply { text = getString(R.string.pitch_label) }
        pitchBar = SeekBar(this).apply {
            max = 275
            progress = (prefs.getFloat("pitch", 1.0f) * 100).toInt() - 25
        }
        val engineLabel = TextView(this).apply { text = getString(R.string.engine_label) }
        engineSpinner = Spinner(this)
        engineNote = TextView(this).apply {
            textSize = 14f
            setPadding(0, 4, 0, 8)
        }
        val testButton = Button(this).apply {
            text = getString(R.string.test_voice)
            setOnClickListener { testVoice() }
        }

        val touchTitle = TextView(this).apply {
            text = getString(R.string.touch_explore_title)
            textSize = 20f
            setPadding(0, 48, 0, 8)
        }
        val touchDesc = TextView(this).apply {
            text = getString(R.string.touch_explore_desc)
            setPadding(0, 0, 0, 8)
        }
        touchExploreCheck = CheckBox(this).apply {
            text = getString(R.string.touch_explore_title)
            isChecked = prefs.getBoolean("touch_exploration", true)
        }

        val gestureTitle = TextView(this).apply {
            text = getString(R.string.gesture_settings_title)
            textSize = 20f
            setPadding(0, 48, 0, 16)
        }

        val devKeyLabel = TextView(this).apply {
            text = getString(R.string.developer_key_label)
            textSize = 20f
            setPadding(0, 48, 0, 8)
        }
        developerKeyField = EditText(this).apply {
            hint = getString(R.string.developer_key_hint)
            setText(prefs.getString("developer_api_key", ""))
        }

        layout.addView(info)
        layout.addView(openSettingsButton)
        layout.addView(aboutButton)
        layout.addView(whatsNewButton)
        layout.addView(voiceTitle)
        layout.addView(rateLabel)
        layout.addView(rateBar)
        layout.addView(pitchLabel)
        layout.addView(pitchBar)
        layout.addView(engineLabel)
        layout.addView(engineSpinner)
        layout.addView(engineNote)
        layout.addView(testButton)
        layout.addView(touchTitle)
        layout.addView(touchDesc)
        layout.addView(touchExploreCheck)
        layout.addView(gestureTitle)

        val actionLabels = actionLabelsRes.map { getString(it) }
        for (i in gestureKeys.indices) {
            val (key, defaultAction) = gestureKeys[i]
            val label = TextView(this).apply { text = getString(gestureLabelsRes[i]) }
            val spinner = Spinner(this).apply {
                adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_dropdown_item, actionLabels)
            }
            val savedAction = prefs.getString(key, defaultAction)
            val savedIndex = actionIds.indexOf(savedAction)
            if (savedIndex >= 0) spinner.setSelection(savedIndex)

            layout.addView(label)
            layout.addView(spinner)
            gestureSpinners.add(spinner)
        }

        layout.addView(devKeyLabel)
        layout.addView(developerKeyField)

        val saveButton = Button(this).apply {
            text = getString(R.string.save_settings)
            setOnClickListener { saveSettings() }
        }
        layout.addView(saveButton)

        setContentView(layout)

        loadEngines()
        tts = TextToSpeech(this) { }

        checkForUpdate()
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
    }

    private fun checkForUpdate() {
        val currentVersion = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: PackageManager.NameNotFoundException) {
            return
        }

        UpdateChecker.check(currentVersion) { newVersion, downloadUrl ->
            if (newVersion != null && downloadUrl != null && !isFinishing) {
                AlertDialog.Builder(this)
                    .setTitle(getString(R.string.update_available_title))
                    .setMessage(getString(R.string.update_available_message))
                    .setPositiveButton(getString(R.string.update_yes)) { _, _ ->
                        startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl)))
                    }
                    .setNegativeButton(getString(R.string.update_later), null)
                    .show()
            }
        }
    }

    private fun testVoice() {
        val rate = (rateBar.progress + 25) / 100f
        val pitch = (pitchBar.progress + 25) / 100f
        tts?.setSpeechRate(rate)
        tts?.setPitch(pitch)
        tts?.speak(getString(R.string.test_voice_text), TextToSpeech.QUEUE_FLUSH, null, "test")
    }

    private fun saveSettings() {
        val rate = (rateBar.progress + 25) / 100f
        val pitch = (pitchBar.progress + 25) / 100f
        val editor = prefs.edit()
        editor.putFloat("rate", rate)
        editor.putFloat("pitch", pitch)
        editor.putBoolean("touch_exploration", touchExploreCheck.isChecked)
        editor.putString("developer_api_key", developerKeyField.text.toString())

        val selectedIndex = engineSpinner.selectedItemPosition
        if (selectedIndex >= 0 && selectedIndex < engines.size) {
            editor.putString("engine", engines[selectedIndex].packageName)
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
        tts?.stop()
        tts?.shutdown()
        super.onDestroy()
    }
}
