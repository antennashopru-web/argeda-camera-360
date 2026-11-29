package ru.argeda.camera360

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** Проверка обновлений через GitHub Releases (последний релиз репозитория). */
object UpdateChecker {
    const val REPO = "antennashopru-web/argeda-camera-360"
    const val RELEASES_PAGE = "https://github.com/$REPO/releases/latest"

    data class Update(val version: String, val apkUrl: String, val notes: String)

    suspend fun check(currentVersion: String): Update? = withContext(Dispatchers.IO) {
        runCatching {
            val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
            c.connectTimeout = 8000; c.readTimeout = 8000
            c.setRequestProperty("Accept", "application/vnd.github+json")
            try {
                if (c.responseCode != 200) return@runCatching null
                val json = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
                val tag = json.optString("tag_name").removePrefix("v").trim()
                if (tag.isEmpty() || compare(tag, currentVersion) <= 0) return@runCatching null
                val assets = json.optJSONArray("assets")
                var apk = RELEASES_PAGE
                if (assets != null) for (i in 0 until assets.length()) {
                    val a = assets.getJSONObject(i)
                    if (a.optString("name").endsWith(".apk")) { apk = a.optString("browser_download_url", apk); break }
                }
                Update(tag, apk, json.optString("body").take(500))
            } finally { c.disconnect() }
        }.getOrNull()
    }

    /** Сравнение версий вида 1.2.3. */
    fun compare(a: String, b: String): Int {
        val x = a.split('.', '-').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.', '-').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) {
            val d = (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return 0
    }
}
