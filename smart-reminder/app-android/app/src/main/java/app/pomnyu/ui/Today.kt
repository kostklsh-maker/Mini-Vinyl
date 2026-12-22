package app.pomnyu.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DirectionsRun
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.WbSunny
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.pomnyu.data.AppState
import app.pomnyu.data.PlaceKind
import app.pomnyu.data.Repo
import app.pomnyu.data.Status
import app.pomnyu.data.Task
import app.pomnyu.data.TriggerType
import app.pomnyu.logic.Engine
import app.pomnyu.logic.Fmt
import app.pomnyu.logic.Routine
import app.pomnyu.logic.Travel
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class Secretary(val title: String, val text: String, val icon: ImageVector, val urgent: Boolean, val task: Task?)

/** Главная мысль секретаря на сейчас: что важнее всего в ближайшие часы. */
fun secretary(st: AppState, live: Engine.Live, now: Long): Secretary {
    val here = st.places.firstOrNull { live.places[it.id]?.first == Engine.PState.HERE }
    val route = st.tasks.filter { it.status == Status.ACTIVE && it.trigger.type == TriggerType.ROUTE && (it.trigger.at ?: 0) > now - 20 * 60_000 && (it.trigger.at ?: 0) - now < 14 * 3600_000 }
        .minByOrNull { it.trigger.at!! }
    if (route != null) {
        val to = Repo.resolvePlace(route.trigger.place, st)
        val est = if (to != null) Travel.estimate(st, here, live.sig.lat, live.sig.lon, to) else Travel.Est(30, false, null)
        val leave = route.trigger.at!! - (est.minutes + st.settings.bufferMin) * 60_000L
        val mins = ((leave - now) / 60_000).toInt()
        val dest = to?.let { Engine.whereTo(it) } ?: Fmt.placeName(route.trigger.place, st).lowercase()
        val title = when {
            to != null && here?.id == to.id -> "Вы уже на месте"
            mins <= 0 -> "Пора выходить $dest"
            mins < 60 -> "Выходить через $mins мин"
            else -> "Выйти в ${Fmt.time(leave)}"
        }
        return Secretary(title, "${route.title} — к ${Fmt.time(route.trigger.at!!)}. Дорога ~${Travel.fmt(est.minutes)}" +
            (est.fromName?.let { " от «$it»" } ?: "") + (if (est.learned) ", по вашим поездкам" else "") + ". Напомню, когда пора, где бы вы ни были.",
            Icons.Outlined.DirectionsRun, mins <= 15, route)
    }
    val fired = st.tasks.filter { it.status == Status.NOTIFIED }.maxByOrNull { it.notifiedAt ?: 0 }
    if (fired != null && now - (fired.notifiedAt ?: 0) < 3 * 3600_000) {
        return Secretary("Не забудьте", fired.title + (if (fired.items.isNotEmpty()) ": " + fired.items.filterNot { it.done }.joinToString(", ") { it.text } else ""),
            triggerIcon(fired), true, fired)
    }
    val time = st.tasks.filter { it.status == Status.ACTIVE && it.trigger.type == TriggerType.TIME && (it.trigger.at ?: 0) > now }.minByOrNull { it.trigger.at!! }
    val waitHome = st.tasks.count { it.status == Status.ACTIVE && it.trigger.type in setOf(TriggerType.ARRIVE, TriggerType.ROUTINE) && Repo.resolvePlace(it.trigger.place, st)?.kind == PlaceKind.HOME }
    if (time != null && time.trigger.at!! - now < 6 * 3600_000) return Secretary("В ${Fmt.time(time.trigger.at)}", time.title, triggerIcon(time), false, time)
    if (here?.kind != PlaceKind.HOME && waitHome > 0) return Secretary("Дома ждут: $waitHome", "Напомню через минуту после того, как придёте. Не раньше и без повторов.", Icons.Outlined.Home, false, null)
    return Secretary("Всё спокойно", "Я рядом: напомню, когда придёт время или вы окажетесь в нужном месте. Добавьте что-нибудь голосом — кнопка внизу.", Icons.Outlined.WbSunny, false, null)
}

@Composable
fun TodayScreen(st: AppState, live: Engine.Live, onOpen: (Task) -> Unit, onSettings: () -> Unit, onPlaces: () -> Unit) {
    val ctx = LocalContext.current
    val now = live.updated.takeIf { it > 0 } ?: System.currentTimeMillis()
    val z = ZoneId.systemDefault()
    val today = LocalDate.now()
    fun dayOf(ms: Long) = Instant.ofEpochMilli(ms).atZone(z).toLocalDate()
    val tasks = st.tasks
    val fired = tasks.filter { it.status == Status.NOTIFIED }.sortedByDescending { it.notifiedAt }
    val byTime = tasks.filter { it.status == Status.ACTIVE && it.trigger.type in setOf(TriggerType.TIME, TriggerType.ROUTE) && it.trigger.at != null && !dayOf(it.trigger.at).isAfter(today) }
        .sortedBy { it.trigger.at }
    val byPlace = tasks.filter { it.status == Status.ACTIVE && it.trigger.type in setOf(TriggerType.ARRIVE, TriggerType.LEAVE, TriggerType.ROUTINE) }
    val agenda = tasks.filter { it.status == Status.ACTIVE && it.trigger.type == TriggerType.NONE && it.day != null && it.day <= today.toEpochDay() }
    val done = tasks.filter { it.status == Status.DONE && it.doneAt != null && dayOf(it.doneAt) == today }
    var showDone by rememberSaveable { mutableStateOf(false) }
    val sec = remember(st, live) { secretary(st, live, now) }
    val hasHome = st.places.any { it.kind == PlaceKind.HOME }
    val shifts = remember(st.visits, st.places) { Routine.shifts(st.visits, st.places) }
    val dayType = if (shifts.isNotEmpty()) Routine.TYPES[Routine.dayType(shifts, now)] else null

    LazyColumn(Modifier.fillMaxSize(), contentPadding = ListPad) {
        item {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 8.dp, top = 12.dp), verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(Fmt.longDate(today).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.headlineMedium)
                    val here = live.here
                    val parts = listOfNotNull(
                        here?.let { st.places.firstOrNull { p -> p.name == it }?.let { p -> Engine.where(p).replaceFirstChar { c -> c.uppercase() } } } ?: "Вне известных мест",
                        Engine.ACT[live.sig.activity]?.takeIf { live.sig.activity != "unknown" },
                        dayType
                    )
                    Text(parts.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
                IconButton(onClick = onSettings) { Icon(Icons.Outlined.Settings, "Настройки") }
            }
        }
        item {
            val bg = if (sec.urgent) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.primary
            val fg = if (sec.urgent) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onPrimary
            AppCard(Modifier.padding(top = 12.dp), color = bg, onClick = sec.task?.let { { onOpen(it) } }) {
                Row(Modifier.padding(20.dp), verticalAlignment = Alignment.Top) {
                    Icon(sec.icon, null, tint = fg, modifier = Modifier.size(28.dp))
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(sec.title, style = MaterialTheme.typography.headlineSmall, color = fg)
                        Text(sec.text, style = MaterialTheme.typography.bodyMedium, color = fg, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
        }
        item { SetupCard() }
        if (!hasHome) item {
            AppCard(color = MaterialTheme.colorScheme.secondaryContainer) {
                Column(Modifier.padding(18.dp)) {
                    Text("Где ваш дом?", style = MaterialTheme.typography.titleLarge)
                    Text("Если вы сейчас дома — запомню это место и вашу домашнюю сеть Wi-Fi. Дом — главная точка: «когда приду домой», «перед выходом».",
                        style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
                    Row {
                        Button(onClick = { addPlaceHere(ctx, "Дом", PlaceKind.HOME, 80, true) }) { Text("Я дома — запомнить") }
                        Spacer(Modifier.width(8.dp))
                        TextButton(onClick = onPlaces) { Text("Позже") }
                    }
                }
            }
        }
        if (fired.isNotEmpty()) {
            item { SectionTitle("Напомнил — отметьте") }
            items(fired, key = { "f" + it.id }) { t -> TaskRow(t, st, { onOpen(t) }) { toggle(t) } }
        }
        item { SectionTitle("Сегодня по времени") }
        if (byTime.isEmpty()) item { Hint("Ничего ко времени. Скажите «завтра в 10 позвонить…» или «быть на работе к 22:30».") }
        items(byTime, key = { "t" + it.id }) { t -> TaskRow(t, st, { onOpen(t) }) { toggle(t) } }
        item { SectionTitle("Ждут места") }
        if (byPlace.isEmpty()) item { Hint("Скажите «когда приду домой…» или «перед выходом взять…» — напомню в нужном месте.") }
        val groups = byPlace.groupBy { Fmt.placeName(it.trigger.place, st) }
        groups.forEach { (place, list) ->
            item(key = "g$place") {
                Row(Modifier.padding(start = 20.dp, top = 6.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    val isHere = live.here == place
                    Dot(if (isHere) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant)
                    Spacer(Modifier.width(8.dp))
                    Text(place + if (isHere) " · вы здесь" else "", style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(list, key = { "p" + it.id }) { t -> TaskRow(t, st, { onOpen(t) }) { toggle(t) } }
        }
        if (agenda.isNotEmpty()) {
            item { SectionTitle("На сегодня") }
            items(agenda, key = { "a" + it.id }) { t -> TaskRow(t, st, { onOpen(t) }) { toggle(t) } }
        }
        if (done.isNotEmpty()) {
            item {
                SectionTitle("Выполнено сегодня · ${done.size}") {
                    IconButton(onClick = { showDone = !showDone }) { Icon(if (showDone) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore, if (showDone) "Свернуть" else "Показать") }
                }
            }
            if (showDone) items(done, key = { "d" + it.id }) { t -> TaskRow(t, st, { onOpen(t) }) { toggle(t) } }
        }
    }
}

@Composable
fun Hint(text: String) = Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
    modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp))

fun toggle(t: Task) {
    val now = System.currentTimeMillis()
    Repo.editTask(t.id) {
        if (it.status == Status.DONE) it.copy(status = Status.ACTIVE, doneAt = null)
        else app.pomnyu.logic.Recur.next(it, now)?.copy(doneAt = now, notifiedAt = null) ?: it.copy(status = Status.DONE, doneAt = now)
    }
}

val Urgent = Color(0xFFFF5A4E)
