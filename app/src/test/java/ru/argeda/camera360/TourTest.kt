package ru.argeda.camera360

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class TourTest {
    private fun sample(): Tour {
        val t = Tour("t1", "Гостиница", null)
        val a = Scene("s1", "Вход", "1", "panos/s1.jpg")
        val b = Scene("s2", "Коридор", "1", "panos/s2.jpg")
        val c = Scene("s3", "Номер 201", "2", "panos/s3.jpg")
        t.scenes += listOf(a, b, c)
        t.startScene = "s1"
        TourStore.link(a, b, 30.0, -5.0)
        TourStore.link(b, c, -90.0, 0.0)
        return t
    }

    @Test fun linkCreatesBothDirections() {
        val t = sample()
        val a = t.scene("s1")!!; val b = t.scene("s2")!!
        val fwd = a.hotspots.single { it.target == "s2" }
        assertEquals(30.0, fwd.yaw, 1e-9)
        assertEquals("Коридор", fwd.label)
        val back = b.hotspots.single { it.target == "s1" }
        assertEquals(180.0, back.yaw, 1e-9)
        // повторная связь не дублирует стрелки
        TourStore.link(a, b, 40.0, 0.0)
        assertEquals(1, a.hotspots.count { it.target == "s2" })
        assertEquals(1, b.hotspots.count { it.target == "s1" })
    }

    @Test fun jsonRoundTrip() {
        val t = sample()
        val j = JSONObject(t.toJson().toString())
        assertEquals("argeda-tour", j.getString("format"))
        assertEquals(1, j.getInt("version"))
        assertEquals(2, j.getJSONArray("floors").length())
        val back = Tour.fromJson(j)
        assertEquals(t.name, back.name)
        assertEquals("s1", back.startScene)
        assertEquals(3, back.scenes.size)
        val h = back.scene("s2")!!.hotspots.first { it.target == "s3" }
        assertEquals(-90.0, h.yaw, 1e-9)
        assertNotNull(back.scene("s3"))
        assertEquals(listOf("1", "2"), back.floors())
    }

    @Test fun unknownHotspotTypesIgnored() {
        val j = JSONObject(sample().toJson().toString())
        j.getJSONArray("scenes").getJSONObject(0).getJSONArray("hotspots")
            .put(JSONObject().put("type", "info").put("yaw", 0).put("pitch", 0).put("text", "x"))
        val t = Tour.fromJson(j)
        assertEquals(1, t.scene("s1")!!.hotspots.size)
    }
}
