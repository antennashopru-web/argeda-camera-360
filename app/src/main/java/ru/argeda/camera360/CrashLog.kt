package ru.argeda.camera360

import android.content.Context
import android.content.Intent
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Журнал ошибок — только на телефоне, никуда сам не отправляется.
 * Падения приложения и ошибки склейки записываются в filesDir/crash/.
 * Пользователь сам решает, отправить ли отчёт (через «Поделиться»: почта, Telegram и т.п.).
 */
object CrashLog {
    private const val KEEP = 10
    private var installed = false

    fun dir(c: Context) = File(c.filesDir, "crash").apply { mkdirs() }

    fun reports(c: Context): List<File> =
        dir(c).listFiles { f -> f.extension == "txt" }?.sortedByDescending { it.lastModified() } ?: emptyList()

    /** Есть новые отчёты о падении, которые пользователь ещё не видел. */
    fun hasUnseenCrash(c: Context): Boolean {
        val seen = c.getSharedPreferences("settings", Context.MODE_PRIVATE).getLong("crash_seen", 0)
        return reports(c).any { it.name.startsWith("crash_") && it.lastModified() > seen }
    }

    fun markSeen(c: Context) {
        c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putLong("crash_seen", System.currentTimeMillis()).apply()
    }

    fun clear(c: Context) { dir(c).deleteRecursively(); markSeen(c) }

    /** Перехват падений. Вызывать один раз при запуске. */
    fun install(c: Context) {
        if (installed) return
        installed = true
        val app = c.applicationContext
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { write(app, "crash", "Падение приложения (поток ${t.name})", e) }
            prev?.uncaughtException(t, e)
        }
    }

    /** Записать ошибку, после которой приложение продолжило работу (например, склейка). */
    fun record(c: Context, what: String, e: Throwable) {
        runCatching { write(c.applicationContext, "error", what, e) }
    }

    private fun write(c: Context, kind: String, what: String, e: Throwable) {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val sw = StringWriter()
        PrintWriter(sw).use { e.printStackTrace(it) }
        val text = buildString {
            appendLine(what)
            appendLine("Время: " + SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))
            appendLine(deviceInfo())
            appendLine()
            append(sw.toString())
        }
        File(dir(c), "${kind}_$ts.txt").writeText(text)
        reports(c).drop(KEEP).forEach { it.delete() }
    }

    fun deviceInfo(): String =
        "Приложение: ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})\n" +
            "Телефон: ${Build.MANUFACTURER} ${Build.MODEL}\n" +
            "Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n" +
            "Память приложения: ${Runtime.getRuntime().maxMemory() / (1024 * 1024)} МБ"

    /** Текст всех отчётов одним письмом (самые новые сверху, не больше ~200 КБ). */
    fun combined(c: Context): String {
        val sb = StringBuilder("Отчёт об ошибках ARGEDA Камера 360\n").append(deviceInfo()).append("\n\n")
        for (f in reports(c)) {
            if (sb.length > 200_000) break
            sb.append("===== ").append(f.name).append(" =====\n").append(runCatching { f.readText() }.getOrDefault("")).append("\n")
        }
        return sb.toString()
    }

    fun shareIntent(c: Context): Intent {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, "ARGEDA Камера 360 — отчёт об ошибке")
            putExtra(Intent.EXTRA_TEXT, combined(c))
        }
        return Intent.createChooser(send, "Отправить отчёт об ошибке")
    }
}
