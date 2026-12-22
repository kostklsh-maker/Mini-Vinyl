package app.pomnyu.data

import org.json.JSONArray
import org.json.JSONObject

/* Ручная сериализация через org.json: без лишних плагинов сборки. */

private fun JSONObject.optLongOrNull(k: String): Long? = if (has(k) && !isNull(k)) getLong(k) else null
private fun JSONObject.optStrOrNull(k: String): String? = if (has(k) && !isNull(k)) getString(k) else null
private inline fun <T> JSONArray.map(f: (JSONObject) -> T): List<T> = (0 until length()).map { f(getJSONObject(it)) }
private fun <E : Enum<E>> enumOr(values: Array<E>, name: String?, def: E): E = values.firstOrNull { it.name == name } ?: def

fun Trigger.toJson(): JSONObject = JSONObject().apply {
    put("type", type.name); put("place", place); put("at", at); put("dwellSec", dwellSec)
    put("leadMin", leadMin); put("part", part); put("notBefore", notBefore); put("minAwayMin", minAwayMin)
}

fun triggerFrom(o: JSONObject?): Trigger = if (o == null) Trigger() else Trigger(
    type = enumOr(TriggerType.values(), o.optStrOrNull("type"), TriggerType.NONE),
    place = o.optStrOrNull("place"), at = o.optLongOrNull("at"), dwellSec = o.optInt("dwellSec", 60),
    leadMin = o.optInt("leadMin", 10), part = o.optStrOrNull("part"), notBefore = o.optLongOrNull("notBefore"), minAwayMin = o.optInt("minAwayMin", 0)
)

fun Task.toJson(): JSONObject = JSONObject().apply {
    put("id", id); put("title", title); put("note", note); put("raw", raw); put("important", important)
    put("items", JSONArray().apply { items.forEach { put(JSONObject().put("text", it.text).put("done", it.done)) } })
    put("trigger", trigger.toJson()); put("repeat", repeat.name); put("status", status.name)
    put("created", created); put("day", day); put("notifiedAt", notifiedAt); put("snoozeUntil", snoozeUntil); put("doneAt", doneAt)
}

fun taskFrom(o: JSONObject) = Task(
    id = o.getLong("id"), title = o.optString("title"), note = o.optString("note"), raw = o.optString("raw"),
    important = o.optBoolean("important"),
    items = o.optJSONArray("items")?.map { Item(it.optString("text"), it.optBoolean("done")) } ?: emptyList(),
    trigger = triggerFrom(o.optJSONObject("trigger")),
    repeat = enumOr(Repeat.values(), o.optStrOrNull("repeat"), Repeat.NONE),
    status = enumOr(Status.values(), o.optStrOrNull("status"), Status.ACTIVE),
    created = o.optLong("created"), day = o.optLongOrNull("day"), notifiedAt = o.optLongOrNull("notifiedAt"),
    snoozeUntil = o.optLongOrNull("snoozeUntil"), doneAt = o.optLongOrNull("doneAt")
)

fun Place.toJson(): JSONObject = JSONObject().apply {
    put("id", id); put("name", name); put("kind", kind.name); put("lat", lat); put("lon", lon); put("radius", radius)
    put("ssids", JSONArray(ssids))
}

fun placeFrom(o: JSONObject) = Place(
    id = o.getString("id"), name = o.optString("name"), kind = enumOr(PlaceKind.values(), o.optStrOrNull("kind"), PlaceKind.OTHER),
    lat = o.optDouble("lat"), lon = o.optDouble("lon"), radius = o.optInt("radius", 80),
    ssids = o.optJSONArray("ssids")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
)

fun Settings.toJson(): JSONObject = JSONObject().apply {
    put("tracking", tracking); put("quietFrom", quietFrom); put("quietTo", quietTo); put("sleepAfterNight", sleepAfterNight)
    put("cooldownMin", cooldownMin); put("dwellSec", dwellSec); put("bufferMin", bufferMin); put("weather", weather); put("onboarded", onboarded)
}

fun settingsFrom(o: JSONObject?): Settings = if (o == null) Settings() else Settings(
    tracking = o.optBoolean("tracking", true), quietFrom = o.optInt("quietFrom", 23 * 60), quietTo = o.optInt("quietTo", 7 * 60),
    sleepAfterNight = o.optBoolean("sleepAfterNight", true), cooldownMin = o.optInt("cooldownMin", 10),
    dwellSec = o.optInt("dwellSec", 60), bufferMin = o.optInt("bufferMin", 5), weather = o.optBoolean("weather", true),
    onboarded = o.optBoolean("onboarded", false)
)

fun AppState.toJson(): JSONObject = JSONObject().apply {
    put("v", 1)
    put("tasks", JSONArray().apply { tasks.forEach { put(it.toJson()) } })
    put("places", JSONArray().apply { places.forEach { put(it.toJson()) } })
    put("visits", JSONArray().apply { visits.forEach { put(JSONObject().put("p", it.place).put("s", it.start).put("e", it.end)) } })
    put("log", JSONArray().apply { log.forEach { put(JSONObject().put("t", it.t).put("k", it.kind).put("x", it.text)) } })
    put("settings", settings.toJson())
    put("travel", JSONObject().apply { travel.forEach { (k, v) -> put(k, JSONArray(v)) } })
    put("nextId", nextId)
}

fun stateFrom(o: JSONObject): AppState = AppState(
    tasks = o.optJSONArray("tasks")?.map(::taskFrom) ?: emptyList(),
    places = o.optJSONArray("places")?.map(::placeFrom) ?: emptyList(),
    visits = o.optJSONArray("visits")?.map { Visit(it.getString("p"), it.getLong("s"), it.getLong("e")) } ?: emptyList(),
    log = o.optJSONArray("log")?.map { LogEntry(it.getLong("t"), it.optString("k"), it.optString("x")) } ?: emptyList(),
    settings = settingsFrom(o.optJSONObject("settings")),
    travel = o.optJSONObject("travel")?.let { t ->
        t.keys().asSequence().associateWith { k -> t.getJSONArray(k).let { a -> (0 until a.length()).map { a.getInt(it) } } }
    } ?: emptyMap(),
    nextId = o.optLong("nextId", 1)
)
