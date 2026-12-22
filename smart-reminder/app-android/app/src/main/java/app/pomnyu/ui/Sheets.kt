package app.pomnyu.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import app.pomnyu.data.AppState
import app.pomnyu.data.Item
import app.pomnyu.data.PlaceKind
import app.pomnyu.data.Repeat
import app.pomnyu.data.Repo
import app.pomnyu.data.Status
import app.pomnyu.data.Task
import app.pomnyu.data.Trigger
import app.pomnyu.data.TriggerType
import app.pomnyu.logic.Fmt
import app.pomnyu.logic.Parser
import app.pomnyu.notify.Alarms
import app.pomnyu.sense.TrackerService
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset

private val zone get() = ZoneId.systemDefault()

fun saveTask(ctx: android.content.Context, t: Task) {
    Repo.upsertTask(t)
    Alarms.schedule(ctx, t)
    TrackerService.poke(ctx)
}

/** Варианты места для выбора: свои места + виды мест, которые ещё не добавлены. */
fun placeOptions(st: AppState): List<Pair<String, String>> {
    val own = st.places.map { it.id to it.name }
    val kinds = listOf(PlaceKind.HOME, PlaceKind.WORK, PlaceKind.SHOP).filter { k -> st.places.none { it.kind == k } }.map { "kind:${it.name}" to it.label + " (ещё не добавлено)" }
    return own + kinds
}

// ====================== Быстрое добавление ======================

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun QuickAddSheet(st: AppState, presetDay: LocalDate?, presetText: String?, noteMode: Boolean, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var text by remember { mutableStateOf(presetText ?: "") }
    var override by remember { mutableStateOf(if (noteMode) "none" else "auto") }
    var pickTime by remember { mutableStateOf(false) }
    var manualAt by remember { mutableStateOf<Long?>(null) }
    val focus = remember { FocusRequester() }
    val voice = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!said.isNullOrBlank()) text = if (text.isBlank()) said.replaceFirstChar { it.uppercase() } else "$text, $said"
    }
    fun listen() = try {
        voice.launch(Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "ru-RU")
            .putExtra(RecognizerIntent.EXTRA_PROMPT, "Что напомнить?"))
    } catch (e: ActivityNotFoundException) { Toast.makeText(ctx, "Голосовой ввод недоступен на этом телефоне", Toast.LENGTH_LONG).show() }

    LaunchedEffect(Unit) { if (presetText == "voice") { text = ""; listen() } else runCatching { focus.requestFocus() } }

    val now = System.currentTimeMillis()
    val parsed = remember(text, st.places) { Parser.parse(text, now, st.places) }
    val trigger: Trigger = when (override) {
        "home" -> Trigger(TriggerType.ARRIVE, place = st.places.firstOrNull { it.kind == PlaceKind.HOME }?.id ?: "kind:HOME")
        "leave" -> Trigger(TriggerType.LEAVE, place = st.places.firstOrNull { it.kind == PlaceKind.HOME }?.id ?: "kind:HOME")
        "time" -> Trigger(TriggerType.TIME, at = manualAt ?: parsed.trigger.at)
        "none" -> Trigger()
        else -> parsed.trigger
    }
    val day = presetDay?.toEpochDay() ?: parsed.day ?: manualAt?.let { Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toEpochDay() }
    val draft = Task(id = 0, title = parsed.title, items = parsed.items, trigger = trigger, repeat = parsed.repeat,
        day = if (trigger.type == TriggerType.NONE && noteMode && presetDay == null) null else day, raw = text, important = parsed.important)
    val missingPlace = trigger.place?.startsWith("kind:") == true && Repo.resolvePlace(trigger.place, st) == null

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).imePadding().navigationBarsPadding().verticalScroll(rememberScrollState())) {
            Text(if (noteMode) "Новая заметка" else "Что напомнить?", style = MaterialTheme.typography.headlineSmall)
            Text(presetDay?.let { "На " + Fmt.dayName(it) } ?: "Скажите или напишите как человеку — я пойму, когда и где.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it },
                    modifier = Modifier.weight(1f).focusRequester(focus),
                    placeholder = { Text("Например: когда приду домой, собраться…") },
                    minLines = 2, maxLines = 6,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Default)
                )
                Spacer(Modifier.width(10.dp))
                FilledIconButton(onClick = { listen() }, modifier = Modifier.size(56.dp), shape = CircleShape) {
                    Icon(Icons.Outlined.Mic, "Надиктовать")
                }
            }

            if (text.isBlank()) {
                Text("Примеры", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
                val ex = if (noteMode) listOf("Идеи для песни", "Купить: корм, пакетики, батарейки", "Фильмы посмотреть")
                else listOf("Быть на работе к 22:30", "Когда приду домой, полить цветы", "Перед выходом взять зонт",
                    "Перед вечерней прогулкой дать собаке таблетку", "Завтра в 10:30 позвонить ветеринару", "Каждый день в 9 утра витамины")
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    ex.forEach { Pill(it, onClick = { text = it }) }
                }
            } else {
                HorizontalDivider(Modifier.padding(vertical = 14.dp))
                Text("Я понял так", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(triggerIcon(draft), null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(10.dp))
                    Column {
                        Text(draft.title, style = MaterialTheme.typography.titleMedium)
                        Text(Fmt.trigger(draft, st), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    }
                }
                if (draft.items.isNotEmpty()) FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    draft.items.forEach { Pill(it.text, color = MaterialTheme.colorScheme.surfaceContainerHigh, onColor = MaterialTheme.colorScheme.onSurface) }
                }
                if (missingPlace) Text("Место «${Fmt.placeName(trigger.place, st)}» ещё не добавлено — добавьте его на вкладке «Места», когда будете там. До этого напоминание подождёт.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary, modifier = Modifier.padding(top = 10.dp))
                if (trigger.type == TriggerType.ROUTE) Text("Секретарь посчитает дорогу от того места, где вы будете, и напомнит выйти вовремя. Пришли куда-то, а пора уже дальше — напомнит сразу.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 10.dp))

                Row(Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf("auto" to "Как понял", "home" to "Когда приду домой", "leave" to "При выходе", "time" to "Ко времени…", "none" to "Без напоминания").forEach { (k, l) ->
                        FilterChip(selected = override == k, onClick = { override = k; if (k == "time") pickTime = true }, label = { Text(l) })
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 16.dp), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = onDismiss) { Text("Отмена") }
                Spacer(Modifier.width(8.dp))
                Button(enabled = text.isNotBlank(), onClick = {
                    saveTask(ctx, draft.copy(id = Repo.newId(), created = System.currentTimeMillis()))
                    Toast.makeText(ctx, if (trigger.type == TriggerType.NONE) "Сохранено" else "Напомню: " + Fmt.trigger(draft, st).replaceFirstChar { it.lowercase() }, Toast.LENGTH_SHORT).show()
                    onDismiss()
                }) { Text("Сохранить") }
            }
        }
    }
    if (pickTime) DateTimeDialog(manualAt ?: parsed.trigger.at ?: (now + 3600_000), presetDay, onDismiss = { pickTime = false }) { manualAt = it; pickTime = false }
}

// ====================== Выбор даты и времени ======================

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateTimeDialog(initial: Long, presetDay: LocalDate? = null, onDismiss: () -> Unit, onPick: (Long) -> Unit) {
    val init = Instant.ofEpochMilli(initial).atZone(zone)
    var date by remember { mutableStateOf(presetDay ?: init.toLocalDate()) }
    var stage by remember { mutableStateOf(0) }
    if (stage == 0) {
        val ds = rememberDatePickerState(initialSelectedDateMillis = date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(onDismissRequest = onDismiss,
            confirmButton = { TextButton(onClick = {
                ds.selectedDateMillis?.let { date = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate() }; stage = 1
            }) { Text("Дальше") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }) { DatePicker(state = ds) }
    } else {
        val ts = rememberTimePickerState(init.hour, init.minute, is24Hour = true)
        AlertDialog(onDismissRequest = onDismiss, title = { Text(Fmt.dayName(date).replaceFirstChar { it.uppercase() }) },
            text = { TimePicker(state = ts) },
            confirmButton = { TextButton(onClick = { onPick(date.atTime(LocalTime.of(ts.hour, ts.minute)).atZone(zone).toInstant().toEpochMilli()) }) { Text("Готово") } },
            dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } })
    }
}

// ====================== Карточка задачи ======================

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun TaskSheet(task: Task, st: AppState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var d by remember(task.id) { mutableStateOf(task) }
    var newItem by remember { mutableStateOf("") }
    var pick by remember { mutableStateOf(false) }
    var pickDay by remember { mutableStateOf(false) }

    fun commit() { saveTask(ctx, d.copy(status = if (d.status == Status.NOTIFIED && d.trigger != task.trigger) Status.ACTIVE else d.status)) }

    ModalBottomSheet(onDismissRequest = { commit(); onDismiss() }, sheetState = sheet) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).imePadding().navigationBarsPadding().verticalScroll(rememberScrollState())) {
            OutlinedTextField(d.title, { d = d.copy(title = it) }, Modifier.fillMaxWidth(), label = { Text("Что") },
                textStyle = MaterialTheme.typography.titleMedium, keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))

            // список
            Text("Список", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp))
            d.items.forEachIndexed { i, it ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(it.done, { v -> d = d.copy(items = d.items.toMutableList().also { l -> l[i] = it.copy(done = v) }) })
                    Text(it.text, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    IconButton(onClick = { d = d.copy(items = d.items.filterIndexed { j, _ -> j != i }) }) { Icon(Icons.Outlined.Close, "Убрать пункт") }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(newItem, { newItem = it }, Modifier.weight(1f), placeholder = { Text("Добавить пункт") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (newItem.isNotBlank()) { d = d.copy(items = d.items + Item(newItem.trim())); newItem = "" } }))
                IconButton(onClick = { if (newItem.isNotBlank()) { d = d.copy(items = d.items + Item(newItem.trim())); newItem = "" } }) { Icon(Icons.Outlined.Add, "Добавить") }
            }

            // когда
            Text("Когда напомнить", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 18.dp, bottom = 6.dp))
            val types = listOf(TriggerType.ARRIVE to "Приду", TriggerType.LEAVE to "Уйду", TriggerType.ROUTE to "Пора выходить",
                TriggerType.TIME to "Время", TriggerType.ROUTINE to "Перед прогулкой", TriggerType.NONE to "Без напоминания")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                types.forEach { (ty, l) ->
                    FilterChip(selected = d.trigger.type == ty, onClick = {
                        val home = st.places.firstOrNull { it.kind == PlaceKind.HOME }?.id ?: "kind:HOME"
                        d = d.copy(trigger = when (ty) {
                            TriggerType.ARRIVE, TriggerType.LEAVE -> Trigger(ty, place = d.trigger.place ?: home)
                            TriggerType.ROUTE -> Trigger(ty, place = d.trigger.place ?: st.places.firstOrNull { it.kind == PlaceKind.WORK }?.id ?: "kind:WORK",
                                at = d.trigger.at ?: (System.currentTimeMillis() + 3 * 3600_000))
                            TriggerType.TIME -> Trigger(ty, at = d.trigger.at ?: (System.currentTimeMillis() + 3600_000))
                            TriggerType.ROUTINE -> Trigger(ty, place = "kind:HOME", leadMin = 10)
                            TriggerType.NONE -> Trigger()
                        })
                        if (ty == TriggerType.TIME || ty == TriggerType.ROUTE) pick = true
                    }, label = { Text(l) })
                }
            }
            val tr = d.trigger
            if (tr.type in setOf(TriggerType.ARRIVE, TriggerType.LEAVE, TriggerType.ROUTE)) {
                PlacePicker(st, tr.place) { d = d.copy(trigger = tr.copy(place = it)) }
            }
            if (tr.type == TriggerType.TIME || tr.type == TriggerType.ROUTE) {
                OutlinedButton(onClick = { pick = true }, modifier = Modifier.padding(top = 8.dp)) {
                    Text((if (tr.type == TriggerType.ROUTE) "Быть к: " else "") + Fmt.whenText(tr.at ?: System.currentTimeMillis()))
                }
            }
            if (tr.type == TriggerType.ARRIVE) {
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Только если меня не было 20+ минут", Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    Switch(tr.minAwayMin > 0, { d = d.copy(trigger = tr.copy(minAwayMin = if (it) 20 else 0)) })
                }
            }
            if (tr.type == TriggerType.ROUTINE) {
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(null to "Любая", "morning" to "Утренняя", "day" to "Дневная", "evening" to "Вечерняя").forEach { (k, l) ->
                        FilterChip(selected = tr.part == k, onClick = { d = d.copy(trigger = tr.copy(part = k)) }, label = { Text(l) })
                    }
                }
            }
            if (tr.type == TriggerType.NONE) {
                OutlinedButton(onClick = { pickDay = true }, modifier = Modifier.padding(top = 8.dp)) {
                    Text(d.day?.let { "В ежедневнике: " + Fmt.dayName(LocalDate.ofEpochDay(it)) } ?: "Положить на день…")
                }
            }
            // повтор
            if (tr.type != TriggerType.NONE) {
                Text("Повтор", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 16.dp, bottom = 6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Repeat.entries.filter { it != Repeat.EVERY_TIME || tr.type == TriggerType.ARRIVE || tr.type == TriggerType.LEAVE }.forEach { r ->
                        FilterChip(selected = d.repeat == r, onClick = { d = d.copy(repeat = r) }, label = { Text(r.label) })
                    }
                }
            }
            OutlinedTextField(d.note, { d = d.copy(note = it) }, Modifier.fillMaxWidth().padding(top = 16.dp), label = { Text("Заметка") }, minLines = 2,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))

            Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = { Repo.deleteTask(d.id); onDismiss() }) { Icon(Icons.Outlined.Delete, "Удалить", tint = MaterialTheme.colorScheme.error) }
                Spacer(Modifier.weight(1f))
                OutlinedButton(onClick = {
                    d = if (d.status == Status.DONE) d.copy(status = Status.ACTIVE, doneAt = null) else d.copy(status = Status.DONE, doneAt = System.currentTimeMillis())
                    commit(); onDismiss()
                }) { Text(if (d.status == Status.DONE) "Вернуть" else "Выполнено") }
                Spacer(Modifier.width(8.dp))
                Button(onClick = { commit(); onDismiss() }) { Text("Сохранить") }
            }
            Spacer(Modifier.height(8.dp))
        }
    }
    if (pick) DateTimeDialog(d.trigger.at ?: (System.currentTimeMillis() + 3600_000), onDismiss = { pick = false }) {
        d = d.copy(trigger = d.trigger.copy(at = it), day = Instant.ofEpochMilli(it).atZone(zone).toLocalDate().toEpochDay(),
            status = if (d.status == Status.NOTIFIED) Status.ACTIVE else d.status); pick = false
    }
    if (pickDay) {
        val ds = rememberDatePickerState(initialSelectedDateMillis = (d.day?.let { LocalDate.ofEpochDay(it) } ?: LocalDate.now()).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli())
        DatePickerDialog(onDismissRequest = { pickDay = false },
            confirmButton = { TextButton(onClick = { d = d.copy(day = ds.selectedDateMillis?.let { Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay() }); pickDay = false }) { Text("Готово") } },
            dismissButton = { TextButton(onClick = { d = d.copy(day = null); pickDay = false }) { Text("Без дня") } }) { DatePicker(state = ds) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlacePicker(st: AppState, value: String?, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val opts = placeOptions(st)
    ExposedDropdownMenuBox(expanded = open, onExpandedChange = { open = it }, modifier = Modifier.padding(top = 10.dp)) {
        OutlinedTextField(
            value = Fmt.placeName(value, st), onValueChange = {}, readOnly = true, label = { Text("Место") },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(open) },
            modifier = Modifier.fillMaxWidth().menuAnchor(MenuAnchorType.PrimaryNotEditable)
        )
        ExposedDropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            opts.forEach { (id, name) -> DropdownMenuItem(text = { Text(name) }, onClick = { onPick(id); open = false }) }
        }
    }
}
