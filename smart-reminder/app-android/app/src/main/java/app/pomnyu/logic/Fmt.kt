package app.pomnyu.logic

import app.pomnyu.data.AppState
import app.pomnyu.data.PlaceKind
import app.pomnyu.data.Repo
import app.pomnyu.data.Task
import app.pomnyu.data.TriggerType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

object Fmt {
    val RU: Locale = Locale.forLanguageTag("ru")
    private val z get() = ZoneId.systemDefault()

    fun time(ms: Long): String = DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(ms).atZone(z))

    fun dayName(d: LocalDate, today: LocalDate = LocalDate.now()): String = when (d.toEpochDay() - today.toEpochDay()) {
        0L -> "сегодня"; 1L -> "завтра"; -1L -> "вчера"; 2L -> "послезавтра"
        else -> d.dayOfWeek.getDisplayName(TextStyle.SHORT, RU) + ", " + d.dayOfMonth + " " + month(d)
    }

    // родительный падеж: «21 декабря»
    fun month(d: LocalDate): String = DateTimeFormatter.ofPattern("d MMMM", RU).format(d).substringAfter(' ')

    fun longDate(d: LocalDate): String =
        d.dayOfWeek.getDisplayName(TextStyle.FULL, RU) + ", " + d.dayOfMonth + " " + month(d)

    fun whenText(ms: Long): String {
        val d = Instant.ofEpochMilli(ms).atZone(z).toLocalDate()
        return dayName(d) + " в " + time(ms)
    }

    fun placeName(ref: String?, st: AppState = Repo.s): String {
        val p = Repo.resolvePlace(ref, st)
        if (p != null) return p.name
        if (ref?.startsWith("kind:") == true) return runCatching { PlaceKind.valueOf(ref.removePrefix("kind:")).label }.getOrDefault("место")
        return "место"
    }

    /** Человеческое описание, когда сработает задача. */
    fun trigger(t: Task, st: AppState = Repo.s): String {
        val tr = t.trigger
        val pn = placeName(tr.place, st)
        val s = when (tr.type) {
            TriggerType.TIME -> whenText(tr.at ?: 0)
            TriggerType.ARRIVE -> if (tr.place == "kind:HOME" || Repo.resolvePlace(tr.place, st)?.kind == PlaceKind.HOME)
                "Когда приду домой — через минуту после прихода" else "Когда буду: $pn — через минуту после прихода"
            TriggerType.LEAVE -> if (pn == "Дом" || tr.place == "kind:HOME") "Когда буду выходить из дома" else "Когда буду уходить: $pn"
            TriggerType.ROUTINE -> "За ${tr.leadMin} мин до обычного выхода на " +
                (mapOf("morning" to "утреннюю ", "day" to "дневную ", "evening" to "вечернюю ")[tr.part] ?: "") + "прогулку"
            TriggerType.ROUTE -> "Быть: $pn к ${whenText(tr.at ?: 0)} — напомню, когда пора выходить"
            TriggerType.NONE -> if (t.day != null) "В ежедневнике: " + dayName(LocalDate.ofEpochDay(t.day)) else "Без напоминания"
        }
        val nb = if (tr.notBefore != null && tr.type != TriggerType.TIME && tr.type != TriggerType.ROUTE) ", не раньше: " + whenText(tr.notBefore) else ""
        val rp = if (t.repeat != app.pomnyu.data.Repeat.NONE) " · " + t.repeat.label.lowercase() else ""
        return s + nb + rp
    }

    fun ago(ms: Long, now: Long = System.currentTimeMillis()): String {
        val m = (now - ms) / 60_000
        return when {
            m < 1 -> "только что"; m < 60 -> "$m мин назад"; m < 24 * 60 -> "${m / 60} ч назад"
            else -> dayName(Instant.ofEpochMilli(ms).atZone(z).toLocalDate())
        }
    }
}
