package ru.argeda.camera360

import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AddLink
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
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
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.tan

private val Accent = Color(0xFF4FC3F7)
private val Card = Color(0xFF1C2228)

// ======================= Список туров (вкладка) =======================

@Composable
fun ToursTab(vm: AppViewModel, contentPadding: PaddingValues) {
    if (vm.tours.isEmpty()) {
        Column(
            Modifier.fillMaxSize().padding(contentPadding).padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text("Виртуальные туры", style = MaterialTheme.typography.headlineSmall)
            Spacer(Modifier.height(12.dp))
            Text(
                "Тур — это цепочка 360-фото со стрелками перехода: вход → коридор → номер → санузел → этажи. " +
                    "Создайте тур, снимите первую точку, затем наведите на дверь или проход и нажмите " +
                    "«Снять следующую точку». Готовый тур можно выгрузить одним файлом для сайта или приложения гостиницы.",
                textAlign = TextAlign.Center, color = Color(0xFFB0BEC5),
            )
        }
        return
    }
    LazyColumn(
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = contentPadding.calculateTopPadding() + 4.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(vm.tours, key = { it.id }) { t ->
            Column(Modifier.clip(RoundedCornerShape(12.dp)).background(Card).clickable { vm.openTour(t.id) }) {
                val first = t.scene(t.startScene) ?: t.scenes.firstOrNull()
                if (first != null) PanoThumb(TourStore.imageFile(LocalContext.current, t, first), Modifier.fillMaxWidth().aspectRatio(2.4f))
                Column(Modifier.padding(12.dp)) {
                    Text(t.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${t.scenes.size} точек · этажей: ${t.floors().size}",
                        color = Color(0xFFB0BEC5), style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

@Composable
fun NewTourDialog(onDismiss: () -> Unit, onCreate: (String) -> Unit) {
    var name by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Новый тур") },
        text = {
            OutlinedTextField(name, { name = it }, label = { Text("Название (например, «Гостиница»)") }, singleLine = true)
        },
        confirmButton = { Button(onClick = { onCreate(name.trim()) }) { Text("Создать") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
fun PanoThumb(file: File, modifier: Modifier) {
    var bmp by remember(file) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(file) {
        bmp = withContext(Dispatchers.IO) {
            runCatching {
                val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeFile(file.absolutePath, b)
                var s = 1
                while (b.outWidth / (s * 2) >= 700) s *= 2
                BitmapFactory.decodeFile(file.absolutePath, BitmapFactory.Options().apply { inSampleSize = s })
            }.getOrNull()
        }
    }
    Box(modifier.background(Color(0xFF263238))) {
        bmp?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
    }
}

// ======================= Редактор тура =======================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TourEditScreen(vm: AppViewModel, tourId: String, onCapture: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val t = vm.ensureTour(tourId) ?: return
    @Suppress("UNUSED_VARIABLE") val rev = vm.tourRev
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var pickPano by remember { mutableStateOf(false) }

    fun export(kind: String, uri: android.net.Uri) = scope.launch {
        vm.busyText = "Экспорт тура…"
        vm.message = withContext(Dispatchers.IO) {
            runCatching {
                context.contentResolver.openOutputStream(uri)!!.use { out ->
                    if (kind == "zip") TourStore.exportZip(context, t, out) else TourStore.exportSingleHtml(context, t, out)
                }
                "Тур сохранён"
            }.getOrElse { "Ошибка экспорта: ${it.message}" }
        }
        vm.busyText = null
    }
    val zipSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { u -> if (u != null) export("zip", u) }
    val htmlSaver = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/html")) { u -> if (u != null) export("html", u) }
    val safeName = t.name.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "tour" }

    fun share() = scope.launch {
        vm.busyText = "Готовлю файл…"
        val f = withContext(Dispatchers.IO) {
            runCatching {
                val dir = File(context.cacheDir, "export").apply { deleteRecursively(); mkdirs() }
                val f = File(dir, "$safeName.zip")
                f.outputStream().use { TourStore.exportZip(context, t, it) }
                f
            }.getOrNull()
        }
        vm.busyText = null
        if (f == null) { vm.message = "Не удалось подготовить файл"; return@launch }
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", f)
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "application/zip"; putExtra(Intent.EXTRA_STREAM, uri); addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { context.startActivity(Intent.createChooser(send, "Отправить тур")) }
    }

    Scaffold(
        containerColor = Color(0xFF101418),
        topBar = {
            TopAppBar(
                title = { Text(t.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = { vm.galleryTab = 1; vm.screen = Screen.Gallery }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад") }
                },
                actions = {
                    if (t.scenes.isNotEmpty()) IconButton(onClick = {
                        vm.screen = Screen.TourScene(t.id, t.startScene ?: t.scenes.first().id, edit = false)
                    }) { Icon(Icons.Default.PlayArrow, "Просмотр тура") }
                    IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Ещё") }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem({ Text("Переименовать") }, { menu = false; rename = true }, leadingIcon = { Icon(Icons.Default.Edit, null) })
                        DropdownMenuItem({ Text("Отправить тур (.zip)") }, { menu = false; share() }, enabled = t.scenes.isNotEmpty(), leadingIcon = { Icon(Icons.Default.Share, null) })
                        DropdownMenuItem({ Text("Сохранить пакет (.zip)") }, { menu = false; zipSaver.launch("$safeName.zip") }, enabled = t.scenes.isNotEmpty())
                        DropdownMenuItem({ Text("Сохранить одним HTML-файлом") }, { menu = false; htmlSaver.launch("$safeName.html") }, enabled = t.scenes.isNotEmpty())
                        HorizontalDivider()
                        DropdownMenuItem({ Text("Удалить тур") }, { menu = false; confirmDelete = true }, leadingIcon = { Icon(Icons.Default.Delete, null) })
                    }
                },
            )
        },
        floatingActionButton = {
            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ExtendedFloatingActionButton(onClick = { pickPano = true }, icon = { Icon(Icons.Default.PhotoLibrary, null) }, text = { Text("Из моих 360") },
                    containerColor = Card, contentColor = Color.White)
                ExtendedFloatingActionButton(onClick = onCapture, icon = { Icon(Icons.Default.PhotoCamera, null) },
                    text = { Text(if (t.scenes.isEmpty()) "Снять первую точку" else "Снять точку") })
            }
        },
    ) { pad ->
        if (t.scenes.isEmpty()) {
            Column(Modifier.fillMaxSize().padding(pad).padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                Text("В туре пока нет точек", style = MaterialTheme.typography.titleLarge)
                Spacer(Modifier.height(10.dp))
                Text(
                    "Встаньте у входа лицом внутрь и снимите первую точку. Дальше в каждой точке наведите центр экрана " +
                        "на проход или дверь и нажмите «Снять следующую» — стрелки туда и обратно появятся сами.",
                    textAlign = TextAlign.Center, color = Color(0xFFB0BEC5),
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = pad.calculateTopPadding() + 4.dp, bottom = 170.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                t.floors().forEach { floor ->
                    item(key = "f_$floor") {
                        Text(Tour.floorName(floor), color = Accent, style = MaterialTheme.typography.titleSmall,
                            modifier = Modifier.padding(start = 4.dp, top = 12.dp, bottom = 2.dp))
                    }
                    items(t.scenes.filter { it.floor == floor }, key = { it.id }) { s ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(Card)
                                .clickable { vm.screen = Screen.TourScene(t.id, s.id, edit = true) }.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            PanoThumb(TourStore.imageFile(context, t, s), Modifier.width(120.dp).aspectRatio(2f).clip(RoundedCornerShape(8.dp)))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(s.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val links = s.hotspots.mapNotNull { h -> t.scene(h.target)?.title }
                                Text(
                                    (if (t.startScene == s.id) "★ Старт · " else "") +
                                        if (links.isEmpty()) "нет переходов" else "→ " + links.joinToString(", "),
                                    color = Color(0xFFB0BEC5), style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    vm.busyText?.let { BusyOverlay(it) }

    if (rename) TextDialog("Название тура", t.name, onDismiss = { rename = false }) { t.name = it.ifBlank { t.name }; vm.saveTour(); rename = false }
    if (confirmDelete) AlertDialog(
        onDismissRequest = { confirmDelete = false },
        title = { Text("Удалить тур «${t.name}»?") },
        text = { Text("Все точки и переходы тура будут удалены. Сами 360-фото в галерее телефона останутся.") },
        confirmButton = { Button(onClick = { confirmDelete = false; vm.deleteTour(t) }) { Text("Удалить") } },
        dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Отмена") } },
    )
    val phonePicker = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(30)) { uris ->
        if (uris.isNotEmpty()) vm.importPanos(uris, toTour = true)
    }
    if (pickPano) PanoPickerDialog(
        vm.panos,
        onDismiss = { pickPano = false },
        onFromPhone = {
            pickPano = false
            phonePicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
    ) { f -> pickPano = false; vm.addSceneFromPano(f) }
}

@Composable
internal fun BusyOverlay(text: String) {
    Box(Modifier.fillMaxSize().background(Color(0xAA000000)).clickable(enabled = true) {}, contentAlignment = Alignment.Center) {
        Text(text, color = Color.White, modifier = Modifier.clip(RoundedCornerShape(12.dp)).background(Card).padding(20.dp))
    }
}

@Composable
private fun TextDialog(title: String, initial: String, onDismiss: () -> Unit, onOk: (String) -> Unit) {
    var v by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(v, { v = it }, singleLine = true) },
        confirmButton = { Button(onClick = { onOk(v.trim()) }) { Text("OK") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

@Composable
private fun PanoPickerDialog(panos: List<File>, onDismiss: () -> Unit, onFromPhone: () -> Unit, onPick: (File) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Выберите 360-фото") },
        text = {
            Column {
            OutlinedButton(onClick = onFromPhone, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Default.PhotoLibrary, null); Spacer(Modifier.width(8.dp)); Text("Из галереи телефона…")
            }
            Text(
                "Можно выбрать сразу несколько, например снятые 360-камерой (Insta360, Ricoh Theta, DJI).",
                style = MaterialTheme.typography.bodySmall, color = Color(0xFFB0BEC5),
                modifier = Modifier.padding(top = 6.dp, bottom = 10.dp),
            )
            if (panos.isEmpty()) Text("В приложении пока нет 360-фото.")
            else LazyColumn(Modifier.heightIn(max = 420.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(panos, key = { it.absolutePath }) { f ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).clickable { onPick(f) }.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        PanoThumb(f, Modifier.width(110.dp).aspectRatio(2f).clip(RoundedCornerShape(6.dp)))
                        Spacer(Modifier.width(10.dp))
                        Text(f.nameWithoutExtension, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } },
    )
}

// ======================= Точка тура: просмотр и редактирование =======================

/** Проекция направления (yaw/pitch, градусы) на экран для текущего вида. null — за спиной. */
private fun project(hYaw: Double, hPitch: Double, yaw: Float, lookPitch: Float, fov: Float, w: Float, h: Float): Pair<Float, Float>? {
    val lat = Math.toRadians(hPitch); val lon = Math.toRadians(hYaw)
    val x = cos(lat) * sin(lon); val y = sin(lat); val z = -cos(lat) * cos(lon)
    val a = Math.toRadians(yaw.toDouble()); val b = Math.toRadians(-lookPitch.toDouble())
    val ca = cos(a); val sa = sin(a); val cb = cos(b); val sb = sin(b)
    val X = ca * x + sa * z
    val Y = sb * sa * x + cb * y - sb * ca * z
    val Z = -cb * sa * x + sb * y + cb * ca * z
    if (Z > -0.05) return null
    val f = (h / 2) / tan(Math.toRadians(fov / 2.0))
    return (w / 2 + f * X / -Z).toFloat() to (h / 2 - f * Y / -Z).toFloat()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TourSceneScreen(vm: AppViewModel, tourId: String, sceneId: String, edit: Boolean, from: String?, onCaptureNext: (yaw: Double, pitch: Double) -> Unit) {
    val context = LocalContext.current
    val t = vm.ensureTour(tourId) ?: return
    @Suppress("UNUSED_VARIABLE") val rev = vm.tourRev
    val scene = t.scene(sceneId) ?: run { LaunchedEffect(Unit) { vm.screen = Screen.TourEdit(tourId) }; return }
    val density = LocalDensity.current

    var yaw by remember { mutableFloatStateOf(0f) }
    var lookPitch by remember { mutableFloatStateOf(0f) }
    var fov by remember { mutableFloatStateOf(75f) }
    var boxW by remember { mutableFloatStateOf(1f) }
    var boxH by remember { mutableFloatStateOf(1f) }
    var glView by remember { mutableStateOf<PanoGLView?>(null) }
    var fadeOut by remember { mutableStateOf(false) }

    var linkDialog by remember { mutableStateOf(false) }
    var hotspotDialog by remember { mutableStateOf<Hotspot?>(null) }
    var propsDialog by remember { mutableStateOf(false) }

    // Начальное направление: «по ходу движения» (напротив обратной стрелки) или сохранённый вид.
    LaunchedEffect(sceneId, glView) {
        val v = glView ?: return@LaunchedEffect
        v.setFile(TourStore.imageFile(context, t, scene))
        val back = from?.let { f -> scene.hotspots.firstOrNull { it.target == f } }
        if (back != null) v.setView((back.yaw + 180).toFloat(), 0f) else v.setView(scene.initialYaw.toFloat(), scene.initialPitch.toFloat())
        delay(120)
        fadeOut = false
    }

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, glView) {
        val v = glView
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_RESUME -> v?.onResume()
                Lifecycle.Event.ON_PAUSE -> v?.onPause()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    fun goTo(target: String) {
        if (t.scene(target) == null) return
        fadeOut = true
        vm.screen = Screen.TourScene(tourId, target, edit, from = sceneId)
    }

    Box(Modifier.fillMaxSize().background(Color.Black).onSizeChanged { boxW = it.width.toFloat(); boxH = it.height.toFloat() }) {
        AndroidView({ ctx ->
            PanoGLView(ctx, TourStore.imageFile(ctx, t, scene)).also { v ->
                v.onViewChanged = { y, p, f -> yaw = y; lookPitch = p; fov = f }
                glView = v
            }
        }, Modifier.fillMaxSize())

        // Стрелки переходов
        scene.hotspots.forEach { h ->
            val target = t.scene(h.target) ?: return@forEach
            val pos = project(h.yaw, h.pitch, yaw, lookPitch, fov, boxW, boxH) ?: return@forEach
            key(h) {
                val sizePx = with(density) { 56.dp.toPx() }
                Column(
                    Modifier.offset { IntOffset((pos.first - sizePx / 2).roundToInt(), (pos.second - sizePx / 2).roundToInt()) }
                        .width(56.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Box(
                        Modifier.size(56.dp).clip(CircleShape).background(Color(0x55FFFFFF)).border(3.dp, Color.White, CircleShape)
                            .clickable { if (edit) hotspotDialog = h else goTo(target.id) },
                        contentAlignment = Alignment.Center,
                    ) { Icon(Icons.Default.ArrowUpward, null, tint = Color.White, modifier = Modifier.size(30.dp)) }
                }
                val label = h.label.ifBlank { target.title }
                Text(
                    label, color = Color.White, style = MaterialTheme.typography.labelMedium, maxLines = 1,
                    modifier = Modifier.offset { IntOffset((pos.first - sizePx).roundToInt(), (pos.second + sizePx / 2 + 6).roundToInt()) }
                        .width(with(density) { (sizePx * 2).toDp() })
                        .clip(RoundedCornerShape(10.dp)).background(Color(0xAA000000)).padding(horizontal = 6.dp, vertical = 2.dp),
                    textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis,
                )
            }
        }

        // Прицел в режиме редактирования
        if (edit) Box(Modifier.align(Alignment.Center).size(26.dp).border(2.dp, Color(0xFFFFD54F), CircleShape))

        if (fadeOut) Box(Modifier.fillMaxSize().background(Color.Black))

        TopAppBar(
            title = {
                Column {
                    Text(scene.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("${t.name} · ${Tour.floorName(scene.floor)}", style = MaterialTheme.typography.bodySmall, color = Color(0xFFCFD8DC), maxLines = 1)
                }
            },
            navigationIcon = {
                IconButton(onClick = { vm.screen = Screen.TourEdit(tourId) }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Назад", tint = Color.White) }
            },
            actions = {
                IconButton(onClick = { vm.screen = Screen.TourScene(tourId, sceneId, !edit) }) {
                    Icon(if (edit) Icons.Default.Visibility else Icons.Default.Edit, if (edit) "Режим просмотра" else "Редактировать", tint = Color.White)
                }
                if (edit) IconButton(onClick = { propsDialog = true }) { Icon(Icons.Default.Settings, "Свойства точки", tint = Color.White) }
            },
            colors = TopAppBarDefaults.topAppBarColors(containerColor = Color(0x99000000), titleContentColor = Color.White),
            modifier = Modifier.statusBarsPadding(),
        )

        if (edit) {
            Column(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().background(Color(0xAA000000)).navigationBarsPadding().padding(10.dp),
            ) {
                Text(
                    "Наведите жёлтый круг на дверь или проход, затем:",
                    color = Color(0xFFCFD8DC), style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(8.dp))
                // Кнопки одна под другой — всегда помещаются по ширине
                Column(verticalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                    Button(onClick = { onCaptureNext(yaw.toDouble(), lookPitch.toDouble()) }, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.PhotoCamera, null); Spacer(Modifier.width(6.dp))
                        Text("Снять следующую точку", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    OutlinedButton(onClick = { linkDialog = true }, modifier = Modifier.fillMaxWidth(), enabled = t.scenes.size > 1) {
                        Icon(Icons.Default.AddLink, null); Spacer(Modifier.width(6.dp))
                        Text("Связать с другой точкой", maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        } else {
            // Меню точек по этажам в режиме просмотра
            var listOpen by remember { mutableStateOf(false) }
            Box(Modifier.align(Alignment.BottomEnd).navigationBarsPadding().padding(16.dp)) {
                ExtendedFloatingActionButton(onClick = { listOpen = true }, icon = { Icon(Icons.Default.Add, null) }, text = { Text("Все точки") },
                    containerColor = Card, contentColor = Color.White)
                DropdownMenu(listOpen, { listOpen = false }) {
                    t.floors().forEach { f ->
                        DropdownMenuItem({ Text(Tour.floorName(f), color = Accent) }, {}, enabled = false)
                        t.scenes.filter { it.floor == f }.forEach { s ->
                            DropdownMenuItem({ Text((if (s.id == sceneId) "• " else "   ") + s.title) }, {
                                listOpen = false
                                vm.screen = Screen.TourScene(tourId, s.id, false, from = null)
                            })
                        }
                    }
                }
            }
        }
    }

    // --- Диалоги редактирования ---
    if (linkDialog) {
        AlertDialog(
            onDismissRequest = { linkDialog = false },
            title = { Text("Переход в направлении круга ведёт в…") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(t.scenes.filter { it.id != sceneId }, key = { it.id }) { s ->
                        Row(Modifier.fillMaxWidth().clickable {
                            TourStore.link(scene, s, yaw.toDouble(), lookPitch.toDouble())
                            vm.saveTour(); linkDialog = false
                        }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            PanoThumb(TourStore.imageFile(context, t, s), Modifier.width(90.dp).aspectRatio(2f).clip(RoundedCornerShape(6.dp)))
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(s.title)
                                Text(Tour.floorName(s.floor), color = Color(0xFFB0BEC5), style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { linkDialog = false }) { Text("Отмена") } },
        )
    }

    hotspotDialog?.let { h ->
        var label by remember(h) { mutableStateOf(h.label) }
        val target = t.scene(h.target)
        AlertDialog(
            onDismissRequest = { hotspotDialog = null },
            title = { Text("Переход → ${target?.title ?: "?"}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(label, { label = it }, label = { Text("Подпись над стрелкой") }, singleLine = true)
                    OutlinedButton(onClick = {
                        h.yaw = yaw.toDouble(); h.pitch = lookPitch.toDouble().coerceIn(-60.0, 30.0)
                        h.label = label.trim(); vm.saveTour(); hotspotDialog = null
                    }, modifier = Modifier.fillMaxWidth()) { Text("Переставить в жёлтый круг") }
                    OutlinedButton(onClick = {
                        scene.hotspots.remove(h); vm.saveTour(); hotspotDialog = null
                    }, modifier = Modifier.fillMaxWidth()) { Text("Удалить переход") }
                    if (target != null) OutlinedButton(onClick = {
                        h.label = label.trim(); vm.saveTour(); hotspotDialog = null; goTo(target.id)
                    }, modifier = Modifier.fillMaxWidth()) { Text("Перейти в «${target.title}»") }
                }
            },
            confirmButton = { Button(onClick = { h.label = label.trim(); vm.saveTour(); hotspotDialog = null }) { Text("Сохранить") } },
            dismissButton = { TextButton(onClick = { hotspotDialog = null }) { Text("Отмена") } },
        )
    }

    if (propsDialog) {
        var title by remember { mutableStateOf(scene.title) }
        var floor by remember { mutableStateOf(scene.floor) }
        var isStart by remember { mutableStateOf(t.startScene == scene.id) }
        var confirmRemove by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { propsDialog = false },
            title = { Text("Точка тура") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(title, { title = it }, label = { Text("Название (например, «Номер 101»)") }, singleLine = true)
                    OutlinedTextField(floor, { floor = it }, label = { Text("Этаж (1, 2, 3… или «Подвал»)") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { isStart = !isStart }) {
                        Checkbox(isStart, { isStart = it }); Text("Тур начинается здесь")
                    }
                    OutlinedButton(onClick = {
                        scene.initialYaw = yaw.toDouble(); scene.initialPitch = lookPitch.toDouble()
                        vm.message = "Начальный вид сохранён"
                    }, modifier = Modifier.fillMaxWidth()) { Text("Текущий вид — начальный") }
                    OutlinedButton(onClick = { confirmRemove = true }, modifier = Modifier.fillMaxWidth()) { Text("Удалить точку из тура") }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val oldTitle = scene.title
                    scene.title = title.trim().ifBlank { scene.title }
                    scene.floor = floor.trim().ifBlank { scene.floor }
                    if (isStart) t.startScene = scene.id
                    // подписи стрелок, которые вели сюда со старым названием, обновляем
                    t.scenes.forEach { o -> o.hotspots.filter { it.target == scene.id && (it.label.isBlank() || it.label == oldTitle) }.forEach { it.label = scene.title } }
                    vm.saveTour(); propsDialog = false
                }) { Text("Сохранить") }
            },
            dismissButton = { TextButton(onClick = { propsDialog = false }) { Text("Отмена") } },
        )
        if (confirmRemove) AlertDialog(
            onDismissRequest = { confirmRemove = false },
            title = { Text("Удалить «${scene.title}»?") },
            text = { Text("Точка и все переходы на неё будут удалены из тура.") },
            confirmButton = { Button(onClick = { confirmRemove = false; propsDialog = false; vm.removeScene(scene.id) }) { Text("Удалить") } },
            dismissButton = { TextButton(onClick = { confirmRemove = false }) { Text("Отмена") } },
        )
    }
}
