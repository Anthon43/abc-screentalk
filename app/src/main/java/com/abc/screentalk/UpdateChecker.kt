package com.abc.screentalk

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

// Sinusuri kung may bagong bersyon sa GitHub Releases, at ngayon ay kinukuha
// na rin ang direktang link ng APK file mismo (hindi lang ang pahina),
// para awtomatiko nang ma-download ito sa loob ng app.
object UpdateChecker {

    private const val API_URL = "https://api.github.com/repos/Anthon43/abc-screentalk/releases/latest"

    data class UpdateInfo(
        val version: String,
        val apkDownloadUrl: String?,
        val releasePageUrl: String?
    )

    // Totoo lang kung mas bago ang nasa GitHub kaysa sa naka-install.
    // Dating paghahambing ng teksto, kaya nag-aalerto kahit mas bago na
    // ang app sa phone (halimbawa: 2.2 sa phone, 2.1 sa GitHub).
    private fun isNewer(remote: String, local: String): Boolean {
        val r = numbers(remote)
        val l = numbers(local)
        if (r.isEmpty()) return false
        for (i in 0 until maxOf(r.size, l.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = l.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    private fun numbers(version: String): List<Int> {
        return version.split(".", "-", "_", " ")
            .mapNotNull { it.toIntOrNull() }
    }

    fun check(currentVersion: String, onResult: (update: UpdateInfo?) -> Unit) {
        Thread {
            var result: UpdateInfo? = null
            try {
                val conn = URL(API_URL).openConnection() as HttpURLConnection
                conn.setRequestProperty("Accept", "application/vnd.github+json")
                conn.connectTimeout = 8000
                conn.readTimeout = 8000

                if (conn.responseCode == 200) {
                    val body = conn.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    val rawTag = json.optString("tag_name", "").removePrefix("v")
                    val tag = rawTag.substringBefore("-")

                    if (tag.isNotBlank() && isNewer(tag, currentVersion)) {
                        val pageUrl = json.optString("html_url", null)

                        // Hanapin sa listahan ng mga "assets" ang .apk file
                        var apkUrl: String? = null
                        val assets = json.optJSONArray("assets")
                        if (assets != null) {
                            for (i in 0 until assets.length()) {
                                val asset = assets.getJSONObject(i)
                                val name = asset.optString("name", "")
                                if (name.endsWith(".apk")) {
                                    apkUrl = asset.optString("browser_download_url", null)
                                    break
                                }
                            }
                        }

                        result = UpdateInfo(tag, apkUrl, pageUrl)
                    }
                }
                conn.disconnect()
            } catch (e: Exception) {
                // Walang internet o nabigo ang pagtingin; susubukan ulit sa susunod na buksan
            }

            Handler(Looper.getMainLooper()).post {
                onResult(result)
            }
        }.start()
    }
}
