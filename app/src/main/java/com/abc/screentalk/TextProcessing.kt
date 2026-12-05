package com.abc.screentalk

import android.content.Context

// Pinoproseso ang tekstong babasahin: pag-alis ng mga salitang excluded,
// paraan ng pagbasa ng simbolo, pagbasa ng numero, at pagtukoy ng emoji
object TextProcessing {

    fun process(context: Context, prefs: android.content.SharedPreferences, raw: String): String {
        if (raw.isBlank()) return raw

        var text = raw

        text = applyWordExclusions(prefs, text)
        text = applyEmoji(prefs, text)
        text = applyNumberReading(prefs, text)
        text = applySymbolHandling(prefs, text)

        return text
    }

    // Inaalis ang mga salitang nais laktawan ng user (comma-separated sa settings)
    private fun applyWordExclusions(prefs: android.content.SharedPreferences, text: String): String {
        val raw = prefs.getString("word_exclusions", "") ?: ""
        if (raw.isBlank()) return text

        val excluded = raw.split(",").map { it.trim() }.filter { it.isNotBlank() }
        if (excluded.isEmpty()) return text

        var result = text
        for (word in excluded) {
            result = result.replace(Regex("(?i)\\b${Regex.escape(word)}\\b"), "")
        }
        return result.replace(Regex("\\s+"), " ").trim()
    }

    // Binabanggit ang salitang "emoji" kapag may nakitang emoji sa teksto
    private fun applyEmoji(prefs: android.content.SharedPreferences, text: String): String {
        val enabled = prefs.getBoolean("read_emoji", true)
        if (!enabled) return text

        val sb = StringBuilder()
        var i = 0
        while (i < text.length) {
            val codePoint = text.codePointAt(i)
            val charCount = Character.charCount(codePoint)
            if (isEmojiCodePoint(codePoint)) {
                sb.append(" emoji ")
            } else {
                sb.appendCodePoint(codePoint)
            }
            i += charCount
        }
        return sb.toString()
    }

    private fun isEmojiCodePoint(cp: Int): Boolean {
        return (cp in 0x1F300..0x1FAFF) || (cp in 0x2600..0x27BF) || (cp in 0x1F1E6..0x1F1FF)
    }

    // Binabago ang paraan ng pagbasa ng mga numero: normal, bawat digit, o bawat dalawang digit
    private fun applyNumberReading(prefs: android.content.SharedPreferences, text: String): String {
        val mode = prefs.getString("number_reading_mode", "normal") ?: "normal"
        if (mode == "normal") return text

        return Regex("\\d+").replace(text) { match ->
            val digits = match.value
            when (mode) {
                "digits" -> digits.toCharArray().joinToString(" ")
                "pairs" -> digits.chunked(2).joinToString(" ")
                else -> digits
            }
        }
    }

    // Pinapalitan o inaalis ang mga simbolo depende sa setting: none, some, all
    private fun applySymbolHandling(prefs: android.content.SharedPreferences, text: String): String {
        val mode = prefs.getString("symbol_handling", "some") ?: "some"
        return when (mode) {
            "none" -> text.replace(Regex("[^\\w\\s]"), "")
            "all" -> text
            else -> text.replace(Regex("[^\\w\\s.,!?]"), "")
        }
    }
}
