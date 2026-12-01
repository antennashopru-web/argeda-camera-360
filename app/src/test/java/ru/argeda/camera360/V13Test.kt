package ru.argeda.camera360

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class V13Test {
    private val RED = 0xFFFF0000.toInt()
    private val BLUE = 0xFF0000FF.toInt()

    @Test fun nadirLogoCoversOnlyBottomCircle() {
        val w = 360; val h = 180
        val px = IntArray(w * h) { BLUE }
        val lw = 64
        val logo = IntArray(lw * lw) { RED }
        NadirLogo.apply(px, w, h, logo, lw, lw, 20.0)
        // самый низ (надир) — логотип
        assertEquals(RED, px[(h - 1) * w + 10])
        assertEquals(RED, px[(h - 1) * w + 200])
        // 15° от надира — ещё логотип; 25° — уже панорама
        assertEquals(RED, px[(h - 15) * w + 90])
        assertEquals(BLUE, px[(h - 26) * w + 90])
        // горизонт и верх не тронуты
        assertTrue((0 until w * (h / 2)).all { px[it] == BLUE })
    }

    @Test fun nadirLogoTransparentPartsKeepPano() {
        val w = 200; val h = 100
        val px = IntArray(w * h) { BLUE }
        val logo = IntArray(16 * 16) { 0x00FF0000 } // полностью прозрачный
        NadirLogo.apply(px, w, h, logo, 16, 16, 30.0)
        assertTrue(px.all { it == BLUE })
    }

    @Test fun nadirLogoIsUprightTowardsPanoCenter() {
        // Верх логотипа (v > 0) должен смотреть на центр панорамы (lon = 0, x = w/2).
        val w = 360; val h = 180; val lw = 64
        val logo = IntArray(lw * lw) { i -> if (i / lw < lw / 2) RED else BLUE } // верхняя половина красная
        val px = IntArray(w * h)
        NadirLogo.apply(px, w, h, logo, lw, lw, 30.0)
        val y = h - 10 // 10° от надира
        assertEquals(RED, px[y * w + w / 2])      // по направлению «вперёд»
        assertEquals(BLUE, px[y * w + 5])         // назад (lon ≈ ±180°)
    }

    @Test fun gpanoDetection() {
        val plain = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xD9.toByte())
        assertFalse(PanoStorage.hasGpano(plain))
        val withXmp = PanoStorage.insertXmp(plain, PanoStorage.gpanoXmp(8000, 4000))
        assertTrue(PanoStorage.hasGpano(withXmp))
    }

    @Test fun versionCompareForUpdate() {
        assertTrue(UpdateChecker.compare("1.3", "1.2.1") > 0)
        assertTrue(UpdateChecker.compare("1.2.1", "1.3") < 0)
    }
}
