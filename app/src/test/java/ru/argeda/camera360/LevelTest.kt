package ru.argeda.camera360

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class LevelTest {
    /** R для телефона вертикально (портрет), камера на север, наклон вбок theta (плюс — верх вправо), камера вверх на phi. */
    private fun rot(thetaDeg: Double, phiDeg: Double): FloatArray {
        val t = Math.toRadians(thetaDeg); val p = Math.toRadians(phiDeg)
        // базис телефона без наклонов: x = восток, y = вверх, z = юг (камера смотрит на север, вдоль -z)
        // наклон вбок — поворот вокруг оси взгляда; затем подъём камеры на phi вокруг оси x
        val x0 = doubleArrayOf(cos(t), 0.0, -sin(t))
        val y0 = doubleArrayOf(sin(t), 0.0, cos(t))
        fun pitchUp(v: DoubleArray) = doubleArrayOf(v[0], v[1] * cos(p) - v[2] * sin(p), v[1] * sin(p) + v[2] * cos(p))
        // мир: X восток, Y север, Z вверх; ось z телефона (из экрана) = юг = (0,-1,0)
        val x = pitchUp(x0); val y = pitchUp(y0); val z = pitchUp(doubleArrayOf(0.0, -1.0, 0.0))
        // R: столбцы — оси телефона в мире
        return floatArrayOf(
            x[0].toFloat(), y[0].toFloat(), z[0].toFloat(),
            x[1].toFloat(), y[1].toFloat(), z[1].toFloat(),
            x[2].toFloat(), y[2].toFloat(), z[2].toFloat(),
        )
    }

    @Test fun levelPhone() {
        assertEquals(0.0, Level.roll(rot(0.0, 0.0))!!, 0.01)
        assertEquals(0.0, Level.pitch(rot(0.0, 0.0)), 0.01)
    }

    @Test fun rollSign() {
        assertEquals(5.0, Level.roll(rot(5.0, 0.0))!!, 0.01)
        assertEquals(-12.0, Level.roll(rot(-12.0, 0.0))!!, 0.01)
    }

    @Test fun pitchAndRollTogether() {
        val r = rot(3.0, 45.0)
        assertEquals(45.0, Level.pitch(r), 0.01)
        assertEquals(3.0, Level.roll(r)!!, 0.05)
        assertEquals(-45.0, Level.pitch(rot(0.0, -45.0)), 0.01)
    }

    @Test fun noHorizonWhenLookingStraightDown() {
        assertNull(Level.roll(rot(0.0, -89.0)))
    }
}
