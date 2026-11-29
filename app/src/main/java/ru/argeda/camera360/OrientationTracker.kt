package ru.argeda.camera360

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager

/** Читает ориентацию телефона (гироскоп + акселерометр через «вектор вращения»). */
class OrientationTracker(context: Context) : SensorEventListener {
    private val sm = context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val sensor: Sensor? =
        sm.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    val available: Boolean get() = sensor != null

    private val matrix = FloatArray(9)
    @Volatile var hasData = false
        private set

    /** Скорость поворота, градусы в секунду (сглаженная). */
    @Volatile var angularSpeedDeg = 0.0
        private set

    private var lastFwd = DoubleArray(3)
    private var lastTs = 0L
    private val tmp = DoubleArray(3)

    var listener: (() -> Unit)? = null

    fun start() {
        sensor?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() {
        sm.unregisterListener(this)
    }

    /** Копия текущей матрицы поворота (телефон -> мир). */
    fun snapshot(): FloatArray = synchronized(matrix) { matrix.copyOf() }

    override fun onSensorChanged(event: SensorEvent) {
        synchronized(matrix) { SensorManager.getRotationMatrixFromVector(matrix, event.values) }
        Geo.forward(matrix, tmp)
        if (lastTs != 0L) {
            val dt = (event.timestamp - lastTs) / 1e9
            if (dt > 0) {
                val deg = Math.toDegrees(Geo.angleBetween(tmp, lastFwd)) / dt
                angularSpeedDeg = angularSpeedDeg * 0.8 + deg * 0.2
            }
        }
        lastFwd[0] = tmp[0]; lastFwd[1] = tmp[1]; lastFwd[2] = tmp[2]
        lastTs = event.timestamp
        hasData = true
        listener?.invoke()
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
