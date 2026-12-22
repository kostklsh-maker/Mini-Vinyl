package app.pomnyu.data

/*
 * Модель данных «Помню». Всё хранится на телефоне в одном JSON-файле (см. Repo).
 */

enum class TriggerType { NONE, TIME, ARRIVE, LEAVE, ROUTINE, ROUTE }

enum class Repeat(val label: String) {
    NONE("Без повтора"), EVERY_TIME("Каждый раз"), DAILY("Каждый день"), WEEKDAYS("По будням"), WEEKLY("Каждую неделю")
}

enum class Status { ACTIVE, NOTIFIED, DONE, IDLE }

enum class PlaceKind(val label: String) {
    HOME("Дом"), WORK("Работа"), WALK("Прогулка"), SHOP("Магазин"), OTHER("Другое")
}

data class Item(val text: String, val done: Boolean = false)

/**
 * Когда напоминать.
 * place — id места или «kind:HOME», если место такого вида ещё не добавлено (найдётся позже).
 * at — время для TIME и срок прибытия для ROUTE.
 */
data class Trigger(
    val type: TriggerType = TriggerType.NONE,
    val place: String? = null,
    val at: Long? = null,
    val dwellSec: Int = 60,
    val leadMin: Int = 10,
    val part: String? = null,          // morning / day / evening для «перед прогулкой»
    val notBefore: Long? = null,
    val minAwayMin: Int = 0            // «приду домой» — только если отсутствовал не меньше N минут
)

data class Task(
    val id: Long,
    val title: String,
    val items: List<Item> = emptyList(),
    val note: String = "",
    val trigger: Trigger = Trigger(),
    val repeat: Repeat = Repeat.NONE,
    val status: Status = Status.ACTIVE,
    val created: Long = System.currentTimeMillis(),
    val day: Long? = null,             // день в ежедневнике (epochDay), если нет точного времени
    val notifiedAt: Long? = null,
    val snoozeUntil: Long? = null,
    val doneAt: Long? = null,
    val raw: String = "",
    val important: Boolean = false
)

data class Place(
    val id: String,
    val name: String,
    val kind: PlaceKind,
    val lat: Double,
    val lon: Double,
    val radius: Int = 80,
    val ssids: List<String> = emptyList()
)

/** Пребывание в месте: из них приложение учит распорядок, смены и время в пути. */
data class Visit(val place: String, val start: Long, val end: Long)

data class LogEntry(val t: Long, val kind: String, val text: String)

data class Settings(
    val tracking: Boolean = true,
    val quietFrom: Int = 23 * 60,      // минуты от полуночи
    val quietTo: Int = 7 * 60,
    val sleepAfterNight: Boolean = true,
    val cooldownMin: Int = 10,
    val dwellSec: Int = 60,
    val bufferMin: Int = 5,
    val weather: Boolean = true,
    val onboarded: Boolean = false
)

data class AppState(
    val tasks: List<Task> = emptyList(),
    val places: List<Place> = emptyList(),
    val visits: List<Visit> = emptyList(),
    val log: List<LogEntry> = emptyList(),
    val settings: Settings = Settings(),
    val travel: Map<String, List<Int>> = emptyMap(),   // «откуда>куда» → минуты в пути
    val nextId: Long = 1
)
