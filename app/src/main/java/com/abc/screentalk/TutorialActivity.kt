package com.abc.screentalk

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

// Maikling walkthrough na ipinapakita lang sa unang beses na bubuksan ang app
class TutorialActivity : Activity() {

    private val titles = intArrayOf(
        R.string.tutorial_title_1,
        R.string.tutorial_title_2,
        R.string.tutorial_title_3,
        R.string.tutorial_title_4
    )
    private val bodies = intArrayOf(
        R.string.tutorial_body_1,
        R.string.tutorial_body_2,
        R.string.tutorial_body_3,
        R.string.tutorial_body_4
    )

    private var step = 0

    private lateinit var titleView: TextView
    private lateinit var bodyView: TextView
    private lateinit var nextButton: Button

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 48, 48, 48)
        }

        titleView = TextView(this).apply { textSize = 22f }
        bodyView = TextView(this).apply {
            textSize = 18f
            setPadding(0, 32, 0, 32)
        }

        val skipButton = Button(this).apply {
            text = getString(R.string.tutorial_skip)
            setOnClickListener { finishTutorial() }
        }

        nextButton = Button(this).apply {
            setOnClickListener { goNext() }
        }

        layout.addView(titleView)
        layout.addView(bodyView)
        layout.addView(nextButton)
        layout.addView(skipButton)
        setContentView(layout)

        showStep()
    }

    private fun showStep() {
        titleView.text = getString(titles[step])
        bodyView.text = getString(bodies[step])
        nextButton.text = if (step == titles.size - 1) {
            getString(R.string.tutorial_done)
        } else {
            getString(R.string.tutorial_next)
        }
        // Ipabasa agad ng screen reader ang bagong pamagat
        titleView.requestFocus()
        titleView.sendAccessibilityEvent(android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED)
    }

    private fun goNext() {
        if (step < titles.size - 1) {
            step++
            showStep()
        } else {
            finishTutorial()
        }
    }

    private fun finishTutorial() {
        val prefs = getSharedPreferences("abc_screentalk_settings", Context.MODE_PRIVATE)
        val alreadyDone = prefs.getBoolean("tutorial_done", false)
        prefs.edit().putBoolean("tutorial_done", true).apply()

        // Pagkatapos ng tutorial sa unang beses, dumeretso sa Accessibility
        // settings para mas madali itong ma-on agad. Sa mga susunod na beses
        // (halimbawa, kapag binuksan muli ang tutorial mula sa "Setup Wizard"
        // sa Settings), hindi na ito awtomatikong gagawin.
        startActivity(Intent(this, MainActivity::class.java))
        if (!alreadyDone) {
            startActivity(Intent(android.provider.Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
        finish()
    }
}
