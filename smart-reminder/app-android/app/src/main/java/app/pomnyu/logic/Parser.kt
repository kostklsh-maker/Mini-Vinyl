package app.pomnyu.logic

import app.pomnyu.data.Item
import app.pomnyu.data.Place
import app.pomnyu.data.PlaceKind
import app.pomnyu.data.Repeat
import app.pomnyu.data.Trigger
import app.pomnyu.data.TriggerType
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Разбор фразы на русском: что сделать, когда и где.
 * «Когда приду домой, собраться перед выходом: пакетики, питьё…» → приход домой + список.
 * «Быть на работе к 22:30» → «пора выходить» с расчётом дороги.
 * «Завтра в 10:30 позвонить ветеринару», «каждый день в 8 выпить таблетку», «в пятницу продлить страховку».
 */
object Parser {

    data class Parsed(
        val title: String,
        val items: List<Item>,
        val trigger: Trigger,
        val repeat: Repeat,
        val day: Long?,
        val important: Boolean
    )

    // В регулярных выражениях Java \b не работает с кириллицей — границы слова задаём сами
    private const val B = "(?<![а-яa-z0-9])"
    private const val E = "(?![а-яa-z0-9])"
    private const val ARRIVE = "(?:приду|вернусь|приеду|доберусь|окажусь|буду|зайду|подойду|появлюсь|подъеду|прибуду)"
    private val ARRIVE_CLAUSE = Regex("(?:когда|как)\\s+$ARRIVE(?!\\s+(?:уходить|выходить|выезжать))")
    private val LEAVE_RE = Regex("(?:выйду|уйду|буду\\s+выходить|буду\\s+уходить|уходя|перед\\s+выходом|выходя|на\\s+выходе|когда\\s+пойду)")
    private val ROUTINE_RE = Regex("перед\\s+(?:вечерней\\s+|утренней\\s+|дневной\\s+)?прогулк")
    private val ROUTE_VERB = Regex("$B(?:быть|успеть|приехать|прийти|доехать|добраться|выезжать|выходить\\s+на\\s+смену)$E")
    private val ROUTE_DEST = Regex("на\\s+работу|на\\s+смену|$B(?:смена|смену)$E|${B}домой$E|в\\s+офис$E")
    private val IMPORTANT = Regex("${B}(?:важно|срочно|обязательно)$E|!{2,}")

    private val MONTHS = listOf("январ", "феврал", "март", "апрел", "ма[йя]", "июн", "июл", "август", "сентябр", "октябр", "ноябр", "декабр")
    private val WEEKDAYS = listOf(
        Regex("понедельник") to 1, Regex("вторник") to 2, Regex("сред[уаы]") to 3, Regex("четверг") to 4,
        Regex("пятниц") to 5, Regex("суббот") to 6, Regex("воскресень") to 7
    )

    private val LIST_VERB = Regex(
        "(?:напомни(?:ть)?\\s+)?(?:мне\\s+)?(?:не\\s+забыть\\s+|нужно\\s+|надо\\s+)?" +
            "(собрать(?:ся)?|взять|захватить|купить|положить|сложить|забрать|отнести|отдать|сделать|позвонить|оплатить|продлить|дать|проверить|полить|выключить|записать|заказать|вернуть)(?![а-я])"
    )

    private fun cap(s: String) = s.replaceFirstChar { it.uppercase() }

    private fun cleanItem(s: String) = s
        .replace(Regex("^(?:и|а|ещё|еще|также|плюс|потом)\\s+", RegexOption.IGNORE_CASE), "")
        .replace(Regex("[.!?]+$"), "")
        .replace(Regex("\\s+"), " ")
        .trim()

    /** Место из фразы: сначала свои места по названию, потом виды (дом, работа, магазин). */
    fun findPlace(t: String, places: List<Place>): String? {
        for (p in places) {
            val n = p.name.lowercase().replace('ё', 'е').trim()
            if (n.length < 3) continue
            val stem = if (n.length > 5) n.substring(0, n.length - 2) else n
            if (Regex(B + Regex.escape(stem)).containsMatchIn(t)) return p.id
        }
        val home = Regex("$ARRIVE\\s+(?:домой|дома)|(?:как|когда)\\s+(?:буду\\s+)?дома|${B}дома$E|${B}домой$E")
        return when {
            home.containsMatchIn(t) -> "kind:HOME"
            Regex("на\\s+работ|с\\s+работ|в\\s+офис|из\\s+офиса|на\\s+смен|со\\s+смены|${B}смена$E").containsMatchIn(t) -> "kind:WORK"
            Regex("магазин|супермаркет").containsMatchIn(t) -> "kind:SHOP"
            Regex("в\\s+парке|в\\s+парк$E").containsMatchIn(t) -> places.firstOrNull { it.kind == PlaceKind.WALK }?.id
            else -> null
        }
    }

    data class TimeHit(val at: Long, val phrases: List<String>, val hasClock: Boolean, val day: LocalDate)

    fun parseTime(t: String, now: Long, zone: ZoneId = ZoneId.systemDefault()): TimeHit? {
        val nowDt = LocalDateTime.ofInstant(Instant.ofEpochMilli(now), zone)
        // «через 20 минут», «через 2 часа», «через полчаса», «через час», «через 3 дня»
        Regex("через\\s+(полчаса|час|(\\d+)\\s*(минут[а-я]*|мин|час[а-я]*|дн[а-я]*|день|недел[а-я]*))").find(t)?.let { m ->
            val ms: Long = when (m.groupValues[1]) {
                "полчаса" -> 30 * MIN
                "час" -> HOUR
                else -> {
                    val n = m.groupValues[2].toLong(); val u = m.groupValues[3]
                    when {
                        u.startsWith("мин") -> n * MIN
                        u.startsWith("час") -> n * HOUR
                        u.startsWith("нед") -> n * 7 * DAY
                        else -> n * DAY
                    }
                }
            }
            val at = now + ms
            return TimeHit(at, listOf(m.value), true, Instant.ofEpochMilli(at).atZone(zone).toLocalDate())
        }

        val phrases = mutableListOf<String>()
        var date: LocalDate? = null
        Regex("послезавтра").find(t)?.let { date = nowDt.toLocalDate().plusDays(2); phrases += it.value }
        if (date == null) Regex("завтра").find(t)?.let { date = nowDt.toLocalDate().plusDays(1); phrases += it.value }
        if (date == null) Regex("сегодня").find(t)?.let { date = nowDt.toLocalDate(); phrases += it.value }

        // Время: «в 10:30», «к 22:30», «в 7 вечера», «в 9 утра», «в 18 часов»
        var h: Int? = null; var mi = 0
        val clock = Regex("(?<![а-я])(?:в|к|на)\\s+(\\d{1,2})(?:[:.](\\d{2})|\\s+(\\d{2})(?!\\s*(?:минут|мин)))?(?:\\s*(?:час[а-я]*|ч)(?![а-я]))?(?:\\s+(утра|вечера|дня|ночи)$E)?(?!\\d)(?!\\s*(?:${MONTHS.joinToString("|")}))")
        clock.find(t)?.let { m ->
            h = m.groupValues[1].toInt(); mi = (m.groupValues[2].ifEmpty { m.groupValues[3] }).ifEmpty { "0" }.toInt(); phrases += m.value
            if ((m.groupValues[4] == "вечера" || m.groupValues[4] == "дня") && h!! < 12) h = h!! + 12
        }
        val rest = phrases.fold(t) { acc, p -> acc.replace(p, " ") }

        // Дата: «25 декабря», «25.12», «25.12.2026»
        if (date == null) {
            Regex("(?<!\\d)(\\d{1,2})\\s+(${MONTHS.joinToString("|")})[а-я]*").find(rest)?.let { m ->
                val mon = MONTHS.indexOfFirst { Regex("^$it").containsMatchIn(m.groupValues[2]) } + 1
                date = runCatching { LocalDate.of(nowDt.year, mon, m.groupValues[1].toInt()) }.getOrNull()
                    ?.let { if (it.isBefore(nowDt.toLocalDate())) it.plusYears(1) else it }
                phrases += m.value
            }
        }
        if (date == null) {
            Regex("(?<![\\d:.])(\\d{1,2})\\.(\\d{1,2})(?:\\.(\\d{2,4}))?(?![\\d:])").find(rest)?.let { m ->
                val y = m.groupValues[3].takeIf { it.isNotEmpty() }?.toInt()?.let { if (it < 100) 2000 + it else it } ?: nowDt.year
                date = runCatching { LocalDate.of(y, m.groupValues[2].toInt(), m.groupValues[1].toInt()) }.getOrNull()
                    ?.let { if (m.groupValues[3].isEmpty() && it.isBefore(nowDt.toLocalDate())) it.plusYears(1) else it }
                phrases += m.value
            }
        }
        if (date == null) {
            for ((re, wd) in WEEKDAYS) {
                val w = re.find(t) ?: continue
                var d = (wd - nowDt.dayOfWeek.value + 7) % 7
                if (d == 0) d = 7
                date = nowDt.toLocalDate().plusDays(d.toLong()); phrases += w.value
                break
            }
        }
        if (h == null) {
            when {
                Regex("утром").containsMatchIn(t) -> { h = 9; phrases += "утром" }
                Regex("днём|днем|в обед").containsMatchIn(t) -> { h = 13; phrases += Regex("днём|днем|в обед").find(t)!!.value }
                Regex("вечером").containsMatchIn(t) -> { h = 19; phrases += "вечером" }
            }
        }
        if (date == null && h == null) return null
        val hasClock = h != null
        if (h == null || h!! > 23 || mi > 59) { h = 10; mi = 0 }
        var dt = LocalDateTime.of(date ?: nowDt.toLocalDate(), LocalTime.of(h!!, mi))
        if (date == null && !dt.isAfter(nowDt)) dt = dt.plusDays(1)
        return TimeHit(dt.atZone(zone).toInstant().toEpochMilli(), phrases, hasClock, dt.toLocalDate())
    }

    fun parse(text: String, now: Long, places: List<Place>, zone: ZoneId = ZoneId.systemDefault()): Parsed {
        val raw = text.trim()
        val t = raw.lowercase().replace('ё', 'е')

        val time = parseTime(t, now, zone)
        val place = findPlace(t, places)
        val isLeave = LEAVE_RE.containsMatchIn(t)
        val isRoutine = ROUTINE_RE.containsMatchIn(t)
        val arrivePos = ARRIVE_CLAUSE.find(t)?.range?.first
        val leavePos = LEAVE_RE.find(t)?.range?.first
        // «когда приду домой, собраться перед выходом» — напоминание при приходе; «перед выходом» — его содержание
        val arriveFirst = place != null && arrivePos != null && (leavePos == null || arrivePos < leavePos)
        val isRoute = time != null && time.hasClock && place != null && arrivePos == null && !isLeave &&
            (ROUTE_VERB.containsMatchIn(t) || ROUTE_DEST.containsMatchIn(t) || Regex("${B}к\\s+\\d").containsMatchIn(t))

        var trigger = Trigger()
        when {
            isRoutine && place == null -> {
                val part = when {
                    t.contains("утренн") -> "morning"; t.contains("дневн") -> "day"; t.contains("вечерн") -> "evening"; else -> null
                }
                trigger = Trigger(TriggerType.ROUTINE, place = "kind:HOME", leadMin = 10, part = part)
            }
            isRoute -> trigger = Trigger(TriggerType.ROUTE, place = place, at = time!!.at)
            isLeave && !arriveFirst -> trigger = Trigger(TriggerType.LEAVE, place = place ?: "kind:HOME")
            place != null -> trigger = Trigger(TriggerType.ARRIVE, place = place, dwellSec = 60)
        }
        if (time != null && trigger.type != TriggerType.ROUTE) {
            trigger = if (trigger.type == TriggerType.NONE) Trigger(TriggerType.TIME, at = time.at) else trigger.copy(notBefore = time.at)
        }

        val repeat = when {
            Regex("каждый\\s+день|ежедневно|каждое\\s+утро|каждый\\s+вечер").containsMatchIn(t) -> Repeat.DAILY
            Regex("по\\s+будням|каждый\\s+будний").containsMatchIn(t) -> Repeat.WEEKDAYS
            Regex("каждую\\s+неделю|еженедельно|кажд(?:ый|ую|ое)\\s+(?:понедельник|вторник|среду|четверг|пятницу|субботу|воскресенье)|по\\s+(?:понедельникам|вторникам|средам|четвергам|пятницам|субботам|воскресеньям)").containsMatchIn(t) -> Repeat.WEEKLY
            else -> Repeat.NONE
        }
        // Список вещей: после двоеточия или после глагола «взять/собрать/купить…»
        var body = raw
        var verb: String? = null
        val colon = Regex("(?<!\\d):(?!\\d)").find(raw)?.range?.first ?: -1
        val vm = LIST_VERB.find(t)
        if (vm != null) verb = vm.groupValues[1]
        if (colon >= 0) body = raw.substring(colon + 1)
        else if (vm != null) body = raw.substring(vm.range.last + 1)

        val strip = mutableListOf(
            Regex(",?\\s*(?:когда|как)\\s+$ARRIVE\\s+[а-яё]+(?:\\s+[а-яё]+)?", RegexOption.IGNORE_CASE),
            Regex(",?\\s*(?:когда|как)\\s+(?:буду\\s+)?(?:выйду|уйду|выходить|уходить)[^,]*", RegexOption.IGNORE_CASE),
            Regex(",?\\s*перед\\s+(?:вечерней\\s+|утренней\\s+|дневной\\s+)?(?:прогулкой|выходом)(?:\\s+из\\s+дома)?", RegexOption.IGNORE_CASE),
            Regex(",?\\s*(?:каждый\\s+день|ежедневно|по\\s+будням|каждую\\s+неделю|еженедельно)", RegexOption.IGNORE_CASE),
            Regex(",?\\s*(?:в|во)\\s+(?:понедельник|вторник|среду|четверг|пятницу|субботу|воскресенье)", RegexOption.IGNORE_CASE),
            Regex("${B}(?:важно|срочно|обязательно)$E,?", RegexOption.IGNORE_CASE)
        )
        time?.phrases?.forEach { p -> strip += Regex(",?\\s*" + Regex.escape(p), RegexOption.IGNORE_CASE) }
        strip += Regex("^\\s*(?:с\\s+собой|на\\s+прогулку|в\\s+дорогу)\\s*", RegexOption.IGNORE_CASE)
        for (re in strip) body = body.replace(re, " ")

        val rawItems = body
            .split(Regex("\\s*[,;\\n]\\s*|\\s+и\\s+(?=[а-яёa-z0-9])", RegexOption.IGNORE_CASE))
            .map(::cleanItem)
            .filter { it.length > 1 && !Regex("^(?:напомни|мне|надо|нужно|пожалуйста)$", RegexOption.IGNORE_CASE).matches(it) }
        val items = rawItems.map(::cap)

        val titles = mapOf(
            "собрать" to "Собрать с собой", "собраться" to "Собраться", "взять" to "Взять с собой", "захватить" to "Взять с собой",
            "положить" to "Положить", "купить" to "Купить", "забрать" to "Забрать", "отнести" to "Отнести", "отдать" to "Отдать",
            "заказать" to "Заказать", "вернуть" to "Вернуть"
        )
        val title = when {
            verb == "собраться" && Regex("перед\\s+выходом").containsMatchIn(t) -> "Собраться перед выходом"
            Regex("прогулк").containsMatchIn(t) && Regex("собрат|взять|захват").containsMatchIn(t) -> "Собрать на прогулку"
            verb != null && titles[verb] != null && items.size > 1 -> titles[verb]!!
            items.size == 1 -> if (verb != null && colon < 0) cap(verb) + " " + rawItems[0] else items[0]
            else -> {
                // без списка: фраза без слов про время, место и повтор
                var x = raw
                for (re in strip) x = x.replace(re, " ")
                cap(cleanItem(x.split(Regex("[,:.]"))[0])).ifBlank { cap(raw) }.take(70)
            }
        }
        val title2 = if (trigger.type == TriggerType.ROUTE && Regex("^(?:смена|на смену|быть на работе|на работу)$", RegexOption.IGNORE_CASE).matches(title.trim()))
            "На смену" else title
        val list = if (items.size > 1) items.map { Item(it) } else emptyList()
        val day = time?.day?.toEpochDay()
        return Parsed(title2, list, trigger, repeat, day, IMPORTANT.containsMatchIn(t))
    }

    const val MIN = 60_000L
    const val HOUR = 60 * MIN
    const val DAY = 24 * HOUR
}
