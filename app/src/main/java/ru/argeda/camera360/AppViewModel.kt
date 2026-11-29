package ru.argeda.camera360

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface Screen {
    data object Gallery : Screen
    data object Capture : Screen
    data object Stitching : Screen
    data class Viewer(val file: File) : Screen
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    var screen by mutableStateOf<Screen>(Screen.Gallery)
    val panos = mutableStateListOf<File>()
    var session: CaptureSession? = null
        private set
    var stitchProgress by mutableFloatStateOf(0f)
        private set
    var message by mutableStateOf<String?>(null)
    private var stitchJob: Job? = null

    init { refresh() }

    fun refresh() {
        panos.clear()
        panos.addAll(PanoStorage.list(getApplication()))
    }

    fun startCapture() {
        session = CaptureSession(File(getApplication<Application>().cacheDir, "session"))
        screen = Screen.Capture
    }

    fun cancelCapture() {
        session?.dir?.deleteRecursively()
        session = null
        screen = Screen.Gallery
    }

    fun finishCapture() {
        val s = session ?: return
        if (screen != Screen.Capture) return // защита от двойного нажатия / автозавершения
        if (s.shots.size < 2) { cancelCapture(); return }
        screen = Screen.Stitching
        stitchProgress = 0f
        stitchJob = viewModelScope.launch {
            try {
                val shots = synchronized(s.shots) { s.shots.toList() }
                val main = android.os.Handler(android.os.Looper.getMainLooper())
                val bmp = Stitcher.stitch(shots, s.focalNorm, s.yaw0 ?: 0.0) { p -> main.post { stitchProgress = p } }
                val (file, inGallery) = withContext(Dispatchers.IO) {
                    PanoStorage.save(getApplication(), bmp).also { bmp.recycle() }
                }
                stitchProgress = 1f
                s.dir.deleteRecursively()
                session = null
                refresh()
                message = if (inGallery) "Сохранено в галерею: Pictures/${PanoStorage.ALBUM}"
                else "Сохранено в приложении (в галерею записать не удалось)"
                screen = Screen.Viewer(file)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                message = if (t is OutOfMemoryError) "Не хватило памяти телефона для склейки. Закройте другие приложения и попробуйте снова."
                else "Ошибка склейки: ${t.message}"
                s.dir.deleteRecursively()
                session = null
                screen = Screen.Gallery
            }
        }
    }

    fun cancelStitch() {
        stitchJob?.cancel()
        cancelCapture()
    }

    fun delete(file: File) {
        file.delete()
        refresh()
        screen = Screen.Gallery
    }
}
