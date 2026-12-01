package ru.argeda.camera360

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/** Настройки: логотип на полу (надир) и журнал ошибок. */
@Composable
fun SettingsDialog(vm: AppViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var nadirOn by remember { mutableStateOf(Settings.nadirEnabled(context)) }
    var size by remember { mutableFloatStateOf(Settings.nadirSize(context).toFloat()) }
    var logoRev by remember { mutableIntStateOf(0) }
    var logo by remember { mutableStateOf<Bitmap?>(null) }
    var levelOn by remember { mutableStateOf(Settings.levelEnabled(context)) }
    var reports by remember { mutableIntStateOf(CrashLog.reports(context).size) }
    LaunchedEffect(logoRev) { logo = withContext(Dispatchers.IO) { NadirLogo.load(context) } }

    val logoPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val err = withContext(Dispatchers.IO) { runCatching { NadirLogo.setCustom(context, uri) }.exceptionOrNull() }
            if (err != null) vm.message = "Не удалось открыть картинку: ${err.message}"
            logoRev++
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Настройки") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Уровень при съёмке", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Линия горизонта и шкала вверх/вниз: зелёные, когда телефон держится ровно.",
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFFB0BEC5),
                        )
                    }
                    Switch(levelOn, { levelOn = it; Settings.setLevelEnabled(context, it) })
                }
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Логотип на полу", style = MaterialTheme.typography.titleMedium)
                        Text(
                            "Круг с логотипом закрывает ноги и штатив внизу панорамы. Ставится на новые снимки.",
                            style = MaterialTheme.typography.bodySmall, color = Color(0xFFB0BEC5),
                        )
                    }
                    Switch(nadirOn, { nadirOn = it; Settings.setNadirEnabled(context, it) })
                }
                if (nadirOn) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        logo?.let { Image(it.asImageBitmap(), "Логотип", Modifier.size(84.dp).clip(CircleShape)) }
                        Spacer(Modifier.width(12.dp))
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            OutlinedButton(onClick = {
                                logoPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                            }) { Text("Своя картинка…") }
                            if (NadirLogo.hasCustom(context)) OutlinedButton(onClick = {
                                NadirLogo.clearCustom(context); logoRev++
                            }) { Text("Стандартный ARGEDA") }
                        }
                    }
                    Text("Размер: ${size.roundToInt()}°", style = MaterialTheme.typography.bodyMedium)
                    Slider(
                        value = size,
                        onValueChange = { size = it },
                        onValueChangeFinished = { Settings.setNadirSize(context, size.toDouble()) },
                        valueRange = NadirLogo.MIN_RADIUS_DEG.toFloat()..NadirLogo.MAX_RADIUS_DEG.toFloat(),
                    )
                }
                HorizontalDivider()
                Text("Журнал ошибок", style = MaterialTheme.typography.titleMedium)
                Text(
                    if (reports == 0) "Ошибок не было." else "Записей: $reports. Отчёт хранится только на телефоне, отправляете его вы сами.",
                    style = MaterialTheme.typography.bodySmall, color = Color(0xFFB0BEC5),
                )
                if (reports > 0) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = {
                        runCatching { context.startActivity(CrashLog.shareIntent(context)) }
                        CrashLog.markSeen(context); vm.crashBanner = false
                    }) { Text("Отправить") }
                    OutlinedButton(onClick = { CrashLog.clear(context); reports = 0; vm.crashBanner = false }) { Text("Очистить") }
                }
                HorizontalDivider()
                Text(
                    "ARGEDA Камера 360, версия ${BuildConfig.VERSION_NAME}",
                    style = MaterialTheme.typography.bodySmall, color = Color(0xFF90A4AE),
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                )
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } },
    )
}
