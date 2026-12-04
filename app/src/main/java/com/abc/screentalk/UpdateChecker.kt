package com.abc.screentalk

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// Sinusuri kung may bagong bersyon sa GitHub Releases ng repository
object UpdateChecker {

    private const val API_URL = "https://api.github.com/repos/Anthon43/abc-screentalk/releases/latest"

    fun check(currentVersion: String, onResult: (newVersion: String?, downloadUrl: String?) -> Unit) {
        Thread {
            var resultVersion: String? = null
            var resultUrl: String? = null
            try {
                val conn = URL(API_URL).openConnection() as HttpURLConnection
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.connectTimeout = 8000
                conn.readTimeout = 8000

                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    // Ang tag ay may anyong "v0.3-12"; kunin lang ang bahaging bersyon (0.3)
                    val rawTag = json.optString("tag_name", "").removePrefix("v")
                    val tag = rawTag.substringBefore("-")

                    if (tag.isNotBlank() && tag != currentVersion) {
                        resultVersion = tag
                        resultUrl = json.optString("html_url", null)
                    }
                }
                conn.disconnect()
            } catch (e: Exception) {
                // Walang internet o nabigo ang pagtingin; balewalain lang, susubukan ulit sa susunod na buksan
            }

            Handler(Looper.getMainLooper()).post {
                onResult(resultVersion, resultUrl)
            }
        }.start()
    }
}
