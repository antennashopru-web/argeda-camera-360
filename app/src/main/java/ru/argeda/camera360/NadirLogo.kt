package ru.argeda.camera360

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Настройки приложения (простые, в SharedPreferences). */
object Settings {
    private fun prefs(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE)

    fun nadirEnabled(c: Context) = prefs(c).getBoolean("nadir_on", true)
    fun setNadirEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean("nadir_on", v).apply()

    /** Уровень (горизонт и шкала вверх/вниз) на экране съёмки. */
    fun levelEnabled(c: Context) = prefs(c).getBoolean("level_on", true)
    fun setLevelEnabled(c: Context, v: Boolean) = prefs(c).edit().putBoolean("level_on", v).apply()

    /** Угловой радиус логотипа, градусы (от надира). */
    fun nadirSize(c: Context) = prefs(c).getFloat("nadir_size", NadirLogo.DEFAULT_RADIUS_DEG.toFloat()).toDouble()
    fun setNadirSize(c: Context, v: Double) = prefs(c).edit().putFloat("nadir_size", v.toFloat()).apply()
}

/**
 * Логотип на полу (в надире): круг, который закрывает ноги, тень и штатив.
 * Логотип кладётся на плоскость под камерой (как наклейка на полу), поэтому
 * в просмотрщике он выглядит ровным кругом, когда смотришь вниз.
 */
object NadirLogo {
    const val DEFAULT_RADIUS_DEG = 22.0
    const val MIN_RADIUS_DEG = 12.0
    const val MAX_RADIUS_DEG = 35.0
    private const val SIZE = 1024

    fun customFile(c: Context) = java.io.File(c.filesDir, "nadir_logo.png")
    fun hasCustom(c: Context) = customFile(c).exists()

    /** Сохраняет картинку пользователя как круглый логотип (обрезка по центру до квадрата). */
    fun setCustom(c: Context, uri: Uri) {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        c.contentResolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (minOf(opts.outWidth, opts.outHeight) / (sample * 2) >= SIZE) sample *= 2
        val src = c.contentResolver.openInputStream(uri)!!.use {
            BitmapFactory.decodeStream(it, null, BitmapFactory.Options().apply { inSampleSize = sample })
        } ?: error("Не удалось прочитать картинку")
        val side = minOf(src.width, src.height)
        val crop = Rect((src.width - side) / 2, (src.height - side) / 2, (src.width + side) / 2, (src.height + side) / 2)
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val cv = Canvas(out)
        val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        // Фон под прозрачными логотипами — тёмный круг
        p.color = Color.rgb(16, 20, 24)
        cv.drawCircle(SIZE / 2f, SIZE / 2f, SIZE / 2f, p)
        cv.drawBitmap(src, crop, RectF(0f, 0f, SIZE.toFloat(), SIZE.toFloat()), p)
        src.recycle()
        customFile(c).outputStream().use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        out.recycle()
    }

    fun clearCustom(c: Context) { customFile(c).delete() }

    /** Логотип для наложения: картинка пользователя или стандартный ARGEDA. */
    fun load(c: Context): Bitmap =
        (if (hasCustom(c)) runCatching { BitmapFactory.decodeFile(customFile(c).absolutePath) }.getOrNull() else null)
            ?: defaultLogo()

    /** Стандартный логотип: тёмный круг, кольцо и надпись ARGEDA 360. */
    fun defaultLogo(): Bitmap {
        val b = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val cv = Canvas(b)
        val c = SIZE / 2f
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = Color.rgb(16, 20, 24); cv.drawCircle(c, c, c, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = SIZE * 0.025f; p.color = Color.rgb(79, 195, 247)
        cv.drawCircle(c, c, c * 0.86f, p)
        p.style = Paint.Style.FILL; p.color = Color.WHITE; p.textAlign = Paint.Align.CENTER
        p.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        p.textSize = SIZE * 0.17f
        cv.drawText("ARGEDA", c, c + SIZE * 0.02f, p)
        p.color = Color.rgb(255, 213, 79); p.textSize = SIZE * 0.13f
        cv.drawText("360°", c, c + SIZE * 0.19f, p)
        return b
    }

    /**
     * Накладывает логотип на панораму (equirectangular, пиксели ARGB, строка за строкой).
     * Пиксель панорамы → направление → точка на плоскости пола под камерой → пиксель логотипа.
     * Край круга сглаживается. Прозрачные места логотипа пропускают панораму.
     */
    fun apply(px: IntArray, w: Int, h: Int, logo: IntArray, lw: Int, lh: Int, radiusDeg: Double) {
        val r = Math.toRadians(radiusDeg.coerceIn(1.0, 80.0))
        val planeR = tan(r) // радиус круга на плоскости z = -1
        val yStart = ((PI / 2 - r) / PI * h).toInt().coerceIn(0, h - 1)
        val edge = 0.015 // доля радиуса на сглаживание края
        for (y in yStart until h) {
            val lat = PI / 2 - (y + 0.5) / h * PI
            if (lat >= 0) continue
            val cl = cos(lat); val sl = sin(lat)
            val row = y * w
            for (x in 0 until w) {
                val lon = (x + 0.5) / w * 2 * PI - PI
                // точка на полу: направление / (-z)
                val k = 1.0 / -sl
                val px0 = cl * sin(lon) * k
                val py0 = cl * cos(lon) * k
                val u = px0 / planeR; val v = py0 / planeR
                val d = sqrt(u * u + v * v)
                if (d > 1.0) continue
                // u вправо, v «вперёд» (центр панорамы) — вверх по логотипу
                val lx = ((u + 1) * 0.5 * (lw - 1)).toInt().coerceIn(0, lw - 1)
                val ly = ((1 - (v + 1) * 0.5) * (lh - 1)).toInt().coerceIn(0, lh - 1)
                val lp = logo[ly * lw + lx]
                var a = ((lp ushr 24) and 255) / 255.0
                if (d > 1 - edge) a *= (1 - d) / edge
                if (a <= 0) continue
                val bp = px[row + x]
                val rr = (((lp shr 16) and 255) * a + ((bp shr 16) and 255) * (1 - a)).toInt()
                val gg = (((lp shr 8) and 255) * a + ((bp shr 8) and 255) * (1 - a)).toInt()
                val bb = ((lp and 255) * a + (bp and 255) * (1 - a)).toInt()
                px[row + x] = (0xFF shl 24) or (rr shl 16) or (gg shl 8) or bb
            }
        }
    }

    /** Наложение по настройкам приложения (если включено). */
    fun applyIfEnabled(c: Context, px: IntArray, w: Int, h: Int) {
        if (!Settings.nadirEnabled(c)) return
        val logo = load(c)
        val lp = IntArray(logo.width * logo.height)
        logo.getPixels(lp, 0, logo.width, 0, 0, logo.width, logo.height)
        apply(px, w, h, lp, logo.width, logo.height, Settings.nadirSize(c))
        logo.recycle()
    }
}
