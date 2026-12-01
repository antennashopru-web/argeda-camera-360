package ru.argeda.camera360

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.io.File

/**
 * Плашка обновления: «Скачать» → прогресс → «Установить» (системный установщик Android).
 * Если телефон ещё не разрешил приложению устанавливать обновления — объясняем и открываем нужную настройку,
 * а после возвращения установка продолжается сама.
 */
@Composable
fun UpdateBanner(vm: AppViewModel, u: UpdateChecker.Update) {
    val context = LocalContext.current
    var askPermission by remember { mutableStateOf(false) }
    var waitingPermissionFor by remember { mutableStateOf<File?>(null) }
    val directApk = u.apkUrl.endsWith(".apk")

    fun openPage() {
        runCatching { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(if (directApk) UpdateChecker.RELEASES_PAGE else u.apkUrl))) }
    }

    fun install(f: File) {
        if (!f.exists()) { vm.updateState = AppViewModel.UpdateState.Idle; return }
        if (!UpdateInstaller.canInstall(context)) { waitingPermissionFor = f; askPermission = true; return }
        runCatching { context.startActivity(UpdateInstaller.installIntent(context, f)) }
            .onFailure { vm.updateState = AppViewModel.UpdateState.Failed("Не удалось открыть установщик: ${it.message}") }
    }

    // Вернулись из настроек — если разрешение дали, сразу продолжаем установку.
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) {
                val f = waitingPermissionFor
                if (f != null && UpdateInstaller.canInstall(context)) { waitingPermissionFor = null; install(f) }
            }
        }
        lifecycle.addObserver(obs)
        onDispose { lifecycle.removeObserver(obs) }
    }

    val st = vm.updateState
    Column(
        Modifier.fillMaxWidth().padding(12.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF1E3A4C))
            .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(if (st is AppViewModel.UpdateState.Ready) Icons.Default.SystemUpdate else Icons.Default.Download, null, tint = Color(0xFF4FC3F7))
            Spacer(Modifier.size(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    when (st) {
                        is AppViewModel.UpdateState.Ready -> "Обновление ${u.version} скачано"
                        is AppViewModel.UpdateState.Downloading -> "Скачиваю обновление ${u.version}…"
                        else -> "Доступно обновление ${u.version}"
                    },
                    color = Color.White,
                )
                Text(
                    when (st) {
                        is AppViewModel.UpdateState.Idle -> "Скачается прямо в приложение, фото и туры сохранятся"
                        is AppViewModel.UpdateState.Downloading -> if (st.progress >= 0) "${(st.progress * 100).toInt()}%" else "Идёт загрузка"
                        is AppViewModel.UpdateState.Ready -> "Нажмите «Установить» и подтвердите в окне Android"
                        is AppViewModel.UpdateState.Failed -> st.message
                    },
                    color = if (st is AppViewModel.UpdateState.Failed) Color(0xFFFF8A80) else Color(0xFFB0BEC5),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (st is AppViewModel.UpdateState.Downloading) {
            if (st.progress >= 0) LinearProgressIndicator(progress = { st.progress }, Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp))
            else LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp, end = 8.dp))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.End) {
            when (st) {
                is AppViewModel.UpdateState.Idle -> {
                    TextButton(onClick = { vm.update = null }) { Text("Позже") }
                    if (directApk) Button(onClick = { vm.downloadUpdate() }) { Text("Скачать") }
                    else Button(onClick = { openPage() }) { Text("Открыть") }
                }
                is AppViewModel.UpdateState.Downloading -> TextButton(onClick = { vm.cancelUpdateDownload() }) { Text("Отмена") }
                is AppViewModel.UpdateState.Ready -> {
                    TextButton(onClick = { vm.update = null }) { Text("Позже") }
                    Button(onClick = { install(st.file) }) { Text("Установить") }
                }
                is AppViewModel.UpdateState.Failed -> {
                    TextButton(onClick = { openPage() }) { Text("Через браузер") }
                    Button(onClick = { vm.downloadUpdate() }) { Text("Повторить") }
                }
            }
        }
    }

    if (askPermission) AlertDialog(
        onDismissRequest = { askPermission = false },
        title = { Text("Разрешите установку обновлений") },
        text = {
            Text(
                "Android спрашивает это один раз для приложений не из Google Play.\n\n" +
                    "Сейчас откроются настройки: включите «Разрешить установку из этого источника» и вернитесь назад — " +
                    "установка продолжится сама."
            )
        },
        confirmButton = {
            Button(onClick = {
                askPermission = false
                runCatching { context.startActivity(UpdateInstaller.permissionIntent(context)) }
                    .onFailure { waitingPermissionFor = null; openPage() }
            }) { Text("Открыть настройки") }
        },
        dismissButton = { TextButton(onClick = { askPermission = false; waitingPermissionFor = null }) { Text("Отмена") } },
    )
}
