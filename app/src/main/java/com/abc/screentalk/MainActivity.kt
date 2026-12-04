package com.abc.screentalk

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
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
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity() {

    companion object {
        private const val DEVELOPER_UNLOCK_KEY = "ABCSCREENTALK2026"
        private const val UPDATE_CHANNEL_ID = "abc_screentalk_updates"
        private const val UPDATE_NOTIFICATION_ID = 1001
    }

    private lateinit var prefs: android.content.SharedPreferences
    private var tts: TextToSpeech? = null
    private var engines: List<EngineUtils.EngineEntry> = emptyList()

    private lateinit var rateBar: SeekBar
    private lateinit var pitchBar: SeekBar
    private lateinit var engineSpinner: Spinner
    private lateinit var engineNote: TextView
    private lateinit var touchExploreCheck: CheckBox
    private lateinit var developerKeyField: EditText

    private lateinit var timeAnnounceCheck: CheckBox
    private lateinit var intervalSpinner: Spinner
    private val intervalMinutesValues = listOf(5, 10, 15, 30, 45, 60)
    private val intervalLabelsRes = listOf(
        R.string.interval_5, R.string.interval_10, R.string.interval_15,
        R.string.interval_30, R.string.interval_45, R.string.interval_60
    )

    private lateinit var unlockField: EditText
    private lateinit var downloadTtsButton: Button
    private var ttsUnlocked = false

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

        createNotificationChannel()
        requestNotificationPermissionIfNeeded()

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

        // Pangunahing pamagat ng buong settings ng screen reader
        val screenReaderTitle = TextView(this).apply {
            text = getString(R.string.screen_reader_settings_title)
            textSize = 24f
            setPadding(0, 64, 0, 8)
        }

        // --- Voice settings ---
        val voiceTitle = TextView(this).apply {
            text = getString(R.string.voice_settings_title)
            textSize = 20f
            setPadding(0, 32, 0, 16)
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

        // --- Download TTS Engine (naka-lock ng developer key) ---
        val downloadTitle = TextView(this).apply {
            text = getString(R.string.download_tts_title)
            textSize = 20f
            setPadding(0, 32, 0, 8)
        }
        val downloadDesc = TextView(this).apply {
            text = getString(R.string.download_tts_desc)
            setPadding(0, 0, 0, 8)
        }
        unlockField = EditText(this).apply {
            hint = getString(R.string.unlock_key_hint)
        }
        val unlockButton = Button(this).apply {
            text = getString(R.string.unlock_button)
            setOnClickListener { tryUnlock() }
        }
        downloadTtsButton = Button(this).apply {
            text = getString(R.string.download_tts_button)
            isEnabled = false
            setOnClickListener { openPlayStoreForTts() }
        }

        // --- Touch exploration ---
        val touchTitle = TextView(this).apply {
            text = getString(R.string.touch_explore_title)
            textSize = 20f
            setPadding(0, 32, 0, 8)
        }
        val touchDesc = TextView(this).apply {
            text = getString(R.string.touch_explore_desc)
            setPadding(0, 0, 0, 8)
        }
        touchExploreCheck = CheckBox(this).apply {
            text = getString(R.string.touch_explore_title)
            isChecked = prefs.getBoolean("touch_exploration", true)
        }

        // --- Time announcement ---
        val timeTitle = TextView(this).apply {
            text = getString(R.string.time_announce_title)
            textSize = 20f
            setPadding(0, 32, 0, 8)
        }
        timeAnnounceCheck = CheckBox(this).apply {
            text = getString(R.string.time_announce_toggle)
            isChecked = prefs.getBoolean("time_announce_enabled", false)
        }
        val intervalLabel = TextView(this).apply { text = getString(R.string.time_announce_interval_label) }
        intervalSpinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                intervalLabelsRes.map { getString(it) }
            )
            val savedInterval = prefs.getInt("time_announce_interval", 30)
            val idx = intervalMinutesValues.indexOf(savedInterval)
            if (idx >= 0) setSelection(idx)
        }

        // --- Gesture settings ---
        val gestureTitle = TextView(this).apply {
            text = getString(R.string.gesture_settings_title)
            textSize = 20f
            setPadding(0, 32, 0, 16)
        }

        // --- Developer API key (para sa online features sa hinaharap) ---
        val devKeyLabel = TextView(this).apply {
            text = getString(R.string.developer_key_label)
            textSize = 20f
            setPadding(0, 32, 0, 8)
        }
        developerKeyField = EditText(this).apply {
            hint = getString(R.string.developer_key_hint)
            setText(prefs.getString("developer_api_key", ""))
        }

        layout.addView(info)
        layout.addView(openSettingsButton)
        layout.addView(aboutButton)
        layout.addView(whatsNewButton)
        layout.addView(screenReaderTitle)

        layout.addView(voiceTitle)
        layout.addView(rateLabel)
        layout.addView(rateBar)
        layout.addView(pitchLabel)
        layout.addView(pitchBar)
        layout.addView(engineLabel)
        layout.addView(engineSpinner)
        layout.addView(engineNote)
        layout.addView(testButton)

        layout.addView(downloadTitle)
        layout.addView(downloadDesc)
        layout.addView(unlockField)
        layout.addView(unlockButton)
        layout.addView(downloadTtsButton)

        layout.addView(touchTitle)
        layout.addView(touchDesc)
        layout.addView(touchExploreCheck)

        layout.addView(timeTitle)
        layout.addView(timeAnnounceCheck)
        layout.addView(intervalLabel)
        layout.addView(intervalSpinner)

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

    private fun tryUnlock() {
        if (unlockField.text.toString().trim() == DEVELOPER_UNLOCK_KEY) {
            ttsUnlocked = true
            downloadTtsButton.isEnabled = true
            Toast.makeText(this, getString(R.string.unlock_success), Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, getString(R.string.unlock_wrong_key), Toast.LENGTH_SHORT).show()
        }
    }

    private fun openPlayStoreForTts() {
        if (!ttsUnlocked) return
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("market://search?q=text to speech&c=apps")))
        } catch (e: Exception) {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/search?q=text%20to%20speech&c=apps")))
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
    }

    // ---------------------------------------------------------------
    // Pag-check ng update, at pagpapadala ng notification
    // ---------------------------------------------------------------

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                UPDATE_CHANNEL_ID,
                getString(R.string.update_notification_channel),
                NotificationManager.IMPORTANCE_DEFAULT
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager?.createNotificationChannel(channel)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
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
            if (newVersion != null && downloadUrl != null) {
                postUpdateNotification(downloadUrl)
                if (!isFinishing) {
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
    }

    private fun postUpdateNotification(downloadUrl: String) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(downloadUrl))
        val pendingIntent = PendingIntent.getActivity(
            this, 0, intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, UPDATE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle(getString(R.string.update_notification_title))
            .setContentText(getString(R.string.update_notification_text))
            .setContentIntent(pendingIntent)
            .setAutoCancel(true)
            .build()

        val manager = getSystemService(NotificationManager::class.java)
        manager?.notify(UPDATE_NOTIFICATION_ID, notification)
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

        editor.putBoolean("time_announce_enabled", timeAnnounceCheck.isChecked)
        val intervalIdx = intervalSpinner.selectedItemPosition
        if (intervalIdx in intervalMinutesValues.indices) {
            editor.putInt("time_announce_interval", intervalMinutesValues[intervalIdx])
        }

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
