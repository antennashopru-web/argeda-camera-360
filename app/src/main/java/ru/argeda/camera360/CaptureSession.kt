package ru.argeda.camera360

import android.graphics.Bitmap
import android.graphics.Matrix
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.File
import kotlin.math.max

/** Состояние одной съёмки фотосферы: план точек, снятые кадры, логика автоспуска. */
class CaptureSession(val dir: File) {
    val targets = TargetPlan.build()
    val captured = BooleanArray(targets.size)
    val shots = ArrayList<Shot>()

    /** Курс первого кадра. До первого снимка — null (первая точка следует за телефоном по курсу). */
    var yaw0: Double? = null
        private set

    var focalNorm = 0.78 // запасное значение (~65° по длинной стороне), уточняется по данным камеры

    var capturedCount by mutableIntStateOf(0)
        private set
    var shotCount by mutableIntStateOf(0)
        private set
    var busy by mutableStateOf(false)
    /** 0..1 — сколько «удержания» набрано для автоспуска. */
    var holdProgress by mutableFloatStateOf(0f)
        private set

    private var alignedSince = 0L
    private var alignedIndex = -1
    private val tmpT = DoubleArray(3)
    private val tmpF = DoubleArray(3)

    init {
        dir.deleteRecursively(); dir.mkdirs()
    }

    val total get() = targets.size
    val nextIndex: Int get() = captured.indexOfFirst { !it }
    val finished get() = nextIndex < 0

    /** Направление точки в мире. */
    fun targetDir(i: Int, currentYaw: Double, out: DoubleArray) {
        val t = targets[i]
        val base = yaw0 ?: currentYaw
        Geo.dirFromAngles(base + Math.toRadians(t.yawDeg), Math.toRadians(t.pitchDeg), out)
    }

    /**
     * Вызывается на каждое обновление датчика.
     * Возвращает индекс точки, которую пора снимать, или -1.
     */
    fun update(r: FloatArray, speedDeg: Double, nowMs: Long): Int {
        if (busy || finished) { holdProgress = 0f; return -1 }
        Geo.forward(r, tmpF)
        val curYaw = Geo.yawOf(tmpF)
        // Ищем ближайшую несфотографированную точку в пределах допуска.
        var best = -1
        var bestAng = Double.MAX_VALUE
        val candidates = if (yaw0 == null) listOf(0) else targets.indices.filter { !captured[it] }
        for (i in candidates) {
            targetDir(i, curYaw, tmpT)
            val a = Math.toDegrees(Geo.angleBetween(tmpF, tmpT))
            if (a < bestAng) { bestAng = a; best = i }
        }
        val ok = best >= 0 && bestAng < ALIGN_DEG && speedDeg < MAX_SPEED_DEG
        if (!ok) {
            alignedSince = 0; alignedIndex = -1; holdProgress = 0f
            return -1
        }
        if (alignedIndex != best) { alignedIndex = best; alignedSince = nowMs }
        val held = nowMs - alignedSince
        holdProgress = (held / HOLD_MS.toFloat()).coerceIn(0f, 1f)
        if (held >= HOLD_MS) {
            alignedSince = 0; alignedIndex = -1; holdProgress = 0f
            return best
        }
        return -1
    }

    /** Сохраняет снятый кадр. Вызывается из фонового потока. */
    fun addShot(index: Int, rotation: FloatArray, src: Bitmap, rotationDegrees: Int) {
        val longSide = max(src.width, src.height)
        val s = SHOT_LONG_SIDE.toFloat() / longSide
        val m = Matrix().apply {
            postRotate(rotationDegrees.toFloat())
            if (s < 1f) postScale(s, s)
        }
        val bmp = Bitmap.createBitmap(src, 0, 0, src.width, src.height, m, true)
        val f = File(dir, "shot_%02d.jpg".format(shots.size))
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        if (bmp !== src) bmp.recycle()
        synchronized(shots) { shots += Shot(f, rotation) }
        if (index >= 0) {
            if (yaw0 == null) {
                Geo.forward(rotation, tmpF)
                yaw0 = Geo.yawOf(tmpF)
            }
            captured[index] = true
        } else if (yaw0 == null) {
            Geo.forward(rotation, tmpF)
            yaw0 = Geo.yawOf(tmpF)
        }
        capturedCount = captured.count { it }
        shotCount = shots.size
    }

    companion object {
        /** Фоновый поток для обработки кадров, живёт всё время работы приложения. */
        val worker: java.util.concurrent.ExecutorService by lazy {
            java.util.concurrent.Executors.newSingleThreadExecutor { r -> Thread(r, "shot-worker").apply { isDaemon = true } }
        }
        const val ALIGN_DEG = 3.5
        const val MAX_SPEED_DEG = 9.0
        const val HOLD_MS = 350L
        const val SHOT_LONG_SIDE = 960
    }
}
