package ru.ramors.vpn.vpn

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import ru.ramors.vpn.BuildConfig
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val hasUpdate: Boolean,
    val currentVersion: String,
    val latestVersion: String,
    val downloadUrl: String,
    val message: String,
)

object UpdateChecker {
    private const val RELEASES_API =
        "https://api.github.com/repos/Danil-Ramors/ramors-vpn-android/releases/latest"

    suspend fun check(): UpdateInfo = withContext(Dispatchers.IO) {
        val current = BuildConfig.VERSION_NAME
        runCatching {
            val conn = (URL(RELEASES_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 7000
                readTimeout = 7000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "RAMORS-VPN-Android/$current")
            }
            try {
                val code = conn.responseCode
                if (code == 404) {
                    return@withContext UpdateInfo(false, current, current, "", "Релизов на GitHub пока нет")
                }
                if (code !in 200..299) {
                    return@withContext UpdateInfo(false, current, current, "", "Ошибка GitHub (HTTP $code)")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name", "").removePrefix("v").trim()
                val htmlUrl = json.optString("html_url", "")
                var apkUrl = htmlUrl
                val assets = json.optJSONArray("assets")
                if (assets != null) {
                    for (i in 0 until assets.length()) {
                        val asset = assets.getJSONObject(i)
                        val name = asset.optString("name", "")
                        if (name.endsWith(".apk", ignoreCase = true)) {
                            apkUrl = asset.optString("browser_download_url", htmlUrl)
                            break
                        }
                    }
                }
                val newer = tag.isNotBlank() && compareVersions(tag, current) > 0
                UpdateInfo(
                    hasUpdate = newer,
                    currentVersion = current,
                    latestVersion = tag.ifBlank { current },
                    downloadUrl = apkUrl,
                    message = if (newer) "Доступна версия $tag" else "Установлена актуальная версия ($current)",
                )
            } finally {
                conn.disconnect()
            }
        }.getOrElse {
            UpdateInfo(false, current, current, "", "Не удалось проверить обновления: ${it.message ?: "нет сети"}")
        }
    }

    private fun compareVersions(a: String, b: String): Int {
        val pa = a.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.takeWhile(Char::isDigit).toIntOrNull() ?: 0 }
        val max = maxOf(pa.size, pb.size)
        for (i in 0 until max) {
            val va = pa.getOrElse(i) { 0 }
            val vb = pb.getOrElse(i) { 0 }
            if (va != vb) return va.compareTo(vb)
        }
        return 0
    }
}
