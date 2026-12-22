package app.pomnyu.ui

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.StickyNote2
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.pomnyu.data.Repo
import app.pomnyu.data.Settings
import app.pomnyu.data.toJson
import app.pomnyu.logic.Engine
import app.pomnyu.notify.Notifier
import app.pomnyu.sense.TrackerService
import java.time.LocalDate

enum class Tab(val label: String) { TODAY("Сегодня"), PLAN("План"), NOTES("Заметки"), PLACES("Места") }

@Composable
fun AppRoot(startQuickAdd: String? = null) {
    val st by Repo.state.collectAsStateWithLifecycle()
    val live by Engine.live.collectAsState()
    var tab by rememberSaveable { mutableStateOf(Tab.TODAY) }
    var openId by rememberSaveable { mutableStateOf<Long?>(null) }
    var quick by rememberSaveable { mutableStateOf(startQuickAdd != null) }
    var quickText by rememberSaveable { mutableStateOf(startQuickAdd) }
    var quickDay by rememberSaveable { mutableStateOf<Long?>(null) }
    var settings by rememberSaveable { mutableStateOf(false) }

    if (settings) { SettingsScreen(st.settings) { settings = false }; return }
    BackHandler(enabled = tab != Tab.TODAY) { tab = Tab.TODAY }

    Scaffold(
        bottomBar = {
            NavigationBar {
                val icons = mapOf(Tab.TODAY to Icons.Outlined.Today, Tab.PLAN to Icons.Outlined.CalendarMonth,
                    Tab.NOTES to Icons.AutoMirrored.Outlined.StickyNote2, Tab.PLACES to Icons.Outlined.Place)
                Tab.entries.forEach { t ->
                    NavigationBarItem(selected = tab == t, onClick = { tab = t }, icon = { Icon(icons[t]!!, null) }, label = { Text(t.label) })
                }
            }
        },
        floatingActionButton = {
            if (tab != Tab.PLACES) Column(horizontalAlignment = Alignment.End) {
                SmallFloatingActionButton(onClick = { quickText = "voice"; quickDay = null; quick = true },
                    containerColor = MaterialTheme.colorScheme.secondaryContainer) { Icon(Icons.Outlined.Mic, "Надиктовать") }
                Spacer(Modifier.padding(4.dp))
                FloatingActionButton(onClick = { quickText = null; quickDay = null; quick = true },
                    containerColor = MaterialTheme.colorScheme.primary, contentColor = MaterialTheme.colorScheme.onPrimary) { Icon(Icons.Outlined.Add, "Добавить") }
            }
        }
    ) { pad ->
        Surface(Modifier.fillMaxSize().padding(bottom = pad.calculateBottomPadding()), color = MaterialTheme.colorScheme.background) {
            AnimatedContent(tab, transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "tab") { t ->
                when (t) {
                    Tab.TODAY -> TodayScreen(st, live, onOpen = { openId = it.id }, onSettings = { settings = true }, onPlaces = { tab = Tab.PLACES })
                    Tab.PLAN -> PlanScreen(st, onOpen = { openId = it.id }, onAdd = { quickDay = it.toEpochDay(); quickText = null; quick = true })
                    Tab.NOTES -> NotesScreen(st, onOpen = { openId = it.id })
                    Tab.PLACES -> PlacesScreen(st, live)
                }
            }
        }
    }
    if (quick) QuickAddSheet(st, quickDay?.let { LocalDate.ofEpochDay(it) }, quickText, noteMode = tab == Tab.NOTES) { quick = false; quickText = null }
    openId?.let { id -> st.tasks.firstOrNull { it.id == id }?.let { TaskSheet(it, st) { openId = null } } ?: run { openId = null } }
}

// ====================== Настройки ======================

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(s: Settings, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var pick by remember { mutableStateOf<String?>(null) }
    BackHandler(onBack = onBack)
    Column(Modifier.fillMaxSize().statusBarsPadding().verticalScroll(rememberScrollState()).padding(bottom = 40.dp)) {
        Row(Modifier.padding(start = 4.dp, top = 8.dp, end = 16.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Outlined.ArrowBack, "Назад") }
            Text("Настройки", style = MaterialTheme.typography.headlineMedium)
        }
        SectionTitle("Фоновая работа")
        Toggle("Следить за местом", "Фоновое уведомление «Помню рядом» будет всегда в шторке — так Android не выключит приложение.", s.tracking) { v ->
            Repo.settings { it.copy(tracking = v) }; if (v) TrackerService.start(ctx) else TrackerService.stop(ctx)
        }
        SetupCard(onlyMissing = false)

        SectionTitle("Без спама")
        Row(Modifier.padding(horizontal = 20.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Тихие часы", style = MaterialTheme.typography.titleSmall)
                Text("Напоминания по месту ждут утра. Назначенные вами по времени и «пора выходить» приходят всегда.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            TextButton(onClick = { pick = "from" }) { Text(hm(s.quietFrom)) }
            Text("–")
            TextButton(onClick = { pick = "to" }) { Text(hm(s.quietTo)) }
        }
        Toggle("Сон после ночной смены", "Днём после ночной смены — тишина, а ночью перед сменой напоминания идут как обычно. Смены я определяю сам по времени на работе.", s.sleepAfterNight) { v -> Repo.settings { it.copy(sleepAfterNight = v) } }
        Choice("Одно место — не чаще раза в", listOf(5, 10, 15, 30), s.cooldownMin, { "$it мин" }) { v -> Repo.settings { it.copy(cooldownMin = v) } }
        Choice("Напоминать после прихода через", listOf(30, 60, 120), s.dwellSec, { if (it < 60) "$it с" else "${it / 60} мин" }) { v -> Repo.settings { it.copy(dwellSec = v) } }
        Choice("Запас ко времени выхода", listOf(0, 5, 10, 15), s.bufferMin, { "$it мин" }) { v -> Repo.settings { it.copy(bufferMin = v) } }

        SectionTitle("Погода")
        Toggle("Учитывать дождь", "Пункты «(если нет дождя)» убираются из списка в дождь. Сервис погоды получает только район (~1 км), без точного адреса.", s.weather) { v -> Repo.settings { it.copy(weather = v) } }

        SectionTitle("Проверка")
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = {
                val t = Repo.s.tasks.firstOrNull { it.items.isNotEmpty() } ?: Repo.s.tasks.firstOrNull()
                if (t != null) Notifier.show(ctx, Engine.Notif("test", listOf(t), "Проверка: так выглядит напоминание"))
            }) { Text("Тестовое уведомление") }
            OutlinedButton(onClick = {
                ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("application/json")
                    .putExtra(Intent.EXTRA_TEXT, Repo.s.toJson().toString(2)), "Сохранить копию данных"))
            }) { Text("Экспорт данных") }
        }
        HorizontalDivider(Modifier.padding(20.dp))
        Text("«Помню» 0.1 — тестовая сборка. Всё хранится только на телефоне: места, посещения, заметки. Журнал решений на вкладке «Места» объясняет каждое уведомление.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 20.dp))
    }
    pick?.let { which ->
        val init = if (which == "from") s.quietFrom else s.quietTo
        val ts = rememberTimePickerState(init / 60, init % 60, is24Hour = true)
        AlertDialog(onDismissRequest = { pick = null }, title = { Text(if (which == "from") "Тишина с" else "Тишина до") }, text = { TimePicker(ts) },
            confirmButton = { TextButton(onClick = {
                val m = ts.hour * 60 + ts.minute
                Repo.settings { if (which == "from") it.copy(quietFrom = m) else it.copy(quietTo = m) }; pick = null
            }) { Text("Готово") } },
            dismissButton = { TextButton(onClick = { pick = null }) { Text("Отмена") } })
    }
}

private fun hm(m: Int) = "%02d:%02d".format(m / 60, m % 60)

@Composable
private fun Toggle(title: String, sub: String, v: Boolean, on: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Spacer(Modifier.width(12.dp))
        Switch(v, on)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun <T> Choice(title: String, opts: List<T>, v: T, label: (T) -> String, on: (T) -> Unit) {
    Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall)
        FlowRow(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            opts.forEach { o -> FilterChip(selected = o == v, onClick = { on(o) }, label = { Text(label(o)) }) }
        }
    }
}
