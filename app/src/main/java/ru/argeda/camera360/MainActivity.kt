package ru.argeda.camera360

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        CrashLog.install(this)
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFF4FC3F7), secondary = Color(0xFFFFD54F))) {
                Surface(Modifier.fillMaxSize(), color = Color(0xFF101418)) { App() }
            }
        }
    }
}

@Composable
fun App(vm: AppViewModel = viewModel()) {
    val context = LocalContext.current
    LaunchedEffect(vm.message) {
        vm.message?.let { Toast.makeText(context, it, Toast.LENGTH_LONG).show(); vm.message = null }
    }
    val needed = buildList {
        add(Manifest.permission.CAMERA)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
    }
    var afterPermission by remember { mutableStateOf<(() -> Unit)?>(null) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.CAMERA] == true) afterPermission?.invoke()
        else vm.message = "Без доступа к камере снимать нельзя"
        afterPermission = null
    }
    fun withCamera(action: () -> Unit) {
        val missing = needed.filter { ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isEmpty()) action() else { afterPermission = action; permLauncher.launch(missing.toTypedArray()) }
    }
    fun requestCapture() = withCamera { vm.startCapture() }
    fun tourCapture(from: String?, yaw: Double, pitch: Double) = withCamera {
        vm.message = if (from == null) "Встаньте в нужное место лицом по ходу движения и начните съёмку"
        else "Пройдите к следующему месту и начните съёмку лицом по ходу движения"
        vm.startTourCapture(from, yaw, pitch)
    }

    when (val s = vm.screen) {
        Screen.Gallery -> GalleryScreen(vm, onCapture = ::requestCapture)
        Screen.Capture -> {
            val session = vm.session!!
            BackHandler { vm.cancelCapture() }
            CaptureScreen(session, onCancel = vm::cancelCapture, onDone = vm::finishCapture)
        }
        Screen.Stitching -> {
            BackHandler { vm.cancelStitch() }
            StitchingScreen(vm.stitchProgress, onCancel = vm::cancelStitch)
        }
        is Screen.Viewer -> {
            BackHandler { vm.screen = Screen.Gallery }
            ViewerScreen(vm, s.file)
        }
        is Screen.TourEdit -> {
            BackHandler { vm.galleryTab = 1; vm.screen = Screen.Gallery }
            TourEditScreen(vm, s.tourId, onCapture = { tourCapture(null, 0.0, 0.0) })
        }
        is Screen.TourScene -> {
            BackHandler { vm.screen = Screen.TourEdit(s.tourId) }
            TourSceneScreen(vm, s.tourId, s.sceneId, s.edit, s.from) { y, p -> tourCapture(s.sceneId, y, p) }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun GalleryScreen(vm: AppViewModel, onCapture: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris ->
        vm.importPanos(uris)
    }
    var settings by remember { mutableStateOf(false) }
    var newTour by remember { mutableStateOf(false) }
    var deleteFile by remember { mutableStateOf<File?>(null) }
    LaunchedEffect(Unit) { vm.checkUpdateOnce() }
    Scaffold(
        containerColor = Color(0xFF101418),
        topBar = {
            TopAppBar(
                title = { Text("ARGEDA Камера 360") },
                actions = {
                    IconButton(onClick = {
                        picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }) { Icon(Icons.Default.PhotoLibrary, "Добавить 360-фото из галереи") }
                    IconButton(onClick = { settings = true }) { Icon(Icons.Default.Settings, "Настройки") }
                },
            )
        },
        floatingActionButton = {
            if (vm.galleryTab == 0) ExtendedFloatingActionButton(
                onClick = onCapture,
                icon = { Icon(Icons.Default.PhotoCamera, null) },
                text = { Text("Снять 360°") },
            ) else ExtendedFloatingActionButton(
                onClick = { newTour = true },
                icon = { Icon(Icons.Default.Add, null) },
                text = { Text("Новый тур") },
            )
        },
    ) { pad0 ->
        Column(Modifier.fillMaxSize().padding(top = pad0.calculateTopPadding())) {
        TabRow(selectedTabIndex = vm.galleryTab, containerColor = Color(0xFF101418)) {
            Tab(vm.galleryTab == 0, { vm.galleryTab = 0 }, text = { Text("360-фото") })
            Tab(vm.galleryTab == 1, { vm.galleryTab = 1 }, text = { Text("Туры") })
        }
        if (vm.crashBanner) {
            Row(
                Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp).clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF4A2A2A)).padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "В прошлый раз приложение закрылось с ошибкой. Отправьте отчёт, чтобы мы её исправили.",
                    Modifier.weight(1f), color = Color.White, style = MaterialTheme.typography.bodySmall,
                )
                TextButton(onClick = {
                    runCatching { context.startActivity(CrashLog.shareIntent(context)) }
                    CrashLog.markSeen(context); vm.crashBanner = false
                }) { Text("Отправить") }
                TextButton(onClick = { CrashLog.markSeen(context); vm.crashBanner = false }) { Text("Скрыть") }
            }
        }
        vm.update?.let { u ->
            Row(
                Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1E3A4C))
                    .clickable {
                        runCatching {
                            context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(u.apkUrl)))
                        }
                    }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Default.Download, null, tint = Color(0xFF4FC3F7))
                Spacer(Modifier.size(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("Доступно обновление ${u.version}", color = Color.White)
                    Text("Нажмите, чтобы скачать и установить", color = Color(0xFFB0BEC5), style = MaterialTheme.typography.bodySmall)
                }
                TextButton(onClick = { vm.update = null }) { Text("Позже") }
            }
        }
        val pad = PaddingValues(0.dp)
        if (vm.galleryTab == 1) {
            ToursTab(vm, pad)
        } else if (vm.panos.isEmpty()) {
            Column(
                Modifier.fillMaxSize().padding(pad).padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("Пока нет 360-фото", style = MaterialTheme.typography.headlineSmall)
                Spacer(Modifier.height(12.dp))
                Text(
                    "Нажмите «Снять 360°», встаньте на одно место и медленно поворачивайтесь, " +
                        "наводя круг на жёлтые точки. Приложение само снимет около 30 кадров и склеит их в сферу.\n\n" +
                        "Есть 360-камера? Добавьте её снимки из галереи кнопкой с картинкой вверху.",
                    textAlign = TextAlign.Center, color = Color(0xFFB0BEC5),
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(1),
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = pad.calculateTopPadding() + 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(vm.panos, key = { it.absolutePath }) { f ->
                    Column(
                        Modifier.clip(RoundedCornerShape(12.dp)).background(Color(0xFF1C2228))
                            .combinedClickable(onLongClick = { deleteFile = f }) { vm.screen = Screen.Viewer(f) }
                    ) {
                        Thumb(f, Modifier.fillMaxWidth().aspectRatio(2f))
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(f.nameWithoutExtension, Modifier.weight(1f).padding(10.dp), color = Color(0xFFCFD8DC), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            IconButton(onClick = { deleteFile = f }) { Icon(Icons.Default.Delete, "Удалить", tint = Color(0xFFB0BEC5)) }
                        }
                    }
                }
            }
        }
        }
    }
    deleteFile?.let { f ->
        AlertDialog(
            onDismissRequest = { deleteFile = null },
            title = { Text("Удалить панораму?") },
            text = { Text("${f.nameWithoutExtension}\n\nОна удалится из приложения. Копия в галерее телефона (Pictures/${PanoStorage.ALBUM}) останется.") },
            confirmButton = { Button(onClick = { deleteFile = null; vm.delete(f) }) { Text("Удалить") } },
            dismissButton = { TextButton(onClick = { deleteFile = null }) { Text("Отмена") } },
        )
    }
    if (newTour) NewTourDialog(onDismiss = { newTour = false }) { name -> newTour = false; vm.createTour(name) }
    if (settings) SettingsDialog(vm) { settings = false }
    vm.busyText?.let { BusyOverlay(it) }
}

@Composable
private fun Thumb(file: File, modifier: Modifier) {
    var bmp by remember(file) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file) {
        bmp = withContext(Dispatchers.IO) {
            val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.absolutePath, b)
            var s = 1
            while (b.outWidth / (s * 2) >= 900) s *= 2
            BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = s })
        }
    }
    Box(modifier.background(Color(0xFF263238))) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

@Composable
fun StitchingScreen(progress: Float, onCancel: () -> Unit) {
    Column(
        Modifier.fillMaxSize().systemBarsPadding().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text("Склеиваю панораму…", style = MaterialTheme.typography.headlineSmall)
        Spacer(Modifier.height(16.dp))
        LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
        Spacer(Modifier.height(8.dp))
        Text("${(progress * 100).toInt()}%", color = Color(0xFFB0BEC5))
        Spacer(Modifier.height(24.dp))
        TextButton(onClick = onCancel) { Text("Отмена") }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ViewerScreen(vm: AppViewModel, file: File) {
    val context = LocalContext.current
    var confirmDelete by remember { mutableStateOf(false) }
    var showHint by remember { mutableStateOf(true) }
    LaunchedEffect(file) { kotlinx.coroutines.delay(4000); showHint = false }
    val scope = rememberCoroutineScope()
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/jpeg")) { uri ->
        if (uri != null) scope.launch {
            vm.message = withContext(Dispatchers.IO) {
                runCatching { PanoStorage.exportTo(context, file, uri); "Файл сохранён" }
                    .getOrElse { "Ошибка сохранения: ${it.message}" }
            }
        }
    }
    fun safeStart(intent: android.content.Intent) {
        runCatching { context.startActivity(intent) }.onFailure { vm.message = "Нет приложения для этого действия" }
    }
    Box(Modifier.fillMaxSize().background(Color.Black)) {
        val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
        var glView by remember { mutableStateOf<PanoGLView?>(null) }
        androidx.compose.runtime.DisposableEffect(lifecycle, glView) {
            val v = glView
            val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
                when (e) {
                    androidx.lifecycle.Lifecycle.Event.ON_RESUME -> v?.onResume()
                    androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> v?.onPause()
                    else -> {}
                }
            }
            lifecycle.addObserver(obs)
            onDispose { lifecycle.removeObserver(obs) }
        }
        key(file) {
            AndroidView({ PanoGLView(it, file).also { v -> glView = v } }, Modifier.fillMaxSize())
        }
        TopAppBar(
            title = { Text(file.nameWithoutExtension, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            navigationIcon = {
                IconButton(onClick = { vm.screen = Screen.Gallery }) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад", tint = Color.White)
                }
            },
            // «Удалить» всегда доступно и вверху — на любом экране и при любом размере шрифта
            actions = {
                IconButton(onClick = { confirmDelete = true }) { Icon(Icons.Default.Delete, "Удалить", tint = Color.White) }
            },
            colors = androidx.compose.material3.TopAppBarDefaults.topAppBarColors(containerColor = Color(0x99000000)),
            modifier = Modifier.statusBarsPadding(),
        )
        // Кнопки делят ширину поровну — помещаются на узком экране и с крупным шрифтом.
        ViewerActionBar(
            Modifier.align(Alignment.BottomCenter),
            onShare = { safeStart(PanoStorage.shareIntent(context, file)) },
            onDownload = { exporter.launch(file.name) },
            onOpen = { safeStart(PanoStorage.openWithIntent(context, file)) },
            onDelete = { confirmDelete = true },
        )
        if (showHint) Text(
            "Двигайте пальцем, чтобы осмотреться. Щипок — приближение, двойной тап — сброс.",
            color = Color(0xCCFFFFFF), textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.Center).padding(top = 260.dp).padding(horizontal = 24.dp),
        )
    }
    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Удалить панораму?") },
            text = { Text("Она удалится из приложения. Копия в галерее телефона (Pictures/${PanoStorage.ALBUM}) останется.") },
            confirmButton = { Button(onClick = { confirmDelete = false; vm.delete(file) }) { Text("Удалить") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отмена") } },
        )
    }
}

@Composable
internal fun ViewerActionBar(modifier: Modifier, onShare: () -> Unit, onDownload: () -> Unit, onOpen: () -> Unit, onDelete: () -> Unit) {
    Row(
        modifier.fillMaxWidth()
            .background(Color(0x99000000)).navigationBarsPadding().padding(vertical = 6.dp, horizontal = 4.dp),
    ) {
        Action(Icons.Default.Share, "Отправить", onShare)
        Action(Icons.Default.Download, "Скачать", onDownload)
        Action(Icons.AutoMirrored.Filled.OpenInNew, "Открыть в…", onOpen)
        Action(Icons.Default.Delete, "Удалить", onDelete)
    }
}

@Composable
private fun androidx.compose.foundation.layout.RowScope.Action(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).clip(RoundedCornerShape(8.dp)).clickable(onClick = onClick).padding(horizontal = 2.dp, vertical = 4.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(icon, label, tint = Color.White, modifier = Modifier.size(26.dp))
        Text(
            label, color = Color.White, style = MaterialTheme.typography.labelSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center,
        )
    }
}
