package ru.argeda.camera360

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
    data class TourEdit(val tourId: String) : Screen
    /** Просмотр/редактирование точки тура. [from] — точка, откуда пришли (для направления взгляда). */
    data class TourScene(val tourId: String, val sceneId: String, val edit: Boolean, val from: String? = null) : Screen
}

/** Съёмка для тура: после склейки точка добавится в тур и (если задано) свяжется с [fromScene]. */
data class TourCapture(val tourId: String, val fromScene: String?, val yaw: Double, val pitch: Double)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    var screen by mutableStateOf<Screen>(Screen.Gallery)
    val panos = mutableStateListOf<File>()
    var session: CaptureSession? = null
        private set
    var stitchProgress by mutableFloatStateOf(0f)
        private set
    var message by mutableStateOf<String?>(null)
    private var stitchJob: Job? = null

    /** Вкладка главного экрана: 0 — фото, 1 — туры. */
    var galleryTab by mutableIntStateOf(0)
    val tours = mutableStateListOf<Tour>()
    /** Открытый тур; [tourRev] увеличивается при каждом изменении (для перерисовки). */
    var tour by mutableStateOf<Tour?>(null)
        private set
    var tourRev by mutableIntStateOf(0)
        private set
    var tourCapture: TourCapture? = null
        private set
    var busyText by mutableStateOf<String?>(null)
    var update by mutableStateOf<UpdateChecker.Update?>(null)

    /** Состояние скачивания обновления внутри приложения. */
    sealed interface UpdateState {
        data object Idle : UpdateState
        data class Downloading(val progress: Float) : UpdateState
        data class Ready(val file: File) : UpdateState
        data class Failed(val message: String) : UpdateState
    }
    var updateState by mutableStateOf<UpdateState>(UpdateState.Idle)
    private var updateJob: Job? = null

    fun downloadUpdate() {
        val u = update ?: return
        if (updateState is UpdateState.Downloading) return
        val app = getApplication<Application>()
        updateState = UpdateState.Downloading(0f)
        updateJob = viewModelScope.launch {
            try {
                val main = android.os.Handler(android.os.Looper.getMainLooper())
                val f = UpdateInstaller.download(app, u.apkUrl, u.version) { p -> main.post { if (updateState is UpdateState.Downloading) updateState = UpdateState.Downloading(p) } }
                val err = withContext(Dispatchers.IO) { UpdateInstaller.verify(app, f) }
                if (err != null) { f.delete(); updateState = UpdateState.Failed(err) }
                else updateState = UpdateState.Ready(f)
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) { updateState = UpdateState.Idle; throw t }
                CrashLog.record(app, "Ошибка скачивания обновления", t)
                updateState = UpdateState.Failed("Не удалось скачать: ${t.message ?: t.javaClass.simpleName}")
            }
        }
    }

    fun cancelUpdateDownload() { updateJob?.cancel(); updateState = UpdateState.Idle }
    private var updateChecked = false

    fun checkUpdateOnce() {
        if (updateChecked) return
        updateChecked = true
        viewModelScope.launch { update = UpdateChecker.check(BuildConfig.VERSION_NAME) }
    }

    /** Плашка «в прошлый раз приложение закрылось с ошибкой». */
    var crashBanner by mutableStateOf(CrashLog.hasUnseenCrash(app))

    init { refresh() }

    fun refresh() {
        panos.clear()
        panos.addAll(PanoStorage.list(getApplication()))
        tours.clear()
        tours.addAll(TourStore.list(getApplication()))
    }

    // ---------- Туры ----------

    fun createTour(name: String) {
        val t = TourStore.create(getApplication(), name)
        refresh()
        openTour(t.id)
    }

    fun openTour(id: String) {
        val t = TourStore.load(getApplication(), id) ?: run { message = "Тур не найден"; return }
        tour = t; tourRev++
        screen = Screen.TourEdit(id)
    }

    fun ensureTour(id: String): Tour? {
        if (tour?.id != id) tour = TourStore.load(getApplication(), id)
        return tour
    }

    /** Сохранить изменения открытого тура. */
    fun saveTour() {
        val t = tour ?: return
        TourStore.save(getApplication(), t)
        tourRev++
        refresh()
    }

    fun deleteTour(t: Tour) {
        TourStore.delete(getApplication(), t)
        if (tour?.id == t.id) tour = null
        refresh()
        galleryTab = 1
        screen = Screen.Gallery
    }

    fun addSceneFromPano(pano: File) {
        val t = tour ?: return
        viewModelScope.launch {
            val s = withContext(Dispatchers.IO) {
                TourStore.addScene(getApplication(), t, pano, "Точка ${t.scenes.size + 1}", t.scenes.lastOrNull()?.floor ?: "1")
            }
            tourRev++; refresh()
            screen = Screen.TourScene(t.id, s.id, edit = true)
        }
    }

    /**
     * Импорт 360-фото из галереи телефона. [toTour] — сразу добавить точками в открытый тур.
     */
    fun importPanos(uris: List<android.net.Uri>, toTour: Boolean = false) {
        if (uris.isEmpty()) return
        val app = getApplication<Application>()
        viewModelScope.launch {
            busyText = if (uris.size == 1) "Импорт 360-фото…" else "Импорт ${uris.size} фото…"
            val res = withContext(Dispatchers.IO) { uris.map { u -> runCatching { PanoStorage.importFrom(app, u) } } }
            val ok = res.mapNotNull { it.getOrNull() }
            val failed = res.count { it.isFailure }
            res.firstNotNullOfOrNull { it.exceptionOrNull() }?.let { CrashLog.record(app, "Ошибка импорта фото", it) }
            val t = tour
            var lastScene: Scene? = null
            if (toTour && t != null && ok.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    ok.forEach { im ->
                        lastScene = TourStore.addScene(app, t, im.file, im.file.nameWithoutExtension, t.scenes.lastOrNull()?.floor ?: "1")
                    }
                }
                tourRev++
            }
            busyText = null
            refresh()
            val notPano = ok.count { it.notPano }
            message = buildString {
                when {
                    ok.isEmpty() -> append("Не удалось открыть файл")
                    toTour && t != null -> append(if (ok.size == 1) "Фото добавлено в тур" else "В тур добавлено точек: ${ok.size}")
                    else -> append(if (ok.size == 1) "Фото добавлено" else "Добавлено фото: ${ok.size}")
                }
                if (failed > 0 && ok.isNotEmpty()) append(". Не удалось прочитать: $failed")
                if (notPano > 0) append(". Внимание: пропорции не 2:1 — возможно, это не 360-фото, оно будет выглядеть растянутым")
            }
            val single = ok.singleOrNull()
            val ls = lastScene
            if (toTour && t != null && ls != null && ok.size == 1) screen = Screen.TourScene(t.id, ls.id, edit = true)
            else if (!toTour && single != null) screen = Screen.Viewer(single.file)
            else if (!toTour) galleryTab = 0
        }
    }

    fun removeScene(sceneId: String) {
        val t = tour ?: return
        val s = t.scene(sceneId) ?: return
        TourStore.removeScene(getApplication(), t, s)
        tourRev++; refresh()
        screen = Screen.TourEdit(t.id)
    }

    fun startTourCapture(fromScene: String?, yaw: Double, pitch: Double) {
        val t = tour ?: return
        tourCapture = TourCapture(t.id, fromScene, yaw, pitch)
        startCaptureInternal()
    }

    fun startCapture() {
        tourCapture = null
        startCaptureInternal()
    }

    private fun startCaptureInternal() {
        session = CaptureSession(File(getApplication<Application>().cacheDir, "session"))
        screen = Screen.Capture
    }

    fun cancelCapture() {
        session?.dir?.deleteRecursively()
        session = null
        val tc = tourCapture
        tourCapture = null
        screen = when {
            tc?.fromScene != null -> Screen.TourScene(tc.tourId, tc.fromScene, edit = true)
            tc != null -> Screen.TourEdit(tc.tourId)
            else -> Screen.Gallery
        }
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
                val bmp = Stitcher.stitch(
                    shots, s.focalNorm, s.yaw0 ?: 0.0,
                    post = { px, w, h -> runCatching { NadirLogo.applyIfEnabled(getApplication(), px, w, h) } },
                ) { p -> main.post { stitchProgress = p } }
                val (file, inGallery) = withContext(Dispatchers.IO) {
                    PanoStorage.save(getApplication(), bmp).also { bmp.recycle() }
                }
                stitchProgress = 1f
                s.dir.deleteRecursively()
                session = null
                refresh()
                val tc = tourCapture
                tourCapture = null
                val t = tc?.let { ensureTour(it.tourId) }
                if (tc != null && t != null) {
                    val from = t.scene(tc.fromScene)
                    val sc = withContext(Dispatchers.IO) {
                        val sc = TourStore.addScene(getApplication(), t, file, "Точка ${t.scenes.size + 1}", from?.floor ?: t.scenes.lastOrNull()?.floor ?: "1")
                        if (from != null) TourStore.link(from, sc, tc.yaw, tc.pitch)
                        TourStore.save(getApplication(), t)
                        sc
                    }
                    tourRev++; refresh()
                    message = if (from != null) "Точка добавлена и связана с «${from.title}». Проверьте обратную стрелку."
                    else "Точка добавлена в тур"
                    screen = Screen.TourScene(t.id, sc.id, edit = true, from = from?.id)
                } else {
                    message = if (inGallery) "Сохранено в галерею: Pictures/${PanoStorage.ALBUM}"
                    else "Сохранено в приложении (в галерею записать не удалось)"
                    screen = Screen.Viewer(file)
                }
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                CrashLog.record(getApplication(), "Ошибка склейки (кадров: ${s.shots.size})", t)
                message = if (t is OutOfMemoryError) "Не хватило памяти телефона для склейки. Закройте другие приложения и попробуйте снова."
                else "Ошибка склейки: ${t.message}"
                s.dir.deleteRecursively()
                session = null
                tourCapture = null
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
