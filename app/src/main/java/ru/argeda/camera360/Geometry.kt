package ru.argeda.camera360

import kotlin.math.acos
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Система координат мира (как в Android SensorManager):
 * X — «восток», Y — «север», Z — вверх.
 * Матрица R (3x3, построчно) переводит вектор из координат телефона в координаты мира: w = R·d.
 * Координаты телефона: x — вправо, y — вверх по экрану, z — из экрана к пользователю.
 * Основная камера смотрит вдоль -z.
 */
object Geo {
    fun deviceToWorld(r: FloatArray, dx: Double, dy: Double, dz: Double, out: DoubleArray) {
        out[0] = r[0] * dx + r[1] * dy + r[2] * dz
        out[1] = r[3] * dx + r[4] * dy + r[5] * dz
        out[2] = r[6] * dx + r[7] * dy + r[8] * dz
    }

    fun worldToDevice(r: FloatArray, wx: Double, wy: Double, wz: Double, out: DoubleArray) {
        out[0] = r[0] * wx + r[3] * wy + r[6] * wz
        out[1] = r[1] * wx + r[4] * wy + r[7] * wz
        out[2] = r[2] * wx + r[5] * wy + r[8] * wz
    }

    /** Направление взгляда камеры в мире. */
    fun forward(r: FloatArray, out: DoubleArray) = deviceToWorld(r, 0.0, 0.0, -1.0, out)

    fun dirFromAngles(yawRad: Double, pitchRad: Double, out: DoubleArray) {
        val c = cos(pitchRad)
        out[0] = c * sin(yawRad)
        out[1] = c * cos(yawRad)
        out[2] = sin(pitchRad)
    }

    fun yawOf(v: DoubleArray): Double = atan2(v[0], v[1])

    fun angleBetween(a: DoubleArray, b: DoubleArray): Double {
        val d = (a[0] * b[0] + a[1] * b[1] + a[2] * b[2]) /
            (sqrt(a[0] * a[0] + a[1] * a[1] + a[2] * a[2]) * sqrt(b[0] * b[0] + b[1] * b[1] + b[2] * b[2]))
        return acos(d.coerceIn(-1.0, 1.0))
    }
}

/** Точка, в которую нужно навести камеру. Углы относительно направления первого кадра. */
data class Target(val yawDeg: Double, val pitchDeg: Double)

object TargetPlan {
    /**
     * План съёмки для портретной ориентации (обзор ~50°×65°):
     * горизонт — 12 кадров через 30°, ±45° — по 8 кадров, плюс зенит и надир. Итого 30.
     */
    fun build(): List<Target> {
        val list = ArrayList<Target>()
        for (i in 0 until 12) list += Target(i * 30.0, 0.0)
        for (i in 0 until 8) list += Target(i * 45.0, 45.0)
        for (i in 0 until 8) list += Target(i * 45.0 + 22.5, -45.0)
        list += Target(0.0, 90.0)
        list += Target(0.0, -90.0)
        return list
    }
}

/** Уровень (как пузырьковый): наклон телефона вбок и угол камеры вверх/вниз. */
object Level {
    /**
     * Наклон вбок, градусы: 0 — телефон стоит ровно, плюс — верх телефона наклонён вправо.
     * null — камера смотрит почти прямо вверх или вниз, горизонт не определён.
     */
    fun roll(r: FloatArray): Double? {
        // направление «вверх» мира в координатах телефона = третья строка R
        val ux = r[6].toDouble(); val uy = r[7].toDouble(); val uz = r[8].toDouble()
        if (kotlin.math.abs(uz) > 0.94) return null
        return Math.toDegrees(kotlin.math.atan2(-ux, uy))
    }

    /** Угол взгляда камеры над горизонтом, градусы (плюс — вверх). */
    fun pitch(r: FloatArray): Double = Math.toDegrees(kotlin.math.asin((-r[8]).toDouble().coerceIn(-1.0, 1.0)))

    /** Допуск «ровно», градусы. */
    const val OK_DEG = 1.5
}
