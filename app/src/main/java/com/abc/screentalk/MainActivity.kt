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
import android.view.accessibility.AccessibilityManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

// Simpleng unang screen: status ng service, button na "On/Off," at
// button papunta sa Settings. Dito na lang ang buong settings (SettingsActivity).
class MainActivity : Activity() {

    companion object {
        private const val UPDATE_CHANNEL_ID = "abc_screentalk_updates"
        private const val UPDATE_NOTIFICATION_ID = 1001
    }

    private lateinit var prefs: android.content.SharedPreferences
    private lateinit var infoText: TextView
    private lateinit var openSettingsButton: Button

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

        infoText = TextView(this).apply { textSize = 18f }

        openSettingsButton = Button(this).apply {
            text = getString(R.string.open_settings)
            setOnClickListener { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        }

        val settingsButton = Button(this).apply {
            text = getString(R.string.settings_button)
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        }

        layout.addView(infoText)
        layout.addView(openSettingsButton)
        layout.addView(settingsButton)
        setContentView(layout)

        checkForUpdate()
    }

    private fun updateServiceStatusDisplay() {
        val isOn = isAccessibilityServiceEnabled()
        if (isOn) {
            infoText.text = getString(R.string.service_on_info)
            openSettingsButton.visibility = android.view.View.GONE
        } else {
            infoText.text = getString(R.string.main_info)
            openSettingsButton.visibility = android.view.View.VISIBLE
        }
    }

    private fun isAccessibilityServiceEnabled(): Boolean {
        val am = getSystemService(Context.ACCESSIBILITY_SERVICE) as? AccessibilityManager ?: return false
        val enabledServices = am.getEnabledAccessibilityServiceList(
            android.accessibilityservice.AccessibilityServiceInfo.FEEDBACK_ALL_MASK
        )
        return enabledServices.any {
            it.resolveInfo?.serviceInfo?.packageName == packageName &&
                it.resolveInfo?.serviceInfo?.name == ScreenTalkService::class.java.name
        }
    }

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

    private var pendingApkUrl: String? = null

    private fun checkForUpdate() {
        val currentVersion = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: PackageManager.NameNotFoundException) {
            return
        }

        UpdateChecker.check(currentVersion) { update ->
            if (update != null) {
                postUpdateNotification(update)
                if (!isFinishing) {
                    val canAutoInstall = update.apkDownloadUrl != null
                    val builder = AlertDialog.Builder(this)
                        .setTitle(getString(R.string.update_available_title))
                        .setMessage(getString(R.string.update_available_message))
                        .setNegativeButton(getString(R.string.update_later), null)

                    if (canAutoInstall) {
                        builder.setPositiveButton(getString(R.string.update_now)) { _, _ ->
                            startUpdateNow(update.apkDownloadUrl!!)
                        }
                    } else if (update.releasePageUrl != null) {
                        builder.setPositiveButton(getString(R.string.update_yes)) { _, _ ->
                            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(update.releasePageUrl)))
                        }
                    }
                    builder.show()
                }
            }
        }
    }

    // "Update Now": sinusuri muna kung pinapayagan ng user ang pag-install
    // ng app na ito bago mag-download, dahil kailangan ito ng Android.
    private fun startUpdateNow(apkUrl: String) {
        if (!ApkInstaller.canInstallPackages(this)) {
            pendingApkUrl = apkUrl
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.allow_install_title))
                .setMessage(getString(R.string.allow_install_message))
                .setPositiveButton(getString(R.string.allow_install_button)) { _, _ ->
                    val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:$packageName"))
                    startActivity(intent)
                }
                .setNegativeButton(getString(R.string.cancel_button), null)
                .show()
            return
        }
        beginDownload(apkUrl)
    }

    private fun beginDownload(apkUrl: String) {
        Toast.makeText(this, getString(R.string.update_downloading), Toast.LENGTH_SHORT).show()
        ApkInstaller.downloadAndInstall(this, apkUrl) { }
    }

    override fun onResume() {
        super.onResume()
        updateServiceStatusDisplay()

        // Kapag bumalik mula sa "Allow install from this source," ituloy
        // na ang pag-download kung pinayagan na
        val apkUrl = pendingApkUrl
        if (apkUrl != null && ApkInstaller.canInstallPackages(this)) {
            pendingApkUrl = null
            beginDownload(apkUrl)
        }
    }

    private fun postUpdateNotification(update: UpdateChecker.UpdateInfo) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val targetUrl = update.apkDownloadUrl ?: update.releasePageUrl ?: return
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(targetUrl))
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
}
