package app.pomnyu.ui

import android.annotation.SuppressLint
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.outlined.AddLocationAlt
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Park
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.ShoppingCart
import androidx.compose.material.icons.outlined.Wifi
import androidx.compose.material.icons.outlined.Work
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.pomnyu.data.AppState
import app.pomnyu.data.Place
import app.pomnyu.data.PlaceKind
import app.pomnyu.data.Repo
import app.pomnyu.logic.Engine
import app.pomnyu.logic.Fmt
import app.pomnyu.logic.Geo
import app.pomnyu.logic.Routine
import app.pomnyu.logic.Travel
import app.pomnyu.sense.TrackerService
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import com.google.android.gms.tasks.CancellationTokenSource
import kotlin.math.roundToInt

fun kindIcon(k: PlaceKind): ImageVector = when (k) {
    PlaceKind.HOME -> Icons.Outlined.Home; PlaceKind.WORK -> Icons.Outlined.Work; PlaceKind.WALK -> Icons.Outlined.Park
    PlaceKind.SHOP -> Icons.Outlined.ShoppingCart; PlaceKind.OTHER -> Icons.Outlined.Place
}

/** Запомнить место там, где вы сейчас: свежая точка GPS + (по желанию) текущая сеть Wi-Fi. */
@SuppressLint("MissingPermission")
fun addPlaceHere(ctx: Context, name: String, kind: PlaceKind, radius: Int, bindWifi: Boolean, replaceId: String? = null) {
    if (!Perms.fine(ctx)) { Toast.makeText(ctx, "Сначала разрешите доступ к местоположению", Toast.LENGTH_LONG).show(); return }
    val save = { lat: Double, lon: Double, acc: Float ->
        val old = replaceId?.let { id -> Repo.s.places.firstOrNull { it.id == id } }
        val ssid = Engine.sig.ssid
        val p = Place(
            id = old?.id ?: ("p" + System.currentTimeMillis().toString(36)), name = name.ifBlank { kind.label }, kind = kind, lat = lat, lon = lon,
            radius = maxOf(radius, minOf(150, acc.roundToInt())),
            ssids = ((old?.ssids ?: emptyList()) + listOfNotNull(ssid.takeIf { bindWifi })).distinct()
        )
        Repo.upsertPlace(p)
        Repo.log("place", "Место «${p.name}» сохранено (точность ±${acc.roundToInt()} м" + (if (bindWifi && ssid != null) ", Wi-Fi «$ssid»" else "") + ")")
        Toast.makeText(ctx, "«${p.name}» запомнено" + (if (bindWifi && ssid != null) " вместе с Wi-Fi «$ssid»" else ""), Toast.LENGTH_SHORT).show()
        TrackerService.start(ctx); TrackerService.poke(ctx)
    }
    val s = Engine.sig
    if (s.lat != null && System.currentTimeMillis() - s.fixAt < 60_000 && (s.acc ?: 999f) <= 40f) { save(s.lat, s.lon!!, s.acc ?: 30f); return }
    Toast.makeText(ctx, "Определяю точное место…", Toast.LENGTH_SHORT).show()
    val cts = CancellationTokenSource()
    LocationServices.getFusedLocationProviderClient(ctx).getCurrentLocation(Priority.PRIORITY_HIGH_ACCURACY, cts.token)
        .addOnSuccessListener { l -> if (l != null) save(l.latitude, l.longitude, l.accuracy) else Toast.makeText(ctx, "Не удалось определить место. Выйдите к окну и попробуйте ещё раз", Toast.LENGTH_LONG).show() }
        .addOnFailureListener { Toast.makeText(ctx, "GPS недоступен: включите геолокацию", Toast.LENGTH_LONG).show() }
}

/** Координаты из текста: «32.08, 34.81» или ссылка Google Maps (…@32.08,34.81… или ?q=32.08,34.81). */
fun parseCoords(s: String): Pair<Double, Double>? {
    val re = Regex("(-?\\d{1,2}\\.\\d{3,})\\s*,\\s*(-?\\d{1,3}\\.\\d{3,})")
    val m = Regex("!3d(-?\\d+\\.\\d+)!4d(-?\\d+\\.\\d+)").find(s) ?: re.find(s) ?: return null
    return m.groupValues[1].toDouble() to m.groupValues[2].toDouble()
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlacesScreen(st: AppState, live: Engine.Live) {
    val ctx = LocalContext.current
    var dialog by remember { mutableStateOf<Place?>(null) }
    var adding by remember { mutableStateOf(false) }
    var showLog by rememberSaveable { mutableStateOf(false) }
    val now = live.updated.takeIf { it > 0 } ?: System.currentTimeMillis()

    LazyColumn(Modifier.fillMaxSize(), contentPadding = ListPad) {
        item {
            Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 20.dp, end = 20.dp, top = 12.dp)) {
                Text("Места", style = MaterialTheme.typography.headlineMedium)
                Text("Я узнаю место по GPS, сети Wi-Fi и движению. Чем больше сигналов совпадает — тем увереннее.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
        item {
            AppCard(Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.padding(18.dp)) {
                    Text("Сейчас", style = MaterialTheme.typography.titleMedium)
                    val s = live.sig
                    KeyValue("Где", live.here ?: if (TrackerService.running) "вне известных мест" else "служба не запущена")
                    KeyValue("GPS", if (s.lat == null) "ещё нет данных" else "±${(s.acc ?: 0f).roundToInt()} м, ${Fmt.ago(s.fixAt, now)}")
                    KeyValue("Wi-Fi", s.ssid?.let { "«$it»" } ?: "не подключено")
                    KeyValue("Движение", Engine.ACT[s.activity] ?: s.activity)
                    KeyValue("Погода", when (live.rain) { true -> "дождь"; false -> "без дождя"; null -> "неизвестно" })
                    if (s.lat != null) st.places.minByOrNull { Geo.dist(s.lat, s.lon!!, it.lat, it.lon) }?.let { p ->
                        val d = Geo.dist(s.lat, s.lon!!, p.lat, p.lon)
                        KeyValue("Ближайшее", "${p.name}, " + if (d < 1000) "${d.roundToInt()} м" else "%.1f км".format(d / 1000))
                    }
                }
            }
        }
        item {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { adding = true }) { Icon(Icons.Outlined.AddLocationAlt, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Добавить место") }
            }
        }
        if (st.places.isEmpty()) item { EmptyHint("Мест пока нет", "Начните с дома: нажмите «Добавить место», когда будете дома. Потом — работа, парк, магазин.") }
        items(st.places, key = { it.id }) { p ->
            val ps = live.places[p.id]
            val state = when (ps?.first) {
                Engine.PState.HERE -> "вы здесь"; Engine.PState.ARRIVING -> "похоже, подходите"; Engine.PState.LEAVING -> "уходите?"; else -> null
            }
            AppCard(onClick = { dialog = p }) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(kindIcon(p.kind), null, tint = if (state != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(p.name, style = MaterialTheme.typography.titleMedium)
                        Text(listOfNotNull(p.kind.label, "радиус ${p.radius} м", p.ssids.takeIf { it.isNotEmpty() }?.let { "Wi-Fi: " + it.joinToString() }).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    if (state != null) Pill(state + if (ps!!.second > 0) " · ${(ps.second * 100).roundToInt()}%" else "",
                        color = MaterialTheme.colorScheme.primaryContainer, onColor = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
        }
        item { RoutineSection(st) }
        item {
            SectionTitle("Журнал решений") { TextButton(onClick = { showLog = !showLog }) { Text(if (showLog) "Скрыть" else "Показать") } }
        }
        if (showLog) items(st.log.take(80), key = { "${it.t}${it.text.hashCode()}" }) { e ->
            Row(Modifier.padding(horizontal = 20.dp, vertical = 3.dp)) {
                Text(Fmt.time(e.t), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(48.dp))
                Text(e.text, style = MaterialTheme.typography.bodySmall,
                    fontWeight = if (e.kind == "notify") FontWeight.SemiBold else FontWeight.Normal,
                    color = if (e.kind == "notify") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
    if (adding) PlaceDialog(null, st, onDismiss = { adding = false })
    dialog?.let { PlaceDialog(it, st, onDismiss = { dialog = null }) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun RoutineSection(st: AppState) {
    val shifts = remember(st.visits, st.places) { Routine.shifts(st.visits, st.places) }
    val slots = remember(st.visits, st.places, shifts) { Routine.learn(Routine.walks(st.visits, st.places, shifts)) }
    SectionTitle("Ваш распорядок")
    AppCard {
        Column(Modifier.padding(18.dp)) {
            if (st.visits.size < 5) {
                Text("Учусь. Через несколько дней здесь появятся ваши смены, обычное время прогулок и время в пути между местами — " +
                    "по ним работает «перед прогулкой» и «пора выходить».", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Посещений записано: ${st.visits.size}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                return@Column
            }
            KeyValue("Посещений", st.visits.size.toString())
            if (shifts.isNotEmpty()) KeyValue("Смен найдено", "${shifts.size}, ночных ${shifts.count { it.kind == "night" }}")
            for (type in Routine.TYPES.keys) {
                val ss = slots.filter { it.type == type }
                if (ss.isEmpty()) continue
                Text(Routine.TYPES[type]!!, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    ss.forEach { s ->
                        Pill((if (s.kind == "short") "быстрый выгул " else "прогулка ") + "~" + s.hm + " ±" + s.spread + " · ${s.count} раз" + (if (s.count % 10 in 2..4 && s.count % 100 !in 12..14) "а" else ""),
                            color = if (s.kind == "short") MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.secondaryContainer,
                            onColor = if (s.kind == "short") MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }
            val tr = st.travel.entries.filter { it.value.size >= 2 }
            if (tr.isNotEmpty()) {
                Text("Время в пути", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 10.dp, bottom = 4.dp))
                tr.forEach { (k, _) ->
                    val (a, b) = k.split(">")
                    val m = Travel.learned(st, a, b) ?: return@forEach
                    KeyValue("${st.places.firstOrNull { it.id == a }?.name ?: "?"} → ${st.places.firstOrNull { it.id == b }?.name ?: "?"}", "~${Travel.fmt(m)}")
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlaceDialog(p: Place?, st: AppState, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    var name by remember { mutableStateOf(p?.name ?: (if (st.places.none { it.kind == PlaceKind.HOME }) "Дом" else "")) }
    var kind by remember { mutableStateOf(p?.kind ?: (if (st.places.none { it.kind == PlaceKind.HOME }) PlaceKind.HOME else PlaceKind.OTHER)) }
    var radius by remember { mutableStateOf((p?.radius ?: 80).toFloat()) }
    var wifi by remember { mutableStateOf(p == null && Engine.sig.ssid != null) }
    var ssids by remember { mutableStateOf(p?.ssids ?: emptyList()) }
    var link by remember { mutableStateOf("") }
    val coords = parseCoords(link)
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(if (p == null) "Новое место" else p.name) },
        text = {
            Column {
                OutlinedTextField(name, { name = it }, Modifier.fillMaxWidth(), label = { Text("Название") }, singleLine = true)
                FlowRow(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PlaceKind.entries.forEach { k ->
                        FilterChip(selected = kind == k, onClick = { kind = k; if (name.isBlank() || PlaceKind.entries.any { it.label == name }) name = k.label },
                            label = { Text(k.label) }, leadingIcon = { Icon(kindIcon(k), null, Modifier.size(16.dp)) })
                    }
                }
                Text("Радиус: ${radius.roundToInt()} м", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                Slider(radius, { radius = it }, valueRange = 40f..400f, steps = 17)
                if (p != null) {
                    ssids.forEach { s ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Outlined.Wifi, null, Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                            Text(s, Modifier.weight(1f)); IconButton(onClick = { ssids = ssids - s }) { Icon(Icons.Outlined.Close, "Отвязать сеть") }
                        }
                    }
                    Engine.sig.ssid?.takeIf { it !in ssids }?.let { cur ->
                        TextButton(onClick = { ssids = ssids + cur }) { Text("Привязать текущую сеть «$cur»") }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(wifi, { wifi = it }, enabled = Engine.sig.ssid != null)
                        Text(Engine.sig.ssid?.let { "Привязать сеть «$it»" } ?: "Wi-Fi не подключён", style = MaterialTheme.typography.bodyMedium)
                    }
                    OutlinedTextField(link, { link = it }, Modifier.fillMaxWidth().padding(top = 6.dp), singleLine = true,
                        label = { Text("…или ссылка / координаты") }, leadingIcon = { Icon(Icons.Outlined.Link, null) },
                        supportingText = { Text(if (link.isBlank()) "Если вы сейчас не там: вставьте ссылку Google Maps или «32.08, 34.81»" else if (coords != null) "Найдено: %.5f, %.5f".format(coords.first, coords.second) else "Не нашёл координат в ссылке") })
                }
            }
        },
        confirmButton = {
            Button(onClick = {
                when {
                    p != null -> Repo.upsertPlace(p.copy(name = name.ifBlank { kind.label }, kind = kind, radius = radius.roundToInt(), ssids = ssids))
                    coords != null -> Repo.upsertPlace(Place("p" + System.currentTimeMillis().toString(36), name.ifBlank { kind.label }, kind, coords.first, coords.second, radius.roundToInt()))
                    else -> addPlaceHere(ctx, name, kind, radius.roundToInt(), wifi)
                }
                Engine.invalidate(); onDismiss()
            }) { Text(if (p == null && coords == null) "Я здесь — сохранить" else "Сохранить") }
        },
        dismissButton = {
            Row {
                if (p != null) {
                    TextButton(onClick = { Repo.deletePlace(p.id); onDismiss() }) { Text("Удалить", color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { addPlaceHere(ctx, name, kind, radius.roundToInt(), false, replaceId = p.id); onDismiss() }) { Text("Перенести сюда") }
                } else TextButton(onClick = onDismiss) { Text("Отмена") }
            }
        })
}

