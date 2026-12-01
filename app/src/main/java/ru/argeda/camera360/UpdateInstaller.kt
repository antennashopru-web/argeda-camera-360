package ru.argeda.camera360

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Обновление прямо в приложении: скачать APK из GitHub Releases в память приложения,
 * проверить, что это наше приложение, подписанное тем же ключом и новее, и открыть
 * системный установщик Android. Сам установщик всегда спрашивает подтверждение у человека.
 */
object UpdateInstaller {
    fun dir(c: Context) = File(c.cacheDir, "update").apply { mkdirs() }

    /** Скачивает APK. [onProgress] — 0..1 или -1, если размер неизвестен. */
    suspend fun download(c: Context, url: String, version: String, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        val d = dir(c)
        d.listFiles()?.forEach { it.delete() } // старые загрузки
        val out = File(d, "ARGEDA-Camera360-v$version.apk")
        val tmp = File(d, out.name + ".part")
        var link = url
        var conn: HttpURLConnection
        var hops = 0
        // GitHub отдаёт файл через переадресацию на другой адрес — проходим её сами (только https)
        while (true) {
            conn = URL(link).openConnection() as HttpURLConnection
            conn.instanceFollowRedirects = false
            conn.connectTimeout = 15000; conn.readTimeout = 30000
            conn.setRequestProperty("Accept", "application/octet-stream")
            val code = conn.responseCode
            if (code in 300..399 && hops < 5) {
                val loc = conn.getHeaderField("Location") ?: break
                conn.disconnect()
                val next = URL(URL(link), loc)
                require(next.protocol == "https") { "Небезопасная ссылка на файл" }
                link = next.toString(); hops++
                continue
            }
            if (code != 200) { conn.disconnect(); error("Сервер ответил $code") }
            break
        }
        try {
            val total = conn.contentLengthLong
            var done = 0L
            var lastReport = 0L
            conn.inputStream.use { input ->
                tmp.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        if (done - lastReport > 128 * 1024) {
                            lastReport = done
                            onProgress(if (total > 0) done.toFloat() / total else -1f)
                        }
                    }
                }
            }
            if (total > 0 && done != total) error("Файл скачался не полностью")
        } finally { conn.disconnect() }
        tmp.renameTo(out)
        onProgress(1f)
        out
    }

    /** Проверка скачанного файла. Возвращает текст ошибки или null, если всё в порядке. */
    fun verify(c: Context, apk: File): String? {
        val pm = c.packageManager
        val flags = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else @Suppress("DEPRECATION") PackageManager.GET_SIGNATURES
        val info = pm.getPackageArchiveInfo(apk.absolutePath, flags) ?: return "Файл повреждён — это не приложение Android"
        info.applicationInfo?.let { it.sourceDir = apk.absolutePath; it.publicSourceDir = apk.absolutePath }
        if (info.packageName != c.packageName) return "Это другое приложение (${info.packageName})"
        if (versionCode(info) <= BuildConfig.VERSION_CODE) return "Скачанная версия не новее установленной"
        val mine = runCatching { pm.getPackageInfo(c.packageName, flags) }.getOrNull() ?: return null
        val a = certs(mine); val b = certs(info)
        if (a.isNotEmpty() && b.isNotEmpty() && a != b) return "Файл подписан другим ключом — установка отменена"
        return null
    }

    @Suppress("DEPRECATION")
    private fun versionCode(p: PackageInfo): Long = if (Build.VERSION.SDK_INT >= 28) p.longVersionCode else p.versionCode.toLong()

    @Suppress("DEPRECATION")
    private fun certs(p: PackageInfo): Set<String> {
        val sigs = if (Build.VERSION.SDK_INT >= 28) {
            val si = p.signingInfo ?: return emptySet()
            if (si.hasMultipleSigners()) si.apkContentsSigners else si.signingCertificateHistory
        } else p.signatures
        return sigs?.map { sha256(it.toByteArray()) }?.toSet() ?: emptySet()
    }

    fun sha256(b: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    /** Разрешено ли приложению предлагать установку (Android 8+: «Установка неизвестных приложений»). */
    fun canInstall(c: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || c.packageManager.canRequestPackageInstalls()

    /** Экран настроек, где включается «Разрешить установку из этого источника». */
    fun permissionIntent(c: Context): Intent =
        Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:" + c.packageName))
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** Открывает системный установщик Android для скачанного файла. */
    @Suppress("DEPRECATION")
    fun installIntent(c: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(c, c.packageName + ".fileprovider", apk)
        return Intent(Intent.ACTION_INSTALL_PACKAGE).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            putExtra(Intent.EXTRA_NOT_UNKNOWN_SOURCE, true)
        }
    }
}
