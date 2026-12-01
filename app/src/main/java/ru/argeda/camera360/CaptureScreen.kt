package ru.argeda.camera360

import android.annotation.SuppressLint
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.util.Size
import android.view.HapticFeedbackConstants
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.SurfaceOrientedMeteringPointFactory
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.core.resolutionselector.AspectRatioStrategy
import androidx.camera.core.resolutionselector.ResolutionSelector
import androidx.camera.core.resolutionselector.ResolutionStrategy
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.min

private val Yellow = Color(0xFFFFD54F)
private val Green = Color(0xFF66BB6A)

@SuppressLint("RestrictedApi")
@androidx.annotation.OptIn(ExperimentalCamera2Interop::class)
@Composable
fun CaptureScreen(
    session: CaptureSession,
    onCancel: () -> Unit,
    onDone: () -> Unit,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val view = LocalView.current
    val tracker = remember { OrientationTracker(context) }
    // Общий фоновый поток (не закрывается при выходе с экрана — иначе
    // ответ камеры о снятом кадре может прийти в уже закрытый поток и уронить приложение).
    val executor = CaptureSession.worker
    var provider by remember { mutableStateOf<ProcessCameraProvider?>(null) }
    var tick by remember { mutableLongStateOf(0L) }
    var camera by remember { mutableStateOf<Camera?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    val previewView = remember {
        PreviewView(context).apply {
            scaleType = PreviewView.ScaleType.FIT_CENTER
            implementationMode = PreviewView.ImplementationMode.COMPATIBLE
        }
    }
    val imageCapture = remember {
        ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY)
                    .setResolutionStrategy(
                        ResolutionStrategy(Size(2048, 1536), ResolutionStrategy.FALLBACK_RULE_CLOSEST_HIGHER_THEN_LOWER)
                    ).build()
            )
            .build()
    }

    /** Последнее расстояние фокусировки из кадров превью (диоптрии), для фиксации фокуса. */
    val focusState = remember { FocusState() }
    val showLevel = remember { Settings.levelEnabled(context) }

    /**
     * После первого кадра фиксируем экспозицию, баланс белого и фокус —
     * чтобы все кадры сферы были одинаковыми по яркости и резкости.
     */
    fun lockExposure() {
        val cam = camera ?: return
        val dist = focusState.distance
        val manualFocus = focusState.manualSupported && dist != null
        runCatching {
            val b = CaptureRequestOptions.Builder()
                .setCaptureRequestOption(CaptureRequest.CONTROL_AE_LOCK, true)
                .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_LOCK, true)
            if (manualFocus) {
                b.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
                b.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, dist!!)
            }
            Camera2CameraControl.from(cam.cameraControl).setCaptureRequestOptions(b.build())
        }
        if (!manualFocus) runCatching {
            // Запасной путь: сфокусироваться по центру и не сбрасывать фокус до конца съёмки.
            val pt = SurfaceOrientedMeteringPointFactory(1f, 1f).createPoint(0.5f, 0.5f)
            cam.cameraControl.startFocusAndMetering(
                FocusMeteringAction.Builder(pt, FocusMeteringAction.FLAG_AF).disableAutoCancel().build()
            )
        }
        focusState.locked = true
    }

    fun shoot(index: Int) {
        if (session.busy || camera == null || !tracker.hasData) return
        session.busy = true
        val rot = tracker.snapshot()
        view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
        imageCapture.takePicture(executor, object : ImageCapture.OnImageCapturedCallback() {
            override fun onCaptureSuccess(image: ImageProxy) {
                try {
                    val deg = image.imageInfo.rotationDegrees
                    val bmp = image.toBitmap()
                    image.close()
                    val first = session.shots.isEmpty()
                    session.addShot(index, rot, bmp, deg)
                    bmp.recycle()
                    ContextCompat.getMainExecutor(context).execute {
                        if (first) lockExposure()
                        session.busy = false
                        if (session.finished && lifecycleOwner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)) onDone()
                    }
                } catch (t: Throwable) {
                    image.close()
                    ContextCompat.getMainExecutor(context).execute {
                        session.busy = false
                        error = "Ошибка кадра: ${t.message}"
                    }
                }
            }

            override fun onError(exception: ImageCaptureException) {
                CrashLog.record(context, "Ошибка камеры при съёмке кадра", exception)
                ContextCompat.getMainExecutor(context).execute {
                    session.busy = false
                    error = "Камера: ${exception.message}"
                }
            }
        })
    }

    LaunchedEffect(Unit) {
        val prov = try {
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { ProcessCameraProvider.getInstance(context).get() }
        } catch (t: Throwable) {
            error = "Не удалось открыть камеру: ${t.message}"; return@LaunchedEffect
        }
        provider = prov
        val previewBuilder = Preview.Builder()
            .setResolutionSelector(
                ResolutionSelector.Builder()
                    .setAspectRatioStrategy(AspectRatioStrategy.RATIO_4_3_FALLBACK_AUTO_STRATEGY).build()
            )
        // Запоминаем текущее расстояние фокуса, чтобы потом зафиксировать именно его.
        Camera2Interop.Extender(previewBuilder).setSessionCaptureCallback(object : android.hardware.camera2.CameraCaptureSession.CaptureCallback() {
            override fun onCaptureCompleted(
                s: android.hardware.camera2.CameraCaptureSession,
                r: android.hardware.camera2.CaptureRequest,
                result: android.hardware.camera2.TotalCaptureResult,
            ) {
                if (!focusState.locked) result.get(android.hardware.camera2.CaptureResult.LENS_FOCUS_DISTANCE)?.let { focusState.distance = it }
            }
        })
        val preview = previewBuilder.build()
        preview.surfaceProvider = previewView.surfaceProvider
        try {
            prov.unbindAll()
            val cam = prov.bindToLifecycle(lifecycleOwner, CameraSelector.DEFAULT_BACK_CAMERA, preview, imageCapture)
            camera = cam
            // Фокусное расстояние из характеристик камеры -> поле зрения.
            runCatching {
                val minFocus = Camera2CameraInfo.from(cam.cameraInfo)
                    .getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
                focusState.manualSupported = minFocus > 0f
            }
            runCatching {
                val info = Camera2CameraInfo.from(cam.cameraInfo)
                val focal = info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)!!.first()
                val phys = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)!!
                val pixArr = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_PIXEL_ARRAY_SIZE)!!
                val active = info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)!!
                val activeW = phys.width * active.width() / pixArr.width
                val activeH = phys.height * active.height() / pixArr.height
                // Кадр 4:3 вписан в активную область; длинная сторона кадра:
                val longMm = if (activeW / activeH > 4f / 3f) activeH * 4f / 3f else activeW
                val fn = focal / longMm
                if (fn in 0.4f..2.0f) session.focalNorm = fn.toDouble()
            }
        } catch (t: Throwable) {
            error = "Не удалось открыть камеру: ${t.message}"
        }
    }

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        tracker.listener = {
            tick = System.nanoTime()
            val idx = session.update(tracker.snapshot(), tracker.angularSpeedDeg, System.currentTimeMillis())
            if (idx >= 0) shoot(idx)
        }
        tracker.start()
        onDispose {
            tracker.listener = null
            tracker.stop()
            view.keepScreenOn = false
            runCatching { provider?.unbindAll() }
        }
    }

    Box(Modifier.fillMaxSize().background(Color.Black)) {
        Column(Modifier.fillMaxSize().systemBarsPadding()) {
            // Верхняя панель
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onCancel) { Icon(Icons.Default.Close, "Отмена", tint = Color.White) }
                Column(Modifier.weight(1f)) {
                    Text(
                        "Кадр ${session.capturedCount} из ${session.total}",
                        color = Color.White, fontWeight = FontWeight.SemiBold,
                    )
                    LinearProgressIndicator(
                        progress = { session.capturedCount / session.total.toFloat() },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                    )
                }
                Spacer(Modifier.size(8.dp))
                Button(onClick = onDone, enabled = session.shotCount >= 2 && !session.busy) {
                    Icon(Icons.Default.Check, null); Text(" Готово")
                }
            }

            Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Box(Modifier.fillMaxWidth().aspectRatio(3f / 4f)) {
                    AndroidView({ previewView }, Modifier.fillMaxSize())
                    GuideOverlay(session, tracker, tick)
                    if (showLevel) LevelOverlay(session, tracker, tick)
                }
            }

            val speedHigh = tracker.angularSpeedDeg > CaptureSession.MAX_SPEED_DEG * 1.5
            @Suppress("UNUSED_VARIABLE") val t0 = tick
            val tilted = tracker.hasData && run {
                // наклон «вбок»: насколько ось x телефона отклонилась от горизонта
                val r = tracker.snapshot()
                kotlin.math.abs(Math.toDegrees(kotlin.math.asin(r[6].toDouble().coerceIn(-1.0, 1.0)))) > 25 &&
                    kotlin.math.abs(r[8]) < 0.8f
            }
            Text(
                text = when {
                    error != null -> error!!
                    !tracker.available -> "На телефоне нет гироскопа/датчика поворота — авто-съёмка недоступна. Снимайте кнопкой."
                    session.capturedCount == 0 -> "Держите телефон вертикально на уровне глаз. Наведите круг на жёлтую точку и замрите — кадр снимется сам."
                    speedHigh -> "Медленнее…"
                    tilted -> "Держите телефон ровно, без наклона вбок"
                    else -> "Поворачивайтесь на месте, вращая телефон вокруг объектива. Ведите круг к жёлтой точке."
                },
                color = if (error != null) Color(0xFFFF8A80) else Color.White,
                textAlign = TextAlign.Center, fontSize = 15.sp,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
            )
            Box(Modifier.fillMaxWidth().padding(bottom = 16.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(68.dp).border(4.dp, Color.White, CircleShape).padding(6.dp)
                        .background(if (session.busy) Color.Gray else Color.White, CircleShape)
                ) {
                    IconButton(onClick = { shoot(-1) }, modifier = Modifier.fillMaxSize()) {}
                }
            }
        }
    }
}

@Composable
private fun GuideOverlay(session: CaptureSession, tracker: OrientationTracker, tick: Long) {
    val f = remember { DoubleArray(3) }
    val t = remember { DoubleArray(3) }
    val d = remember { DoubleArray(3) }
    Canvas(Modifier.fillMaxSize()) {
        @Suppress("UNUSED_EXPRESSION") tick
        if (!tracker.hasData) return@Canvas
        val r = tracker.snapshot()
        Geo.forward(r, f)
        val curYaw = Geo.yawOf(f)
        val cx = size.width / 2; val cy = size.height / 2
        val fpx = (session.focalNorm * size.height).toFloat()
        val next = session.nextIndex

        fun project(i: Int): Offset? {
            session.targetDir(i, curYaw, t)
            Geo.worldToDevice(r, t[0], t[1], t[2], d)
            if (d[2] > -0.05) return null
            val inv = 1.0 / -d[2]
            return Offset((cx + fpx * d[0] * inv).toFloat(), (cy - fpx * d[1] * inv).toFloat())
        }

        val showAll = session.capturedCount > 0
        if (showAll) for (i in session.targets.indices) {
            if (i == next) continue
            val p = project(i) ?: continue
            if (session.captured[i]) drawCircle(Green.copy(alpha = 0.8f), 7.dp.toPx(), p)
            else drawCircle(Color.White.copy(alpha = 0.55f), 9.dp.toPx(), p, style = Stroke(2.dp.toPx()))
        }

        // Прицел в центре
        val ringR = 34.dp.toPx()
        drawCircle(Color.White, ringR, Offset(cx, cy), style = Stroke(3.dp.toPx()))
        if (session.holdProgress > 0f) {
            drawArc(
                Yellow, -90f, 360f * session.holdProgress, false,
                topLeft = Offset(cx - ringR, cy - ringR),
                size = androidx.compose.ui.geometry.Size(ringR * 2, ringR * 2),
                style = Stroke(6.dp.toPx()),
            )
        }

        if (next >= 0) {
            val p = project(next)
            val margin = 28.dp.toPx()
            val onScreen = p != null && p.x in margin..(size.width - margin) && p.y in margin..(size.height - margin)
            if (onScreen) {
                drawCircle(Yellow, 14.dp.toPx(), p!!)
            } else {
                // Стрелка к краю экрана в сторону следующей точки
                session.targetDir(next, curYaw, t)
                Geo.worldToDevice(r, t[0], t[1], t[2], d)
                val ang = atan2(-d[1], d[0]).toFloat()
                val len = hypot(d[0], d[1])
                if (len > 1e-6) {
                    val rad = min(cx, cy) - margin
                    val ax = cx + rad * kotlin.math.cos(ang)
                    val ay = cy + rad * kotlin.math.sin(ang)
                    rotate(Math.toDegrees(ang.toDouble()).toFloat(), Offset(ax, ay)) {
                        val s = 22.dp.toPx()
                        val path = Path().apply {
                            moveTo(ax + s, ay); lineTo(ax - s * 0.7f, ay - s * 0.8f); lineTo(ax - s * 0.7f, ay + s * 0.8f); close()
                        }
                        drawPath(path, Yellow)
                    }
                }
            }
        }
    }
}

/** Данные для фиксации фокуса (пишутся из потока камеры). */
class FocusState {
    @Volatile var distance: Float? = null
    @Volatile var manualSupported = false
    @Volatile var locked = false
}

private val LevelOk = Color(0xFF66BB6A)
private val LevelWarn = Color(0xFFFFB74D)

/**
 * Уровень: линия горизонта через прицел (зелёная, когда телефон не наклонён вбок)
 * и шкала справа — насколько камера выше/ниже нужного ряда точек (0°, +45°, −45°).
 */
@Composable
private fun LevelOverlay(session: CaptureSession, tracker: OrientationTracker, tick: Long) {
    if (!tracker.hasData) return
    @Suppress("UNUSED_EXPRESSION") tick
    val r = tracker.snapshot()
    val roll = Level.roll(r)
    val pitch = Level.pitch(r)
    val next = session.nextIndex
    val targetPitch = if (next >= 0) session.targets[next].pitchDeg else 0.0
    val showPitch = kotlin.math.abs(targetPitch) < 80
    val dPitch = pitch - targetPitch
    val rollOk = roll != null && kotlin.math.abs(roll) < Level.OK_DEG
    val pitchOk = kotlin.math.abs(dPitch) < Level.OK_DEG
    Box(Modifier.fillMaxSize()) {
        Canvas(Modifier.fillMaxSize()) {
            val cx = size.width / 2; val cy = size.height / 2
            val ring = 34.dp.toPx() + 6.dp.toPx()
            val half = size.width * 0.44f
            // неподвижные метки «ровно»
            val tick0 = 10.dp.toPx()
            for (sx in listOf(-1f, 1f)) {
                drawLine(Color.White.copy(alpha = 0.7f), Offset(cx + sx * (half - 14.dp.toPx()), cy - tick0), Offset(cx + sx * (half - 14.dp.toPx()), cy + tick0), 2.dp.toPx())
            }
            if (roll != null) {
                val a = Math.toRadians(roll).toFloat()
                val dx = kotlin.math.cos(a); val dy = -kotlin.math.sin(a) // горизонт на экране наклонён в другую сторону, чем телефон
                val col = if (rollOk) LevelOk else LevelWarn
                for (sx in listOf(-1f, 1f)) {
                    drawLine(
                        col, Offset(cx + sx * ring * dx, cy + sx * ring * dy), Offset(cx + sx * half * dx, cy + sx * half * dy),
                        if (rollOk) 4.dp.toPx() else 3.dp.toPx(),
                    )
                }
            }
            if (showPitch) {
                // вертикальная шкала справа: центр — нужный угол, пузырёк — текущий (±20°)
                val barH = size.height * 0.36f
                val x = size.width - 16.dp.toPx()
                drawLine(Color.White.copy(alpha = 0.5f), Offset(x, cy - barH / 2), Offset(x, cy + barH / 2), 3.dp.toPx())
                drawLine(Color.White, Offset(x - 9.dp.toPx(), cy), Offset(x + 9.dp.toPx(), cy), 2.dp.toPx())
                val k = (dPitch.coerceIn(-20.0, 20.0) / 20.0).toFloat()
                drawCircle(if (pitchOk) LevelOk else LevelWarn, 8.dp.toPx(), Offset(x, cy - k * barH / 2))
            }
        }
        val rollText = roll?.let { "Наклон ${fmtDeg(it)}" } ?: "Наклон —"
        val pitchText = if (showPitch) " · Вверх/вниз ${fmtDeg(dPitch)}" else ""
        Text(
            rollText + pitchText,
            color = if (rollOk && (pitchOk || !showPitch)) LevelOk else Color.White,
            fontSize = 13.sp,
            modifier = Modifier.align(Alignment.TopCenter).padding(top = 8.dp)
                .background(Color(0x88000000), androidx.compose.foundation.shape.RoundedCornerShape(10.dp))
                .padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

private fun fmtDeg(v: Double): String {
    val a = kotlin.math.abs(v)
    val s = if (a < 0.05) "0" else String.format(java.util.Locale.US, "%.1f", a)
    return (if (v > 0.05) "+" else if (v < -0.05) "−" else "") + s + "°"
}
