package ru.argeda.camera360

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Хранение панорам: копия в памяти приложения (для встроенной галереи)
 * и копия в общей галерее телефона (Pictures/ARGEDA Camera 360).
 * В JPEG записываются метаданные GPano (XMP), по которым Google Фото,
 * Facebook, VK и другие узнают 360-фото.
 */
object PanoStorage {
    const val ALBUM = "ARGEDA Camera 360"
    const val SOFTWARE = "ARGEDA Камера 360"

    fun dir(context: Context): File = File(context.filesDir, "panos").apply { mkdirs() }

    fun list(context: Context): List<File> =
        dir(context).listFiles { f -> f.extension.equals("jpg", true) }
            ?.sortedByDescending { it.lastModified() } ?: emptyList()

    /** Сохраняет панораму. Возвращает локальный файл и признак, что копия попала в галерею. */
    fun save(context: Context, bmp: Bitmap): Pair<File, Boolean> {
        val name = "ARGEDA360_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".jpg"
        val file = File(dir(context), name)
        file.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }

        // EXIF: производитель/модель и дата (некоторые сервисы требуют их для 360).
        runCatching {
            val exif = ExifInterface(file)
            exif.setAttribute(ExifInterface.TAG_MAKE, Build.MANUFACTURER)
            exif.setAttribute(ExifInterface.TAG_MODEL, Build.MODEL)
            exif.setAttribute(ExifInterface.TAG_SOFTWARE, SOFTWARE)
            val dt = SimpleDateFormat("yyyy:MM:dd HH:mm:ss", Locale.US).format(Date())
            exif.setAttribute(ExifInterface.TAG_DATETIME, dt)
            exif.setAttribute(ExifInterface.TAG_DATETIME_ORIGINAL, dt)
            exif.saveAttributes()
        }
        val bytes = insertXmp(file.readBytes(), gpanoXmp(bmp.width, bmp.height))
        file.writeBytes(bytes)

        val inGallery = runCatching { saveToGallery(context, name, bytes) }.isSuccess
        return file to inGallery
    }

    private fun saveToGallery(context: Context, name: String, bytes: ByteArray) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/" + ALBUM)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: error("MediaStore insert failed")
            resolver.openOutputStream(uri)!!.use { it.write(bytes) }
            values.clear()
            values.put(MediaStore.Images.Media.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
        } else {
            @Suppress("DEPRECATION")
            val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), ALBUM)
            dir.mkdirs()
            val f = File(dir, name)
            f.writeBytes(bytes)
            MediaScannerConnection.scanFile(context, arrayOf(f.absolutePath), arrayOf("image/jpeg"), null)
        }
    }

    /** Результат импорта: файл и признак, что пропорции не 2:1 (возможно, не 360-фото). */
    data class Imported(val file: File, val notPano: Boolean)

    /**
     * Импорт 360-фото из галереи телефона (например, снятого 360-камерой Insta360, Ricoh Theta, DJI).
     * Файл копируется в приложение. Если у 360-фото нет метаданных GPano, они добавляются —
     * тогда соцсети и Google Фото покажут его как 360 при отправке из приложения.
     */
    fun importFrom(context: Context, uri: Uri): Imported {
        val bytes = context.contentResolver.openInputStream(uri)!!.use { it.readBytes() }
        val b = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
        android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size, b)
        require(b.outWidth > 0 && b.outHeight > 0) { "Этот файл не удалось прочитать как фото" }
        val ratio = b.outWidth.toFloat() / b.outHeight
        val notPano = ratio !in 1.9f..2.1f
        val isJpeg = bytes.size > 3 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte()
        val base = displayName(context, uri)?.substringBeforeLast('.')?.replace(Regex("[^\\p{L}\\p{N}_.-]"), "_")?.take(60)
            ?: ("IMPORT_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()))
        var file = File(dir(context), "$base.jpg")
        var n = 2
        while (file.exists()) file = File(dir(context), "${base}_${n++}.jpg")
        val out: ByteArray = when {
            !isJpeg -> {
                // PNG/WEBP/HEIC → JPEG
                val bmp = android.graphics.BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                    ?: error("Этот файл не удалось прочитать как фото")
                val bos = ByteArrayOutputStream()
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, bos)
                bmp.recycle()
                if (notPano) bos.toByteArray() else insertXmp(bos.toByteArray(), gpanoXmp(b.outWidth, b.outHeight))
            }
            !notPano && !hasGpano(bytes) -> insertXmp(bytes, gpanoXmp(b.outWidth, b.outHeight))
            else -> bytes
        }
        file.writeBytes(out)
        return Imported(file, notPano)
    }

    /** Есть ли в JPEG метаданные 360 (GPano). Ищем в начале файла, где лежат APP-сегменты. */
    fun hasGpano(jpeg: ByteArray): Boolean {
        val head = String(jpeg, 0, minOf(jpeg.size, 256 * 1024), Charsets.ISO_8859_1)
        return head.contains("GPano:ProjectionType") || head.contains("<GPano:ProjectionType")
    }

    private fun displayName(context: Context, uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()?.takeIf { it.isNotBlank() }

    fun uriFor(context: Context, file: File): Uri =
        FileProvider.getUriForFile(context, context.packageName + ".fileprovider", file)

    fun shareIntent(context: Context, file: File): Intent {
        val uri = uriFor(context, file)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, "Отправить 360-фото — ARGEDA")
    }

    fun openWithIntent(context: Context, file: File): Intent {
        val view = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uriFor(context, file), "image/jpeg")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(view, "Открыть в приложении")
    }

    fun exportTo(context: Context, file: File, target: Uri) {
        context.contentResolver.openOutputStream(target)!!.use { out ->
            file.inputStream().use { it.copyTo(out) }
        }
    }

    fun gpanoXmp(w: Int, h: Int): String = """<?xpacket begin="" id="W5M0MpCehiHzreSzNTczkc9d"?>
<x:xmpmeta xmlns:x="adobe:ns:meta/" x:xmptk="$SOFTWARE">
 <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
  <rdf:Description rdf:about=""
    xmlns:GPano="http://ns.google.com/photos/1.0/panorama/"
    GPano:UsePanoramaViewer="True"
    GPano:CaptureSoftware="$SOFTWARE"
    GPano:StitchingSoftware="$SOFTWARE"
    GPano:ProjectionType="equirectangular"
    GPano:PoseHeadingDegrees="0.0"
    GPano:InitialViewHeadingDegrees="0"
    GPano:InitialViewPitchDegrees="0"
    GPano:InitialViewRollDegrees="0"
    GPano:InitialHorizontalFOVDegrees="75.0"
    GPano:CroppedAreaLeftPixels="0"
    GPano:CroppedAreaTopPixels="0"
    GPano:CroppedAreaImageWidthPixels="$w"
    GPano:CroppedAreaImageHeightPixels="$h"
    GPano:FullPanoWidthPixels="$w"
    GPano:FullPanoHeightPixels="$h"/>
 </rdf:RDF>
</x:xmpmeta>
<?xpacket end="w"?>"""

    /** Вставляет сегмент APP1/XMP в JPEG сразу после SOI и EXIF (если он есть). */
    fun insertXmp(jpeg: ByteArray, xmp: String): ByteArray {
        require(jpeg[0] == 0xFF.toByte() && jpeg[1] == 0xD8.toByte()) { "Not a JPEG" }
        val header = "http://ns.adobe.com/xap/1.0/\u0000".toByteArray(Charsets.US_ASCII)
        val payload = xmp.toByteArray(Charsets.UTF_8)
        val segLen = 2 + header.size + payload.size
        require(segLen <= 0xFFFF)
        var pos = 2
        // пропускаем APP0 (JFIF) и APP1 (EXIF), чтобы XMP шёл после них
        while (pos + 4 <= jpeg.size && jpeg[pos] == 0xFF.toByte()) {
            val m = jpeg[pos + 1].toInt() and 0xFF
            if (m != 0xE0 && m != 0xE1) break
            val len = ((jpeg[pos + 2].toInt() and 0xFF) shl 8) or (jpeg[pos + 3].toInt() and 0xFF)
            if (m == 0xE1) {
                val isXmp = String(jpeg, pos + 4, minOf(header.size, jpeg.size - pos - 4), Charsets.US_ASCII)
                    .startsWith("http://ns.adobe.com/xap/1.0/")
                if (isXmp) {
                    // уже есть XMP — заменяем его
                    val outXmp = ByteArrayOutputStream()
                    outXmp.write(jpeg, 0, pos)
                    writeSeg(outXmp, header, payload, segLen)
                    outXmp.write(jpeg, pos + 2 + len, jpeg.size - pos - 2 - len)
                    return outXmp.toByteArray()
                }
            }
            pos += 2 + len
        }
        val out = ByteArrayOutputStream(jpeg.size + segLen + 2)
        out.write(jpeg, 0, pos)
        writeSeg(out, header, payload, segLen)
        out.write(jpeg, pos, jpeg.size - pos)
        return out.toByteArray()
    }

    private fun writeSeg(out: ByteArrayOutputStream, header: ByteArray, payload: ByteArray, segLen: Int) {
        out.write(0xFF); out.write(0xE1)
        out.write((segLen shr 8) and 0xFF); out.write(segLen and 0xFF)
        out.write(header); out.write(payload)
    }
}
