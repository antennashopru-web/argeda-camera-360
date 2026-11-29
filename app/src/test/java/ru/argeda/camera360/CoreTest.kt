package ru.argeda.camera360

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class CoreTest {
    private fun fakeJpeg(withExif: Boolean): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        out.write(byteArrayOf(0xFF.toByte(), 0xD8.toByte()))
        // APP0 JFIF
        out.write(byteArrayOf(0xFF.toByte(), 0xE0.toByte(), 0, 6, 'J'.code.toByte(), 'F'.code.toByte(), 'I'.code.toByte(), 'F'.code.toByte()))
        if (withExif) out.write(byteArrayOf(0xFF.toByte(), 0xE1.toByte(), 0, 6, 'E'.code.toByte(), 'x'.code.toByte(), 'i'.code.toByte(), 'f'.code.toByte()))
        out.write(byteArrayOf(0xFF.toByte(), 0xDB.toByte(), 0, 3, 1)) // DQT-заглушка
        out.write(byteArrayOf(0xFF.toByte(), 0xD9.toByte()))
        return out.toByteArray()
    }

    @Test fun xmpInsertedAfterExif() {
        val src = fakeJpeg(true)
        val res = PanoStorage.insertXmp(src, PanoStorage.gpanoXmp(4096, 2048))
        // SOI + APP0(8) + APP1 EXIF(8) => XMP начинается с позиции 18
        assertEquals(0xFF.toByte(), res[18]); assertEquals(0xE1.toByte(), res[19])
        val s = String(res, Charsets.ISO_8859_1)
        assertTrue(s.contains("http://ns.adobe.com/xap/1.0/\u0000"))
        assertTrue(s.contains("GPano:ProjectionType=\"equirectangular\""))
        assertTrue(s.contains("GPano:FullPanoWidthPixels=\"4096\""))
        // хвост файла не испорчен
        assertArrayEquals(src.copyOfRange(18, src.size), res.copyOfRange(res.size - (src.size - 18), res.size))
        val len = ((res[20].toInt() and 255) shl 8) or (res[21].toInt() and 255)
        assertEquals(0xFF.toByte(), res[20 + len]) // следующий маркер сразу после сегмента
    }

    @Test fun xmpReplacedNotDuplicated() {
        val once = PanoStorage.insertXmp(fakeJpeg(false), PanoStorage.gpanoXmp(100, 50))
        val twice = PanoStorage.insertXmp(once, PanoStorage.gpanoXmp(4096, 2048))
        val s = String(twice, Charsets.ISO_8859_1)
        assertEquals(1, Regex("ns.adobe.com/xap/1.0/\u0000").findAll(s).count())
        assertTrue(s.contains("FullPanoWidthPixels=\"4096\""))
    }

    @Test fun planCoversSphere() {
        val plan = TargetPlan.build()
        assertEquals(30, plan.size)
        // каждое направление сферы не дальше 40° от какой-нибудь точки съёмки
        val a = DoubleArray(3); val b = DoubleArray(3)
        var worst = 0.0
        for (lat in -90..90 step 5) for (lon in -180..180 step 5) {
            Geo.dirFromAngles(Math.toRadians(lon.toDouble()), Math.toRadians(lat.toDouble()), a)
            val best = plan.minOf { t ->
                Geo.dirFromAngles(Math.toRadians(t.yawDeg), Math.toRadians(t.pitchDeg), b)
                Math.toDegrees(Geo.angleBetween(a, b))
            }
            worst = maxOf(worst, best)
        }
        assertTrue("worst=$worst", worst < 40)
    }

    @Test fun projectionRoundTrip() {
        // телефон вертикально, смотрит на курс 30°, наклон 10° вверх
        val yaw = Math.toRadians(30.0); val pitch = Math.toRadians(10.0)
        val fwd = doubleArrayOf(cos(pitch) * sin(yaw), cos(pitch) * cos(yaw), sin(pitch))
        val right = doubleArrayOf(cos(yaw), -sin(yaw), 0.0)
        val up = doubleArrayOf(-sin(pitch) * sin(yaw), -sin(pitch) * cos(yaw), cos(pitch))
        // столбцы R: оси телефона x=right, y=up, z=-fwd в мировых координатах
        val r = FloatArray(9)
        for (i in 0..2) { r[i * 3] = right[i].toFloat(); r[i * 3 + 1] = up[i].toFloat(); r[i * 3 + 2] = (-fwd[i]).toFloat() }
        val f = DoubleArray(3); Geo.forward(r, f)
        assertEquals(30.0, Math.toDegrees(Geo.yawOf(f)), 1e-3)
        val d = DoubleArray(3); Geo.worldToDevice(r, f[0], f[1], f[2], d)
        assertEquals(-1.0, d[2], 1e-5); assertEquals(0.0, d[0], 1e-5)
        // точка правее по курсу должна попасть в правую половину кадра (x > 0)
        val w = DoubleArray(3); Geo.dirFromAngles(yaw + 0.2, pitch, w)
        Geo.worldToDevice(r, w[0], w[1], w[2], d)
        assertTrue(d[0] > 0)
    }
}
