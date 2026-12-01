package ru.argeda.camera360

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Один снятый кадр: файл (вертикальный, уже повёрнутый) и ориентация телефона в момент съёмки. */
data class Shot(val file: File, val rotation: FloatArray)

/**
 * Склейка кадров в сферическую (equirectangular) панораму 2:1.
 * Для каждого пикселя панорамы вычисляется направление в мире, оно проецируется
 * в каждый подходящий кадр по его ориентации, цвета смешиваются с весом,
 * убывающим к краям кадра (мягкие швы).
 */
object Stitcher {
    private const val BG = 0xFF202326.toInt()

    /** Размер панорамы по доступной памяти: 4096×2048, на слабых телефонах 3072×1536. */
    fun outputWidth(): Int = if (Runtime.getRuntime().maxMemory() >= 380L * 1024 * 1024) 4096 else 3072

    private class Img(
        val w: Int, val h: Int, val px: IntArray, val r: FloatArray,
        val f: Double, val cx: Double, val cy: Double,
        val center: DoubleArray, val lat: Double, val radius: Double, val cosRadius: Double,
    ) { var gain = 1.0 }

    /**
     * @param focalNorm фокусное расстояние в долях длинной стороны кадра.
     * @param yaw0 курс первого кадра (он окажется в центре панорамы).
     */
    suspend fun stitch(
        shots: List<Shot>,
        focalNorm: Double,
        yaw0: Double,
        outW: Int = outputWidth(),
        post: ((px: IntArray, w: Int, h: Int) -> Unit)? = null,
        onProgress: (Float) -> Unit,
    ): Bitmap = withContext(Dispatchers.Default) {
        val OUT_W = outW
        val OUT_H = outW / 2
        val imgs = shots.mapIndexedNotNull { i, s ->
            ensureActive()
            onProgress(0.15f * i / shots.size)
            load(s, focalNorm)
        }
        require(imgs.isNotEmpty()) { "Нет кадров для склейки" }
        computeGains(imgs)
        onProgress(0.18f)

        val out = IntArray(OUT_W * OUT_H)
        val done = AtomicInteger(0)
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 8)
        val rowsPerChunk = 16
        val chunks = (0 until OUT_H step rowsPerChunk).toList()
        val next = AtomicInteger(0)

        coroutineScope {
            (0 until threads).map {
                async {
                    val w = DoubleArray(3)
                    val d = DoubleArray(3)
                    val cand = IntArray(imgs.size)
                    while (true) {
                        val ci = next.getAndIncrement()
                        if (ci >= chunks.size) break
                        ensureActive()
                        val y0 = chunks[ci]
                        for (y in y0 until minOf(y0 + rowsPerChunk, OUT_H)) {
                            renderRow(y, OUT_W, OUT_H, imgs, out, w, d, cand, yaw0)
                        }
                        val n = done.addAndGet(1)
                        onProgress(0.15f + 0.8f * n / chunks.size)
                    }
                }
            }.awaitAll()
        }
        fillPoles(out, OUT_W, OUT_H)
        post?.invoke(out, OUT_W, OUT_H)
        val bmp = Bitmap.createBitmap(out, OUT_W, OUT_H, Bitmap.Config.ARGB_8888)
        onProgress(0.97f)
        bmp
    }

    private fun renderRow(
        y: Int, OUT_W: Int, OUT_H: Int, imgs: List<Img>, out: IntArray,
        w: DoubleArray, d: DoubleArray, cand: IntArray, yaw0: Double,
    ) {
        val lat = PI / 2 - (y + 0.5) / OUT_H * PI
        var nc = 0
        for (i in imgs.indices) {
            if (abs(lat - imgs[i].lat) < imgs[i].radius) cand[nc++] = i
        }
        val cl = cos(lat)
        val sl = sin(lat)
        val row = y * OUT_W
        for (x in 0 until OUT_W) {
            if (nc == 0) { out[row + x] = 0; continue }
            val lon = (x + 0.5) / OUT_W * 2 * PI - PI + yaw0
            w[0] = cl * sin(lon); w[1] = cl * cos(lon); w[2] = sl
            var sr = 0.0; var sg = 0.0; var sb = 0.0; var sw = 0.0
            for (k in 0 until nc) {
                val im = imgs[cand[k]]
                val c = im.center
                if (w[0] * c[0] + w[1] * c[1] + w[2] * c[2] < im.cosRadius) continue
                Geo.worldToDevice(im.r, w[0], w[1], w[2], d)
                if (d[2] > -1e-4) continue
                val inv = 1.0 / -d[2]
                val u = im.cx + im.f * d[0] * inv
                val v = im.cy - im.f * d[1] * inv
                if (u < 0 || v < 0 || u > im.w - 1.001 || v > im.h - 1.001) continue
                val nx = 1.0 - abs(u - im.cx) / im.cx
                val ny = 1.0 - abs(v - im.cy) / im.cy
                var wt = nx * ny
                wt *= wt; wt *= wt // острее к центру — меньше «двоения» на стыках
                wt += 1e-9
                // билинейная выборка
                val x0 = u.toInt(); val y0 = v.toInt()
                val fx = u - x0; val fy = v - y0
                val p = im.px
                val i00 = p[y0 * im.w + x0]
                val i10 = p[y0 * im.w + x0 + 1]
                val i01 = p[(y0 + 1) * im.w + x0]
                val i11 = p[(y0 + 1) * im.w + x0 + 1]
                val a00 = (1 - fx) * (1 - fy); val a10 = fx * (1 - fy)
                val a01 = (1 - fx) * fy; val a11 = fx * fy
                val r = ((i00 shr 16) and 255) * a00 + ((i10 shr 16) and 255) * a10 +
                    ((i01 shr 16) and 255) * a01 + ((i11 shr 16) and 255) * a11
                val g = ((i00 shr 8) and 255) * a00 + ((i10 shr 8) and 255) * a10 +
                    ((i01 shr 8) and 255) * a01 + ((i11 shr 8) and 255) * a11
                val b = (i00 and 255) * a00 + (i10 and 255) * a10 +
                    (i01 and 255) * a01 + (i11 and 255) * a11
                val gw = wt * im.gain
                sr += r * gw; sg += g * gw; sb += b * gw; sw += wt
            }
            out[row + x] = if (sw > 0) {
                val r = (sr / sw).toInt().coerceIn(0, 255)
                val g = (sg / sw).toInt().coerceIn(0, 255)
                val b = (sb / sw).toInt().coerceIn(0, 255)
                (0xFF shl 24) or (r shl 16) or (g shl 8) or b
            } else 0 // не покрыто ни одним кадром — заполним в fillPoles
        }
    }

    /**
     * Непокрытые места (обычно зенит/надир, если их не сняли) заливаются средним цветом
     * ближайшей покрытой строки, а не серым — так «дырки» почти незаметны.
     * Отдельные непокрытые пиксели внутри строки — средним цветом строки.
     */
    private fun fillPoles(out: IntArray, w: Int, h: Int) {
        val rowAvg = IntArray(h)
        val rowHas = BooleanArray(h)
        for (y in 0 until h) {
            var r = 0L; var g = 0L; var b = 0L; var n = 0
            val o = y * w
            for (x in 0 until w) {
                val p = out[o + x]
                if (p ushr 24 != 0) { r += (p shr 16) and 255; g += (p shr 8) and 255; b += p and 255; n++ }
            }
            if (n > w / 8) {
                rowHas[y] = true
                rowAvg[y] = (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
            }
        }
        // для каждой строки — ближайшая «хорошая» строка (сверху или снизу)
        val up = IntArray(h) { -1 }
        val down = IntArray(h) { -1 }
        var last = -1
        for (y in 0 until h) { if (rowHas[y]) last = y; up[y] = last }
        last = -1
        for (y in h - 1 downTo 0) { if (rowHas[y]) last = y; down[y] = last }
        val fill = IntArray(h) { y ->
            val u = up[y]; val dn = down[y]
            when {
                u < 0 && dn < 0 -> BG
                u < 0 -> rowAvg[dn]
                dn < 0 -> rowAvg[u]
                y - u <= dn - y -> rowAvg[u]
                else -> rowAvg[dn]
            }
        }
        for (y in 0 until h) {
            val o = y * w
            val c = if (rowHas[y]) rowAvg[y] else fill[y]
            for (x in 0 until w) if (out[o + x] ushr 24 == 0) out[o + x] = c
        }
    }

    /**
     * Выравнивание яркости кадров (метод Brown & Lowe): по общим областям соседних кадров
     * подбираются множители яркости, чтобы не было «ступенек» на стыках.
     */
    private fun computeGains(imgs: List<Img>) {
        val n = imgs.size
        if (n < 2) return
        val sumI = Array(n) { DoubleArray(n) } // яркость кадра i в общей с j области
        val sumJ = Array(n) { DoubleArray(n) } // яркость кадра j там же
        val cnt = Array(n) { DoubleArray(n) }
        val w = DoubleArray(3); val d = DoubleArray(3)
        for (i in 0 until n) {
            val a = imgs[i]
            for (gy in 0 until 32) for (gx in 0 until 24) {
                val u = (gx + 0.5) / 24 * (a.w - 1)
                val v = (gy + 0.5) / 32 * (a.h - 1)
                val li = lum(a.px[v.toInt() * a.w + u.toInt()])
                Geo.deviceToWorld(a.r, (u - a.cx) / a.f, -(v - a.cy) / a.f, -1.0, w)
                val len = sqrt(w[0] * w[0] + w[1] * w[1] + w[2] * w[2])
                w[0] /= len; w[1] /= len; w[2] /= len
                for (j in 0 until n) {
                    if (j == i) continue
                    val b = imgs[j]
                    if (w[0] * b.center[0] + w[1] * b.center[1] + w[2] * b.center[2] < b.cosRadius) continue
                    Geo.worldToDevice(b.r, w[0], w[1], w[2], d)
                    if (d[2] > -1e-4) continue
                    val uj = b.cx + b.f * d[0] / -d[2]
                    val vj = b.cy - b.f * d[1] / -d[2]
                    if (uj < 0 || vj < 0 || uj > b.w - 1 || vj > b.h - 1) continue
                    sumI[i][j] += li
                    sumJ[i][j] += lum(b.px[vj.toInt() * b.w + uj.toInt()])
                    cnt[i][j] += 1.0
                }
            }
        }
        val alpha = 0.01; val beta = 100.0
        val A = Array(n) { DoubleArray(n) }
        val B = DoubleArray(n)
        for (i in 0 until n) for (j in 0 until n) {
            if (i == j) continue
            val nij = cnt[i][j] + cnt[j][i]
            if (nij < 8) continue
            val iij = (sumI[i][j] + sumJ[j][i]) / nij
            val iji = (sumJ[i][j] + sumI[j][i]) / nij
            B[i] += beta * nij
            A[i][i] += beta * nij + 2 * alpha * iij * iij * nij
            A[i][j] -= 2 * alpha * iij * iji * nij
        }
        for (i in 0 until n) if (A[i][i] == 0.0) { A[i][i] = 1.0; B[i] = 1.0 }
        val g = solve(A, B) ?: return
        for (i in 0 until n) imgs[i].gain = if (g[i].isFinite()) g[i].coerceIn(0.6, 1.6) else 1.0
    }

    private fun lum(p: Int): Double =
        0.299 * ((p shr 16) and 255) + 0.587 * ((p shr 8) and 255) + 0.114 * (p and 255)

    /** Метод Гаусса с выбором главного элемента. */
    private fun solve(a: Array<DoubleArray>, b: DoubleArray): DoubleArray? {
        val n = b.size
        val m = Array(n) { i -> a[i].copyOf(n + 1).also { it[n] = b[i] } }
        for (c in 0 until n) {
            var p = c
            for (r in c + 1 until n) if (abs(m[r][c]) > abs(m[p][c])) p = r
            if (abs(m[p][c]) < 1e-12) return null
            val t = m[c]; m[c] = m[p]; m[p] = t
            for (r in 0 until n) if (r != c) {
                val k = m[r][c] / m[c][c]
                if (k != 0.0) for (k2 in c..n) m[r][k2] -= k * m[c][k2]
            }
        }
        return DoubleArray(n) { m[it][n] / m[it][it] }
    }

    private fun load(s: Shot, focalNorm: Double): Img? {
        val bmp = BitmapFactory.decodeFile(s.file.absolutePath) ?: return null
        val w = bmp.width; val h = bmp.height
        val px = IntArray(w * h)
        bmp.getPixels(px, 0, w, 0, 0, w, h)
        bmp.recycle()
        val f = focalNorm * maxOf(w, h)
        val cx = (w - 1) / 2.0; val cy = (h - 1) / 2.0
        val center = DoubleArray(3)
        Geo.forward(s.rotation, center)
        val lat = kotlin.math.asin(center[2].coerceIn(-1.0, 1.0))
        val radius = atan(sqrt(cx * cx + cy * cy) / f) + 0.02
        return Img(w, h, px, s.rotation, f, cx, cy, center, lat, radius, cos(radius))
    }
}
