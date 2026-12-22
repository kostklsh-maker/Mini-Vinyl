package app.pomnyu.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.outlined.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.pomnyu.data.AppState
import app.pomnyu.data.Repeat
import app.pomnyu.data.Status
import app.pomnyu.data.Task
import app.pomnyu.data.TriggerType
import app.pomnyu.logic.Fmt
import app.pomnyu.logic.Routine
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.TextStyle

/** Задачи, которые относятся к дню: по времени, по дню в ежедневнике, повторы. */
fun tasksOn(st: AppState, d: LocalDate): List<Task> {
    val z = ZoneId.systemDefault()
    fun dayOf(ms: Long) = Instant.ofEpochMilli(ms).atZone(z).toLocalDate()
    return st.tasks.filter { t ->
        val at = t.trigger.at?.let(::dayOf)
        val base = at ?: t.day?.let { LocalDate.ofEpochDay(it) }
        when {
            t.status == Status.DONE -> t.doneAt?.let(::dayOf) == d && base == d
            base == d -> true
            base != null && d.isAfter(base) && t.status == Status.ACTIVE -> when (t.repeat) {
                Repeat.DAILY -> true
                Repeat.WEEKDAYS -> d.dayOfWeek != DayOfWeek.SATURDAY && d.dayOfWeek != DayOfWeek.SUNDAY
                Repeat.WEEKLY -> d.dayOfWeek == base.dayOfWeek
                else -> false
            }
            else -> false
        }
    }.sortedBy { it.trigger.at?.let { a -> Instant.ofEpochMilli(a).atZone(z).toLocalTime().toSecondOfDay() } ?: 999_999 }
}

@Composable
fun PlanScreen(st: AppState, onOpen: (Task) -> Unit, onAdd: (LocalDate) -> Unit) {
    val today = LocalDate.now()
    var sel by rememberSaveable { mutableStateOf(today.toEpochDay()) }
    var month by rememberSaveable { mutableStateOf(false) }
    val selDay = LocalDate.ofEpochDay(sel)
    val shifts = remember(st.visits, st.places) { Routine.shifts(st.visits, st.places) }
    val z = ZoneId.systemDefault()
    fun shiftOn(d: LocalDate) = shifts.firstOrNull { Instant.ofEpochMilli(it.start).atZone(z).toLocalDate() == d }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = ListPad) {
        item {
            Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 12.dp, top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("План", style = MaterialTheme.typography.headlineMedium, modifier = Modifier.weight(1f))
                FilterChip(selected = !month, onClick = { month = false }, label = { Text("Неделя") })
                Spacer(Modifier.width(6.dp))
                FilterChip(selected = month, onClick = { month = true }, label = { Text("Месяц") })
            }
        }
        item {
            if (!month) WeekStrip(st, selDay, today, ::shiftOn) { sel = it.toEpochDay() }
            else MonthGrid(st, selDay, today, ::shiftOn) { sel = it.toEpochDay() }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 12.dp, top = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(Fmt.dayName(selDay, today).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.titleLarge)
                    shiftOn(selDay)?.let {
                        Text("Смена ${Fmt.time(it.start)}–${Fmt.time(it.end)} · " + (Routine.TYPES[it.kind] ?: ""), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                OutlinedButton(onClick = { onAdd(selDay) }) { Icon(Icons.Outlined.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp)); Text("На этот день") }
            }
        }
        val list = tasksOn(st, selDay)
        if (list.isEmpty()) item { EmptyHint("День свободен", "Добавьте дело на этот день — со временем или без. Заметки «по месту» живут на вкладке «Сегодня».") }
        items(list, key = { it.id }) { t -> TaskRow(t, st, { onOpen(t) }) { toggle(t) } }
        val later = st.tasks.filter { it.status == Status.ACTIVE && (it.trigger.at ?: (it.day?.let { d -> LocalDate.ofEpochDay(d).atStartOfDay(z).toInstant().toEpochMilli() } ?: 0)) > today.plusDays(7).atStartOfDay(z).toInstant().toEpochMilli() }
        if (later.isNotEmpty() && !month) {
            item { SectionTitle("Дальше, чем через неделю") }
            items(later.sortedBy { it.trigger.at ?: (it.day!! * 86_400_000) }, key = { "l" + it.id }) { t -> TaskRow(t, st, { onOpen(t) }) { toggle(t) } }
        }
    }
}

@Composable
private fun WeekStrip(st: AppState, sel: LocalDate, today: LocalDate, shiftOn: (LocalDate) -> Routine.Shift?, onPick: (LocalDate) -> Unit) {
    val days = remember(today) { (-3..60).map { today.plusDays(it.toLong()) } }
    val state = rememberLazyListState(initialFirstVisibleItemIndex = 2)
    LazyRow(state = state, modifier = Modifier.padding(top = 12.dp), contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(days, key = { it.toEpochDay() }) { d ->
            DayCell(d, d == sel, d == today, tasksOn(st, d).count { it.status != Status.DONE }, shiftOn(d) != null, Modifier.width(52.dp)) { onPick(d) }
        }
    }
}

@Composable
private fun MonthGrid(st: AppState, sel: LocalDate, today: LocalDate, shiftOn: (LocalDate) -> Routine.Shift?, onPick: (LocalDate) -> Unit) {
    var ym by remember { mutableStateOf(YearMonth.from(sel)) }
    Column(Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { ym = ym.minusMonths(1) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowLeft, "Предыдущий месяц") }
            Text(ym.month.getDisplayName(TextStyle.FULL_STANDALONE, Fmt.RU).replaceFirstChar { it.uppercase() } + " " + ym.year,
                style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f), textAlign = TextAlign.Center)
            IconButton(onClick = { ym = ym.plusMonths(1) }) { Icon(Icons.AutoMirrored.Outlined.KeyboardArrowRight, "Следующий месяц") }
        }
        Row {
            DayOfWeek.entries.forEach {
                Text(it.getDisplayName(TextStyle.SHORT_STANDALONE, Fmt.RU), Modifier.weight(1f), textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        val first = ym.atDay(1)
        val offset = first.dayOfWeek.value - 1
        val cells = (0 until 42).map { first.plusDays((it - offset).toLong()) }
        cells.chunked(7).forEach { week ->
            if (week.first().month != ym.month && week.last().month != ym.month) return@forEach
            Row {
                week.forEach { d ->
                    Box(Modifier.weight(1f).padding(2.dp)) {
                        if (d.month == ym.month) DayCell(d, d == sel, d == today, tasksOn(st, d).count { it.status != Status.DONE }, shiftOn(d) != null, Modifier.fillMaxWidth(), compact = true) { onPick(d) }
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(d: LocalDate, selected: Boolean, today: Boolean, count: Int, shift: Boolean, modifier: Modifier, compact: Boolean = false, onClick: () -> Unit) {
    val bg = when { selected -> MaterialTheme.colorScheme.primary; today -> MaterialTheme.colorScheme.primaryContainer; else -> MaterialTheme.colorScheme.surfaceContainerLow }
    val fg = when { selected -> MaterialTheme.colorScheme.onPrimary; today -> MaterialTheme.colorScheme.onPrimaryContainer; else -> MaterialTheme.colorScheme.onSurface }
    Column(modifier.clip(RoundedCornerShape(16.dp)).background(bg).clickable(onClick = onClick).padding(vertical = if (compact) 6.dp else 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally) {
        if (!compact) Text(d.dayOfWeek.getDisplayName(TextStyle.SHORT_STANDALONE, Fmt.RU), style = MaterialTheme.typography.labelSmall, color = fg)
        Text(d.dayOfMonth.toString(), style = MaterialTheme.typography.titleMedium, color = fg)
        Row(Modifier.height(8.dp).padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            if (count > 0) Dot(if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary, 6)
            if (count > 2) Dot(if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary, 6)
            if (shift) Dot(MaterialTheme.colorScheme.tertiary, 6)
        }
    }
}

// ====================== Заметки ======================

@Composable
fun NotesScreen(st: AppState, onOpen: (Task) -> Unit) {
    var q by rememberSaveable { mutableStateOf("") }
    val notes = st.tasks.filter { it.trigger.type == TriggerType.NONE && it.day == null }
    val all = if (q.isBlank()) notes else st.tasks.filter { t ->
        val s = q.lowercase(); t.title.lowercase().contains(s) || t.items.any { it.text.lowercase().contains(s) } || t.note.lowercase().contains(s)
    }
    val open = all.filter { it.status != Status.DONE }.sortedByDescending { it.created }
    val closed = all.filter { it.status == Status.DONE }.sortedByDescending { it.doneAt }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = ListPad) {
        item {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 12.dp)) {
                Text("Заметки", style = MaterialTheme.typography.headlineMedium)
                Text("Списки и мысли без напоминания. Поиск ищет по всему, включая напоминания.", style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 10.dp))
                OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth(), placeholder = { Text("Поиск") }, singleLine = true,
                    leadingIcon = { Icon(Icons.Outlined.Search, null) }, shape = RoundedCornerShape(28.dp),
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
            }
        }
        if (open.isEmpty() && closed.isEmpty()) item { EmptyHint(if (q.isBlank()) "Пока пусто" else "Ничего не нашлось", "Нажмите «+» и надиктуйте мысль или список покупок.") }
        items(open, key = { it.id }) { t -> TaskRow(t, st, { onOpen(t) }) { toggle(t) } }
        if (closed.isNotEmpty()) {
            item { SectionTitle("Готово") }
            items(closed.take(30), key = { "c" + it.id }) { t -> TaskRow(t, st, { onOpen(t) }) { toggle(t) } }
        }
    }
}

