package com.abc.screentalk

import android.app.Activity
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

class WhatsNewActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val outer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        val title = TextView(this).apply {
            text = getString(R.string.whats_new_title)
            textSize = 22f
        }

        val scroll = ScrollView(this)
        val content = TextView(this).apply {
            text = getString(R.string.whats_new_content)
            textSize = 16f
            setPadding(0, 24, 0, 24)
        }
        scroll.addView(content)

        val backButton = Button(this).apply {
            text = getString(R.string.back_button)
            setOnClickListener { finish() }
        }

        outer.addView(title)
        outer.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        outer.addView(backButton)
        setContentView(outer)
    }
}
