package com.abc.screentalk

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class AboutActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        val title = TextView(this).apply {
            text = getString(R.string.about_title)
            textSize = 22f
        }

        val versionName = try {
            packageManager.getPackageInfo(packageName, 0).versionName
        } catch (e: PackageManager.NameNotFoundException) {
            "?"
        }

        val version = TextView(this).apply {
            text = "${getString(R.string.about_version_prefix)} $versionName"
            textSize = 16f
            setPadding(0, 24, 0, 8)
        }

        val developer = TextView(this).apply {
            text = getString(R.string.about_developer)
            textSize = 16f
            setPadding(0, 8, 0, 24)
        }

        val backButton = Button(this).apply {
            text = getString(R.string.back_button)
            setOnClickListener { finish() }
        }

        layout.addView(title)
        layout.addView(version)
        layout.addView(developer)
        layout.addView(backButton)
        setContentView(layout)
    }
}
