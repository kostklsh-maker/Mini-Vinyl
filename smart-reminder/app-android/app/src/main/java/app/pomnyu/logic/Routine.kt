package app.pomnyu.logic

import app.pomnyu.data.AppState
import app.pomnyu.data.Place
import app.pomnyu.data.PlaceKind
import app.pomnyu.data.Visit
import java.time.Instant
import java.time.ZoneId
import kotlin.math.PI
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object Geo {
    /** Расстояние в метрах. */
    fun dist(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6_371_000.0
        val dLat = (lat2 - lat1) * PI / 180; val dLon = (lon2 - lon1) * PI / 180
        val a = sin(dLat / 2).let { it * it } + cos(lat1 * PI / 180) * cos(lat2 * PI / 180) * sin(dLon / 2).let { it * it }
        return 2 * r * asin(sqrt(a))
    }
}

/**
 * Время в пути. Сначала — выученное по вашим поездкам между местами (медиана последних),
 * иначе — оценка по расстоянию: пешком до 1,5 км, дальше транспорт с ожиданием.
 */
object Travel {
    fun learned(st: AppState, from: String, to: String): Int? =
        st.travel["$from>$to"]?.takeLast(10)?.sorted()?.let { if (it.isEmpty()) null else it[it.size / 2] }

    fun byDistance(meters: Double): Int {
        val road = meters * 1.35
        return if (road <= 1500) (road / 75.0).roundToInt().coerceAtLeast(3)        // 4,5 км/ч
        else (road / 375.0 + 10).roundToInt()                                       // ~22 км/ч + 10 мин ожидания
    }

    data class Est(val minutes: Int, val learned: Boolean, val fromName: String?)

    fun estimate(st: AppState, fromPlace: Place?, lat: Double?, lon: Double?, to: Place): Est {
        if (fromPlace != null) {
            if (fromPlace.id == to.id) return Est(0, false, fromPlace.name)
            learned(st, fromPlace.id, to.id)?.let { return Est(it, true, fromPlace.name) }
            return Est(byDistance(Geo.dist(fromPlace.lat, fromPlace.lon, to.lat, to.lon)), false, fromPlace.name)
        }
        if (lat != null && lon != null) return Est(byDistance(Geo.dist(lat, lon, to.lat, to.lon)), false, null)
        val home = st.places.firstOrNull { it.kind == PlaceKind.HOME }
        if (home != null && home.id != to.id) return Est(learned(st, home.id, to.id) ?: byDistance(Geo.dist(home.lat, home.lon, to.lat, to.lon)), false, home.name)
        return Est(30, false, null)
    }

    fun fmt(min: Int): String = when {
        min < 60 -> "$min мин"
        min % 60 == 0 -> "${min / 60} ч"
        else -> "${min / 60} ч ${min % 60} мин"
    }
}

/**
 * Распорядок для сменного графика: тип дня берётся из смен (пребывания на работе), а не из дня недели.
 * Прогулки и короткий выгул перед сменой учатся отдельно для каждого типа дня.
 */
object Routine {
    data class Shift(val start: Long, val end: Long, val kind: String)
    data class Slot(val type: String, val kind: String, val median: Int, val spread: Int, val count: Int, val where: String?) {
        val hm get() = hm(median)
    }

    val TYPES = linkedMapOf(
        "after_night" to "После ночной смены", "night" to "Перед ночной сменой", "day" to "Дневная смена",
        "evening" to "Вечерняя смена", "off" to "Выходной"
    )

    private const val M = 60_000L

    fun hm(min: Int): String = "%02d:%02d".format((min / 60) % 24, min % 60)

    private fun minOfDay(t: Long, z: ZoneId) = Instant.ofEpochMilli(t).atZone(z).let { it.hour * 60 + it.minute }
    private fun epochDay(t: Long, z: ZoneId) = Instant.ofEpochMilli(t).atZone(z).toLocalDate().toEpochDay()

    fun shifts(visits: List<Visit>, places: List<Place>, z: ZoneId = ZoneId.systemDefault()): List<Shift> {
        val work = places.filter { it.kind == PlaceKind.WORK }.map { it.id }.toSet()
        val out = mutableListOf<LongArray>()
        for (v in visits.filter { it.place in work }.sortedBy { it.start }) {
            val last = out.lastOrNull()
            if (last != null && v.start - last[1] < 90 * M) last[1] = maxOf(last[1], v.end)
            else out += longArrayOf(v.start, v.end)
        }
        return out.filter { it[1] - it[0] >= 120 * M }.map {
            val h = minOfDay(it[0], z) / 60
            Shift(it[0], it[1], if (h >= 19 || h < 3) "night" else if (h >= 12) "evening" else "day")
        }
    }

    fun dayType(sh: List<Shift>, t: Long, z: ZoneId = ZoneId.systemDefault()): String {
        val ended = sh.filter { it.kind == "night" && it.end <= t && t - it.end < 12 * 60 * M }
        if (ended.any { t - it.end < 6 * 60 * M }) return "after_night"
        if (sh.any { it.kind == "night" && it.start > t && it.start - t < 14 * 60 * M }) return "night"
        if (ended.isNotEmpty()) return "after_night"
        val d = epochDay(t, z)
        sh.firstOrNull { epochDay(it.start, z) == d && it.end > t - 6 * 60 * M }?.let { return it.kind }
        return "off"
    }

    data class Walk(val start: Long, val kind: String, val type: String)

    fun walks(visits: List<Visit>, places: List<Place>, sh: List<Shift>, z: ZoneId = ZoneId.systemDefault()): List<Walk> {
        val walk = places.filter { it.kind == PlaceKind.WALK }.map { it.id }.toSet()
        val home = places.filter { it.kind == PlaceKind.HOME }.map { it.id }.toSet()
        val res = mutableListOf<Walk>()
        val sorted = visits.sortedBy { it.start }
        for (v in sorted) if (v.place in walk && v.end - v.start >= 10 * M) {
            // выход — конец предыдущего пребывания дома, если он был недавно
            val prevHome = sorted.lastOrNull { it.place in home && it.end <= v.start && v.start - it.end < 40 * M }
            val start = prevHome?.end ?: (v.start - 5 * M)
            res += Walk(start, "walk", dayType(sh, start, z))
        }
        // короткий выгул: дома не было 5–15 минут, и в течение двух часов началась смена
        val homes = sorted.filter { it.place in home }
        for (i in 0 until homes.size - 1) {
            val gap = homes[i + 1].start - homes[i].end
            if (gap in 5 * M..15 * M && sh.any { it.start >= homes[i + 1].start && it.start - homes[i + 1].start <= 120 * M })
                res += Walk(homes[i].end, "short", dayType(sh, homes[i].end, z))
        }
        return res
    }

    fun learn(ws: List<Walk>, z: ZoneId = ZoneId.systemDefault()): List<Slot> {
        val slots = mutableListOf<Slot>()
        for (type in TYPES.keys) for (kind in listOf("walk", "short")) {
            val xs = ws.filter { it.type == type && it.kind == kind }
                .map { minOfDay(it.start, z) to epochDay(it.start, z) }.sortedBy { it.first }
            val groups = mutableListOf<MutableList<Pair<Int, Long>>>()
            for (x in xs) {
                val g = groups.lastOrNull()
                if (g != null && x.first - g.last().first < 120) g += x else groups += mutableListOf(x)
            }
            for (g in groups) {
                if (g.map { it.second }.toSet().size < 2) continue   // повтор хотя бы в два разных дня
                val v = g.map { it.first }
                val med = v[v.size / 2]
                val q1 = v[((v.size - 1) * 0.25).toInt()]; val q3 = v[Math.ceil((v.size - 1) * 0.75).toInt()]
                slots += Slot(type, kind, med, maxOf(if (kind == "short") 5 else 10, (q3 - q1) / 2), g.size, null)
            }
        }
        return slots
    }

    val PARTS = mapOf("morning" to 0..719, "day" to 660..1019, "evening" to 990..1439)

    data class Next(val slot: Slot, val at: Long)

    fun nextDeparture(slots: List<Slot>, now: Long, type: String?, part: String?, z: ZoneId = ZoneId.systemDefault()): Next? {
        val minNow = minOfDay(now, z)
        val rng = part?.let { PARTS[it] }
        val c = slots.filter { it.kind != "short" && (type == null || it.type == type) && (rng == null || it.median in rng) }
            .map { it to (it.median - it.spread - minNow) }.filter { it.second > -30 }.minByOrNull { it.second } ?: return null
        val midnight = Instant.ofEpochMilli(now).atZone(z).toLocalDate().atStartOfDay(z).toInstant().toEpochMilli()
        return Next(c.first, midnight + (c.first.median - c.first.spread) * M)
    }

    /** Сон после ночной смены: дневные часы после смены считаются тихими. */
    fun sleepingAfterNight(sh: List<Shift>, now: Long, z: ZoneId = ZoneId.systemDefault()): Boolean {
        val h = minOfDay(now, z) / 60.0
        return sh.any { it.kind == "night" && it.end <= now && now - it.end < 11 * 60 * M } && h >= 9.5 && h < 18
    }
}
