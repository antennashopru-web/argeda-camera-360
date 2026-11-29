package ru.argeda.camera360

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BitmapFactory
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.GLUtils
import android.opengl.Matrix
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.ShortBuffer
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin

/** Просмотр 360-фото: изображение натягивается на сферу изнутри, крутим пальцем, щипок — зум. */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class PanoGLView(context: Context, file: File) : GLSurfaceView(context) {
    private val renderer = PanoRenderer(file)

    /** Вызывается (в UI-потоке) при каждом изменении направления взгляда или зума. */
    var onViewChanged: ((yaw: Float, lookPitch: Float, fov: Float) -> Unit)? = null

    val yaw get() = renderer.yaw
    val lookPitch get() = -renderer.pitch
    val fov get() = renderer.fov

    private fun notifyView() = onViewChanged?.invoke(renderer.yaw, -renderer.pitch, renderer.fov)

    /** Повернуть взгляд. yaw — вправо от центра панорамы, градусы; lookPitch — вверх, градусы. */
    fun setView(yaw: Float, lookPitch: Float, fov: Float = renderer.fov) {
        renderer.yaw = normYaw(yaw)
        renderer.pitch = (-lookPitch).coerceIn(-89f, 89f)
        renderer.fov = fov.coerceIn(30f, 110f)
        notifyView()
    }

    /** Сменить панораму без пересоздания экрана. */
    fun setFile(f: File) {
        queueEvent { renderer.reload(f) }
    }

    private val scale = ScaleGestureDetector(context, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            renderer.fov = (renderer.fov / d.scaleFactor).coerceIn(30f, 110f)
            notifyView()
            return true
        }
    })
    private val gestures = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
        override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
            val k = renderer.fov / height.coerceAtLeast(1)
            renderer.yaw = normYaw(renderer.yaw + dx * k)
            renderer.pitch = (renderer.pitch + dy * k).coerceIn(-89f, 89f)
            notifyView()
            return true
        }

        override fun onDoubleTap(e: MotionEvent): Boolean {
            renderer.yaw = 0f; renderer.pitch = 0f; renderer.fov = 75f
            notifyView()
            return true
        }
    })

    init {
        setEGLContextClientVersion(2)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        scale.onTouchEvent(event)
        if (!scale.isInProgress) gestures.onTouchEvent(event)
        return true
    }
}

private fun normYaw(y: Float): Float {
    var v = y % 360f
    if (v > 180f) v -= 360f
    if (v < -180f) v += 360f
    return v
}

private class PanoRenderer(private var file: File) : GLSurfaceView.Renderer {
    fun reload(f: File) {
        file = f
        if (tex != 0) GLES20.glDeleteTextures(1, intArrayOf(tex), 0)
        tex = loadTexture()
    }

    @Volatile var yaw = 0f
    @Volatile var pitch = 0f
    @Volatile var fov = 75f
    @Volatile var loadFailed = false

    private var program = 0
    private var tex = 0
    private lateinit var vb: FloatBuffer
    private lateinit var ib: ShortBuffer
    private var indexCount = 0
    private var aspect = 1f
    private val proj = FloatArray(16)
    private val view = FloatArray(16)
    private val mvp = FloatArray(16)

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        GLES20.glClearColor(0.06f, 0.07f, 0.08f, 1f)
        program = buildProgram()
        buildSphere(48, 96)
        tex = loadTexture()
    }

    override fun onSurfaceChanged(gl: GL10?, w: Int, h: Int) {
        GLES20.glViewport(0, 0, w, h)
        aspect = w.toFloat() / h.coerceAtLeast(1)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
        Matrix.perspectiveM(proj, 0, fov, aspect, 0.1f, 10f)
        Matrix.setRotateM(view, 0, pitch, 1f, 0f, 0f)
        Matrix.rotateM(view, 0, yaw, 0f, 1f, 0f)
        Matrix.multiplyMM(mvp, 0, proj, 0, view, 0)

        GLES20.glUseProgram(program)
        val aPos = GLES20.glGetAttribLocation(program, "aPos")
        val aUv = GLES20.glGetAttribLocation(program, "aUv")
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(program, "uMvp"), 1, false, mvp, 0)
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, tex)
        GLES20.glUniform1i(GLES20.glGetUniformLocation(program, "uTex"), 0)

        vb.position(0)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 20, vb)
        GLES20.glEnableVertexAttribArray(aPos)
        vb.position(3)
        GLES20.glVertexAttribPointer(aUv, 2, GLES20.GL_FLOAT, false, 20, vb)
        GLES20.glEnableVertexAttribArray(aUv)
        ib.position(0)
        GLES20.glDrawElements(GLES20.GL_TRIANGLES, indexCount, GLES20.GL_UNSIGNED_SHORT, ib)
    }

    private fun buildSphere(rows: Int, cols: Int) {
        val v = FloatArray((rows + 1) * (cols + 1) * 5)
        var k = 0
        for (r in 0..rows) {
            val lat = Math.PI / 2 - Math.PI * r / rows
            for (c in 0..cols) {
                val lon = -Math.PI + 2 * Math.PI * c / cols
                v[k++] = (cos(lat) * sin(lon)).toFloat()
                v[k++] = sin(lat).toFloat()
                v[k++] = (-cos(lat) * cos(lon)).toFloat()
                v[k++] = c.toFloat() / cols
                v[k++] = r.toFloat() / rows
            }
        }
        val idx = ShortArray(rows * cols * 6)
        k = 0
        for (r in 0 until rows) for (c in 0 until cols) {
            val a = (r * (cols + 1) + c).toShort()
            val b = (a + cols + 1).toShort()
            idx[k++] = a; idx[k++] = b; idx[k++] = (a + 1).toShort()
            idx[k++] = (a + 1).toShort(); idx[k++] = b; idx[k++] = (b + 1).toShort()
        }
        indexCount = idx.size
        vb = ByteBuffer.allocateDirect(v.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().put(v)
        ib = ByteBuffer.allocateDirect(idx.size * 2).order(ByteOrder.nativeOrder()).asShortBuffer().put(idx)
    }

    private fun loadTexture(): Int {
        val max = IntArray(1)
        GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE, max, 0)
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        var sample = 1
        while (bounds.outWidth / sample > max[0].coerceAtLeast(2048)) sample *= 2
        loadFailed = bounds.outWidth <= 0
        val maxSide = max[0].coerceAtLeast(2048)
        val bmp = try {
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (e: OutOfMemoryError) {
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = sample * 2 })
        }?.let { b ->
            // слишком высокое изображение (не 2:1) тоже ограничиваем по высоте
            if (b.height > maxSide) android.graphics.Bitmap.createScaledBitmap(b, b.width * maxSide / b.height, maxSide, true)
                .also { if (it !== b) b.recycle() } else b
        }
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, ids[0])
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        if (bmp != null) {
            GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
            bmp.recycle()
        }
        return ids[0]
    }

    private fun buildProgram(): Int {
        val vs = """
            uniform mat4 uMvp;
            attribute vec3 aPos;
            attribute vec2 aUv;
            varying vec2 vUv;
            void main() { vUv = aUv; gl_Position = uMvp * vec4(aPos, 1.0); }
        """.trimIndent()
        val fs = """
            precision mediump float;
            uniform sampler2D uTex;
            varying vec2 vUv;
            void main() { gl_FragColor = texture2D(uTex, vUv); }
        """.trimIndent()
        fun shader(type: Int, src: String) = GLES20.glCreateShader(type).also {
            GLES20.glShaderSource(it, src); GLES20.glCompileShader(it)
        }
        return GLES20.glCreateProgram().also {
            GLES20.glAttachShader(it, shader(GLES20.GL_VERTEX_SHADER, vs))
            GLES20.glAttachShader(it, shader(GLES20.GL_FRAGMENT_SHADER, fs))
            GLES20.glLinkProgram(it)
        }
    }
}
