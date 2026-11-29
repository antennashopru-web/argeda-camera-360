package ru.argeda.camera360

import android.content.Context
import android.util.Base64OutputStream
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.io.OutputStreamWriter
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Виртуальный тур: набор 360-панорам («точек»), связанных переходами.
 *
 * Углы (как в формате tour.json):
 *  yaw   — градусы, −180…180, 0 = центр панорамы, плюс = вправо;
 *  pitch — градусы, −90…90, плюс = вверх.
 * Пиксель панорамы W×H: x = (yaw + 180) / 360 · W, y = (90 − pitch) / 180 · H.
 */
data class Hotspot(
    var target: String,
    var yaw: Double,
    var pitch: Double,
    var label: String = "",
)

data class Scene(
    val id: String,
    var title: String,
    var floor: String,
    var image: String, // путь внутри тура, напр. "panos/s1.jpg"
    var initialYaw: Double = 0.0,
    var initialPitch: Double = 0.0,
    val hotspots: MutableList<Hotspot> = mutableListOf(),
)

data class Tour(
    val id: String,
    var name: String,
    var startScene: String?,
    val scenes: MutableList<Scene> = mutableListOf(),
) {
    fun scene(id: String?) = scenes.firstOrNull { it.id == id }

    fun floors(): List<String> = scenes.map { it.floor }.distinct().sortedWith(compareBy({ it.toIntOrNull() ?: Int.MAX_VALUE }, { it }))

    fun toJson(): JSONObject = JSONObject().apply {
        put("format", FORMAT)
        put("version", VERSION)
        put("id", id)
        put("name", name)
        put("startScene", startScene ?: scenes.firstOrNull()?.id ?: JSONObject.NULL)
        put("floors", JSONArray().apply { floors().forEach { put(JSONObject().put("id", it).put("name", floorName(it))) } })
        put("scenes", JSONArray().apply {
            scenes.forEach { s ->
                put(JSONObject().apply {
                    put("id", s.id)
                    put("title", s.title)
                    put("floor", s.floor)
                    put("image", s.image)
                    put("initialYaw", round(s.initialYaw))
                    put("initialPitch", round(s.initialPitch))
                    put("hotspots", JSONArray().apply {
                        s.hotspots.forEach { h ->
                            put(JSONObject().put("type", "scene").put("target", h.target)
                                .put("yaw", round(h.yaw)).put("pitch", round(h.pitch)).put("label", h.label))
                        }
                    })
                })
            }
        })
    }

    companion object {
        const val FORMAT = "argeda-tour"
        const val VERSION = 1

        fun floorName(f: String) = if (f.toIntOrNull() != null) "Этаж $f" else f

        private fun round(v: Double) = Math.round(v * 10) / 10.0

        fun fromJson(j: JSONObject): Tour {
            val t = Tour(j.optString("id", newId()), j.optString("name", "Тур"), j.optString("startScene").ifEmpty { null })
            val arr = j.optJSONArray("scenes") ?: JSONArray()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val s = Scene(
                    o.getString("id"), o.optString("title"), o.optString("floor", "1"), o.getString("image"),
                    o.optDouble("initialYaw", 0.0), o.optDouble("initialPitch", 0.0),
                )
                val hs = o.optJSONArray("hotspots") ?: JSONArray()
                for (k in 0 until hs.length()) {
                    val h = hs.getJSONObject(k)
                    if (h.optString("type", "scene") != "scene") continue
                    s.hotspots += Hotspot(h.getString("target"), h.optDouble("yaw"), h.optDouble("pitch"), h.optString("label"))
                }
                t.scenes += s
            }
            return t
        }

        fun newId(): String = UUID.randomUUID().toString().replace("-", "").take(10)
    }
}

/** Хранение туров: filesDir/tours/<id>/tour.json + panos/<id>.jpg */
object TourStore {
    fun root(c: Context) = File(c.filesDir, "tours").apply { mkdirs() }
    fun dir(c: Context, id: String) = File(root(c), id)
    fun imageFile(c: Context, t: Tour, s: Scene) = File(dir(c, t.id), s.image)

    fun list(c: Context): List<Tour> = root(c).listFiles()?.mapNotNull { d ->
        runCatching { Tour.fromJson(JSONObject(File(d, "tour.json").readText())) }.getOrNull()
    }?.sortedByDescending { File(dir(c, it.id), "tour.json").lastModified() } ?: emptyList()

    fun load(c: Context, id: String): Tour? =
        runCatching { Tour.fromJson(JSONObject(File(dir(c, id), "tour.json").readText())) }.getOrNull()

    fun create(c: Context, name: String): Tour {
        val t = Tour(Tour.newId(), name.ifBlank { "Тур" }, null)
        save(c, t)
        return t
    }

    @Synchronized
    fun save(c: Context, t: Tour) {
        val d = dir(c, t.id).apply { mkdirs() }
        val tmp = File(d, "tour.json.tmp")
        tmp.writeText(t.toJson().toString(2))
        tmp.renameTo(File(d, "tour.json"))
    }

    fun delete(c: Context, t: Tour) = dir(c, t.id).deleteRecursively()

    /** Добавляет панораму (копию файла) как новую точку тура. */
    fun addScene(c: Context, t: Tour, pano: File, title: String, floor: String): Scene {
        val id = "s" + Tour.newId()
        val rel = "panos/$id.jpg"
        val dst = File(dir(c, t.id), rel).apply { parentFile?.mkdirs() }
        pano.copyTo(dst, overwrite = true)
        val s = Scene(id, title, floor, rel)
        t.scenes += s
        if (t.startScene == null) t.startScene = id
        save(c, t)
        return s
    }

    fun removeScene(c: Context, t: Tour, s: Scene) {
        t.scenes.remove(s)
        t.scenes.forEach { o -> o.hotspots.removeAll { it.target == s.id } }
        if (t.startScene == s.id) t.startScene = t.scenes.firstOrNull()?.id
        File(dir(c, t.id), s.image).delete()
        save(c, t)
    }

    /**
     * Связывает две точки: в [from] переход на [to] по направлению yaw/pitch,
     * в [to] — обратный переход. Если съёмку новой точки начинали лицом по ходу движения,
     * обратный путь находится сзади (yaw 180°) — это значение по умолчанию, его можно поправить.
     */
    fun link(from: Scene, to: Scene, yaw: Double, pitch: Double, backYaw: Double? = null) {
        from.hotspots.removeAll { it.target == to.id }
        from.hotspots += Hotspot(to.id, yaw, pitch.coerceIn(-60.0, 30.0), to.title)
        if (to.hotspots.none { it.target == from.id }) {
            to.hotspots += Hotspot(from.id, backYaw ?: 180.0, -10.0, from.title)
        }
    }

    fun wrap(y: Double): Double { var v = y % 360.0; if (v > 180) v -= 360; if (v < -180) v += 360; return v }

    // ---------- Экспорт ----------

    fun readme(): String = TOUR_FORMAT_DOC

    /** ZIP-пакет: tour.json, panos/<id>.jpg, index.html (просмотрщик для сайта), FORMAT.md */
    fun exportZip(c: Context, t: Tour, out: OutputStream) {
        ZipOutputStream(out.buffered()).use { z ->
            fun put(name: String, bytes: ByteArray) { z.putNextEntry(ZipEntry(name)); z.write(bytes); z.closeEntry() }
            put("tour.json", t.toJson().toString(2).toByteArray())
            put("index.html", viewerHtml(c, null).toByteArray())
            put("FORMAT.md", readme().toByteArray())
            t.scenes.forEach { s ->
                val f = imageFile(c, t, s)
                if (f.exists()) {
                    z.putNextEntry(ZipEntry(s.image))
                    f.inputStream().use { it.copyTo(z) }
                    z.closeEntry()
                }
            }
        }
    }

    /** Один HTML-файл со всеми панорамами внутри — открывается двойным щелчком, без интернета. */
    fun exportSingleHtml(c: Context, t: Tour, out: OutputStream) {
        val tpl = c.assets.open("tour-viewer.html").bufferedReader().use { it.readText() }
        val marker = "/*TOUR_DATA*/"
        val i = tpl.indexOf(marker)
        val w = OutputStreamWriter(out.buffered(), Charsets.UTF_8)
        w.write(tpl, 0, i)
        // window.TOUR = {...}; window.TOUR_IMAGES = {"panos/x.jpg": "data:image/jpeg;base64,..."}
        w.write("window.TOUR = ")
        w.write(t.toJson().toString())
        w.write(";\nwindow.TOUR_IMAGES = {")
        t.scenes.forEachIndexed { k, s ->
            if (k > 0) w.write(",")
            w.write(JSONObject.quote(s.image))
            w.write(":\"data:image/jpeg;base64,")
            w.flush()
            val f = imageFile(c, t, s)
            if (f.exists()) {
                val b64 = Base64OutputStream(NonClosing(out), android.util.Base64.NO_WRAP)
                f.inputStream().use { it.copyTo(b64) }
                b64.close()
            }
            w.write("\"")
        }
        w.write("};\n")
        w.write(tpl, i + marker.length, tpl.length - i - marker.length)
        w.flush()
    }

    private fun viewerHtml(c: Context, inline: String?): String {
        val tpl = c.assets.open("tour-viewer.html").bufferedReader().use { it.readText() }
        return tpl.replace("/*TOUR_DATA*/", inline ?: "")
    }

    private class NonClosing(private val o: OutputStream) : OutputStream() {
        override fun write(b: Int) = o.write(b)
        override fun write(b: ByteArray, off: Int, len: Int) = o.write(b, off, len)
        override fun flush() = o.flush()
        override fun close() { o.flush() }
    }
}
