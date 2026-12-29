package com.heab1920.ava
import android.content.Context
import androidx.compose.runtime.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(val version: String, val url: String, val notes: String)

/**
 * Checks GitHub Releases for a newer AVA. This is the app's only network use: it reads the latest release's
 * version number and link, sends nothing about the user, and never touches audio or transcripts.
 */
object Updater {
    private const val API = "https://api.github.com/repos/Heab1920/ava/releases/latest"
    private const val DAY = 24 * 60 * 60 * 1000L
    var available by mutableStateOf<UpdateInfo?>(null)
    var checking by mutableStateOf(false)

    /** Compares dotted versions: "1.10.0" > "1.9.2". */
    fun newer(remote: String, local: String): Boolean {
        fun parts(v: String) = v.trim().removePrefix("v").split('.', '-', ' ').map { it.toIntOrNull() ?: 0 }
        val a = parts(remote); val b = parts(local)
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    /** Returns the newer release, null when up to date; throws on network errors. */
    suspend fun check(ctx: Context): UpdateInfo? = withContext(Dispatchers.IO) {
        val c = URL(API).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            c.setRequestProperty("User-Agent", "AVA-Android")
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            val o = JSONObject(c.inputStream.bufferedReader().readText())
            val tag = o.optString("tag_name")
            ctx.getSharedPreferences("ava_prefs", Context.MODE_PRIVATE).edit().putLong("lastUpdateCheck", System.currentTimeMillis()).apply()
            if (tag.isNotBlank() && newer(tag, appVersion(ctx))) UpdateInfo(tag.removePrefix("v"), o.optString("html_url"), o.optString("body")) else null
        } finally { c.disconnect() }
    }

    /** Automatic check at most once a day, when the user has it on. Silent on failure. */
    suspend fun autoCheck(ctx: Context) {
        if (!AvaPrefs.autoUpdateCheck) return
        val last = ctx.getSharedPreferences("ava_prefs", Context.MODE_PRIVATE).getLong("lastUpdateCheck", 0L)
        if (System.currentTimeMillis() - last < DAY) return
        runCatching { check(ctx) }.getOrNull()?.let { available = it }
    }
}
