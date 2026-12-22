package app.pomnyu.ui

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.BatteryAlert
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Schedule
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import app.pomnyu.sense.TrackerService

data class Step(val key: String, val icon: ImageVector, val title: String, val why: String, val ok: Boolean, val required: Boolean)

object Perms {
    fun fine(c: Context) = TrackerService.has(c, Manifest.permission.ACCESS_FINE_LOCATION)
    fun background(c: Context) = Build.VERSION.SDK_INT < 29 || TrackerService.has(c, Manifest.permission.ACCESS_BACKGROUND_LOCATION)
    fun notif(c: Context) = Build.VERSION.SDK_INT < 33 || TrackerService.has(c, Manifest.permission.POST_NOTIFICATIONS)
    fun activity(c: Context) = Build.VERSION.SDK_INT < 29 || TrackerService.has(c, Manifest.permission.ACTIVITY_RECOGNITION)
    fun battery(c: Context) = c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)
    fun exact(c: Context) = Build.VERSION.SDK_INT < 31 || c.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    fun steps(c: Context) = listOf(
        Step("fine", Icons.Outlined.LocationOn, "Точное местоположение", "Чтобы понимать, что вы пришли домой, в парк или на работу", fine(c), true),
        Step("notif", Icons.Outlined.Notifications, "Уведомления", "Без них напоминания не появятся", notif(c), true),
        Step("bg", Icons.Outlined.MyLocation, "Место — «Разрешить всегда»", "Чтобы работать, когда телефон в кармане и экран выключен", background(c), true),
        Step("act", Icons.Outlined.DirectionsWalk, "Физическая активность", "Отличает «иду», «еду», «стою»: не напоминает на ходу, экономит батарею", activity(c), false),
        Step("bat", Icons.Outlined.BatteryAlert, "Без ограничений батареи", "OnePlus агрессивно выгружает фоновые приложения — без этого напоминания опаздывают", battery(c), true),
        Step("exact", Icons.Outlined.Schedule, "Точные будильники", "Чтобы напоминание по времени приходило минута в минуту", exact(c), false)
    )

    fun allRequired(c: Context) = steps(c).filter { it.required }.all { it.ok }

    fun appSettings(c: Context) = c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

/** Пошаговая настройка разрешений: каждое — с объяснением зачем. */
@SuppressLint("BatteryLife")
@Composable
fun SetupCard(onlyMissing: Boolean = true) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LifecycleResumeEffect(Unit) { tick++; TrackerService.start(ctx); onPauseOrDispose { } }
    val refresh = { tick++; TrackerService.start(ctx) }
    val fineL = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { refresh() }
    val oneL = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { refresh() }
    val steps = remember(tick) { Perms.steps(ctx) }
    val missing = steps.filter { !it.ok }
    if (onlyMissing && missing.isEmpty()) return

    AppCard(color = MaterialTheme.colorScheme.primaryContainer) {
        Column(Modifier.padding(18.dp)) {
            Text(if (missing.isEmpty()) "Всё настроено" else "Настройка: ${steps.size - missing.size} из ${steps.size}",
                style = MaterialTheme.typography.titleLarge, color = MaterialTheme.colorScheme.onPrimaryContainer)
            Text("Секретарю нужно знать, где вы, даже когда телефон в кармане. Данные не покидают телефон.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
            for (s in if (onlyMissing) missing else steps) {
                Row(Modifier.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(if (s.ok) Icons.Outlined.CheckCircle else s.icon, null, tint = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.size(24.dp))
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.title + if (!s.required) " · желательно" else "", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                        Text(s.why, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    }
                    if (!s.ok) {
                        Spacer(Modifier.width(8.dp))
                        FilledTonalButton(onClick = {
                            when (s.key) {
                                "fine" -> fineL.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                                "notif" -> if (Build.VERSION.SDK_INT >= 33) oneL.launch(Manifest.permission.POST_NOTIFICATIONS)
                                "bg" -> if (!Perms.fine(ctx)) fineL.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
                                    else if (Build.VERSION.SDK_INT >= 29) oneL.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                                "act" -> if (Build.VERSION.SDK_INT >= 29) oneL.launch(Manifest.permission.ACTIVITY_RECOGNITION)
                                "bat" -> runCatching {
                                    ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + ctx.packageName)))
                                }.onFailure { Perms.appSettings(ctx) }
                                "exact" -> if (Build.VERSION.SDK_INT >= 31) runCatching {
                                    ctx.startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:" + ctx.packageName)))
                                }.onFailure { Perms.appSettings(ctx) }
                            }
                        }) { Text("Разрешить") }
                    }
                }
            }
            if (missing.any { it.key == "bat" } || !onlyMissing) {
                Text("На OnePlus ещё: Настройки → Приложения → Помню → Батарея → «Не ограничивать» и включить «Автозапуск».",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer, modifier = Modifier.padding(top = 8.dp))
                androidx.compose.material3.TextButton(onClick = { Perms.appSettings(ctx) }) { Text("Открыть настройки приложения") }
            }
        }
    }
}
