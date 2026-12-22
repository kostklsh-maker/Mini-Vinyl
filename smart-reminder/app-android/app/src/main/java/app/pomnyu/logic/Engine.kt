package app.pomnyu.logic

import app.pomnyu.data.AppState
import app.pomnyu.data.Place
import app.pomnyu.data.Repeat
import app.pomnyu.data.Repo
import app.pomnyu.data.Status
import app.pomnyu.data.Task
import app.pomnyu.data.TriggerType
import app.pomnyu.data.Visit
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Ядро «Помню»: из сигналов (GPS, Wi-Fi, движение) решает, где вы сейчас, и когда напомнить.
 * Правила те же, что проверены в браузерном прототипе на двух неделях реальных данных:
 *  - уверенность: GPS ±30 м → 0,8, ±100 м → 0,6, хуже → 0,35; свой Wi-Fi → 0,95; оба → 0,99; в транспорте ×0,4;
 *  - пришли: уверенность ≥ 0,75 или ≥ 0,5 и держится (45 с без движения или 2 минуты);
 *  - напоминание через 60 с после прихода; ушли — после 2 минут без сигналов;
 *  - одно уведомление на место, не чаще раза в 10 минут; тихие часы и сон после ночной смены;
 *  - «пора выходить»: дорога считается от того места, где вы сейчас; пришли в точку А, а пора уже в Б —
 *    напоминание сразу, рано вы пришли или поздно.
 */
object Engine {
    enum class PState { AWAY, ARRIVING, HERE, LEAVING }

    class Pres {
        var state = PState.AWAY; var since = 0L; var arrivedAt = 0L; var conf = 0.0; var leaveFired = false; var awayMs = -1L
    }

    data class Sig(
        val lat: Double? = null, val lon: Double? = null, val acc: Float? = null, val fixAt: Long = 0,
        val ssid: String? = null, val activity: String = "unknown", val activityAt: Long = 0
    )

    data class Notif(val key: String, val tasks: List<Task>, val why: String, val leaving: Boolean = false, val route: Boolean = false)

    interface Out {
        fun now(): Long = System.currentTimeMillis()
        fun notify(n: Notif)
        fun reschedule(t: Task) {}
    }

    /** То, что показывает экран «Места». */
    data class Live(
        val here: String? = null, val places: Map<String, Pair<PState, Double>> = emptyMap(), val sig: Sig = Sig(),
        val updated: Long = 0, val rain: Boolean? = null
    )

    val pres = HashMap<String, Pres>()
    @Volatile var sig = Sig()
    var rain: Boolean? = null
    val live = MutableStateFlow(Live())
    private val lastNotified = HashMap<String, Long>()
    private var lastLeft: Pair<String, Long>? = null
    private var slotsCache: Pair<Long, List<Routine.Slot>> = 0L to emptyList()
    private var shiftsCache: Pair<Long, List<Routine.Shift>> = 0L to emptyList()
    private val onceLogged = HashSet<String>()
    private const val M = 60_000L

    fun onLocation(lat: Double, lon: Double, acc: Float, t: Long) { sig = sig.copy(lat = lat, lon = lon, acc = acc, fixAt = t) }
    fun onWifi(ssid: String?) {
        if (ssid != sig.ssid) Repo.log("wifi", if (ssid != null) "Wi-Fi: подключено к «$ssid»" else "Wi-Fi: отключено")
        sig = sig.copy(ssid = ssid)
    }
    fun onActivity(a: String, t: Long) {
        if (a != sig.activity) Repo.log("motion", "Движение: " + (ACT[a] ?: a))
        sig = sig.copy(activity = a, activityAt = t)
    }

    val ACT = mapOf("still" to "на месте", "walking" to "идёт пешком", "running" to "бежит", "bicycle" to "на велосипеде", "vehicle" to "едет", "unknown" to "неизвестно")

    private fun moving() = sig.activity in setOf("walking", "running", "bicycle", "vehicle")

    fun onWifiOf(p: Place) = sig.ssid != null && p.ssids.any { it.equals(sig.ssid, ignoreCase = true) }

    fun confidence(p: Place, now: Long): Double {
        var c = 0.0
        val gpsIn = gpsInside(p, now)
        if (gpsIn > 0) c = gpsIn
        val wifi = onWifiOf(p)
        if (wifi) c = maxOf(c, 0.95)
        if (wifi && gpsIn >= 0.35) c = 0.99
        if (sig.activity == "vehicle" && !wifi) c *= 0.4
        return Math.round(c * 100) / 100.0
    }

    private fun gpsInside(p: Place, now: Long): Double {
        val lat = sig.lat ?: return 0.0; val lon = sig.lon ?: return 0.0
        if (now - sig.fixAt > 10 * M) return 0.0
        val acc = (sig.acc ?: 100f).coerceAtMost(250f)
        val d = Geo.dist(lat, lon, p.lat, p.lon)
        return when {
            d <= p.radius -> if (acc <= 30) 0.8 else if (acc <= 100) 0.6 else 0.35
            d <= p.radius + acc -> 0.3
            else -> 0.0
        }
    }

    fun here(): Place? {
        val st = Repo.s
        return st.places.filter { pres[it.id]?.state == PState.HERE }.maxByOrNull { pres[it.id]!!.conf }
    }

    fun shifts(st: AppState, now: Long): List<Routine.Shift> {
        if (now - shiftsCache.first > 30 * M) shiftsCache = now to Routine.shifts(st.visits, st.places)
        return shiftsCache.second
    }

    fun slots(st: AppState, now: Long): List<Routine.Slot> {
        if (now - slotsCache.first > 30 * M) {
            val sh = shifts(st, now)
            slotsCache = now to Routine.learn(Routine.walks(st.visits, st.places, sh))
        }
        return slotsCache.second
    }

    fun invalidate() { slotsCache = 0L to emptyList(); shiftsCache = 0L to emptyList() }

    fun dayType(now: Long): String = Routine.dayType(shifts(Repo.s, now), now)

    fun quiet(now: Long): Boolean {
        val st = Repo.s; val s = st.settings
        val z = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        val m = z.hour * 60 + z.minute
        val inWindow = if (s.quietFrom > s.quietTo) (m >= s.quietFrom || m < s.quietTo) else (m >= s.quietFrom && m < s.quietTo)
        // после ночной смены: ночью вы не спите, а днём — спите
        val sh = shifts(st, now)
        if (s.sleepAfterNight && sh.any { it.kind == "night" }) {
            if (Routine.sleepingAfterNight(sh, now)) return true
            if (Routine.dayType(sh, now) in setOf("night", "after_night") && inWindow) return m in (60..6 * 60 + 30)
        }
        return inWindow
    }

    // ---------- присутствие ----------

    fun tick(out: Out) {
        val now = out.now()
        val st = Repo.s
        for (p in st.places) updatePresence(p, now, out)
        pres.keys.retainAll(st.places.map { it.id }.toSet())
        evaluate(now, out)
        live.value = Live(here()?.name, st.places.associate { it.id to ((pres[it.id]?.state ?: PState.AWAY) to (pres[it.id]?.conf ?: 0.0)) }, sig, now, rain)
    }

    private fun updatePresence(p: Place, now: Long, out: Out) {
        val pr = pres.getOrPut(p.id) { Pres() }
        val c = confidence(p, now)
        pr.conf = c
        when (pr.state) {
            PState.AWAY -> if (c > 0) {
                pr.state = PState.ARRIVING; pr.since = now
                Repo.log("presence", "«${p.name}»: похоже, пришли (уверенность $c). Проверяю", now)
                if (c >= 0.75) confirm(p, pr, now, "присутствие подтверждено ($c)")
            }
            PState.ARRIVING -> when {
                c == 0.0 -> { pr.state = PState.AWAY; Repo.log("presence", "«${p.name}»: сигнал пропал — прошли мимо", now) }
                c >= 0.75 -> confirm(p, pr, now, "присутствие подтверждено ($c)")
                c >= 0.5 && sig.activity == "still" && now - pr.since >= 45_000 -> confirm(p, pr, now, "GPS держится, вы не двигаетесь — пришли")
                c >= 0.5 && sig.activity != "vehicle" && now - pr.since >= 120_000 -> confirm(p, pr, now, "GPS держится 2 минуты — пришли")
            }
            PState.HERE -> if (c == 0.0) {
                pr.state = PState.LEAVING; pr.since = now; pr.leaveFired = false
                Repo.log("presence", "«${p.name}»: сигналы пропали, проверяю, ушли ли", now)
                if (moving()) fireLeave(p, now, out, pr)
            }
            PState.LEAVING -> when {
                c > 0 -> { pr.state = PState.HERE; Repo.log("presence", "«${p.name}»: всё ещё здесь", now) }
                now - pr.since >= 120_000 -> {
                    pr.state = PState.AWAY
                    if (!pr.leaveFired) fireLeave(p, now, out, pr)
                    val left = pr.since
                    if (left - pr.arrivedAt >= 3 * M) Repo.update { s -> s.copy(visits = (s.visits + Visit(p.id, pr.arrivedAt, left)).takeLast(3000)) }
                    lastLeft = p.id to left
                    invalidate()
                    Repo.log("presence", "«${p.name}»: ушли", now)
                }
                !pr.leaveFired && moving() -> fireLeave(p, now, out, pr)
            }
        }
    }

    private fun confirm(p: Place, pr: Pres, now: Long, why: String) {
        pr.state = PState.HERE; pr.since = now; pr.arrivedAt = now
        pr.awayMs = Repo.s.visits.lastOrNull { it.place == p.id }?.let { now - it.end } ?: -1L
        Repo.log("presence", "«${p.name}»: $why", now)
        // время в пути между местами учится само
        lastLeft?.let { (from, t) ->
            val min = ((now - t) / M).toInt()
            if (from != p.id && min in 2..180) Repo.update { s ->
                val k = "$from>${p.id}"
                s.copy(travel = s.travel + (k to ((s.travel[k] ?: emptyList()) + min).takeLast(20)))
            }
        }
        lastLeft = null
    }

    // ---------- решения ----------

    private data class Due(val t: Task, val why: String, val key: String)

    private fun evaluate(now: Long, out: Out) {
        val st = Repo.s
        val cfg = st.settings
        val due = mutableListOf<Due>()
        for (n in st.tasks) {
            if (n.status != Status.ACTIVE) continue
            val tr = n.trigger
            if (n.snoozeUntil != null) {
                if (now < n.snoozeUntil) continue
                due += Due(n, "Отложенное напоминание", Repo.resolvePlace(tr.place)?.id ?: "time"); continue
            }
            if (tr.notBefore != null && now < tr.notBefore) continue
            when (tr.type) {
                TriggerType.TIME -> if (tr.at != null && now >= tr.at) due += Due(n, "Наступило время", "time")
                TriggerType.ARRIVE -> {
                    val p = Repo.resolvePlace(tr.place, st) ?: continue
                    val pr = pres[p.id] ?: continue
                    if (pr.state != PState.HERE || pr.arrivedAt < n.created - 1000) continue
                    if (tr.minAwayMin > 0 && pr.awayMs < tr.minAwayMin * M) {   // -1: ещё не знаем, когда ушли (первый запуск)
                        once("aw${n.id}${pr.arrivedAt}") { Repo.log("wait", if (pr.awayMs < 0) "«${n.title}»: не знаю, сколько вас не было, — напомню после следующего возвращения" else "«${n.title}»: вас не было меньше ${tr.minAwayMin} мин — не напоминаю", now) }
                        continue
                    }
                    if (tr.notBefore != null && pr.arrivedAt < tr.notBefore) continue
                    val dwell = (if (tr.dwellSec > 0) tr.dwellSec else cfg.dwellSec) * 1000L
                    if (now - pr.arrivedAt >= dwell && (sig.activity != "vehicle" || onWifiOf(p)))
                        due += Due(n, "Вы ${where(p)} уже ${(now - pr.arrivedAt) / 1000} с", p.id)
                }
                TriggerType.ROUTINE -> {
                    val home = Repo.resolvePlace("kind:HOME", st) ?: continue
                    val nx = Routine.nextDeparture(slots(st, now), now, dayType(now), tr.part) ?: continue
                    if (now >= nx.at - tr.leadMin * M && now < nx.at + 30 * M) {
                        val hp = pres[home.id]
                        if (hp?.state == PState.HERE && now - hp.arrivedAt >= 60_000) due += Due(n, "Обычно в ${nx.slot.hm} вы выходите на прогулку", home.id)
                        else once("rt${n.id}${nx.at}") { Repo.log("wait", "«${n.title}»: время прогулки, но вас нет дома — напомню, когда вернётесь", now) }
                    }
                }
                TriggerType.ROUTE -> route(n, now, st, out)?.let { due += it }
                else -> {}
            }
        }
        if (due.isEmpty()) return

        // Тихие часы: время, которое вы назначили сами, и «пора выходить» показываем; остальное ждёт
        val q = quiet(now)
        val ready = due.filter { it.key == "time" || it.key.startsWith("route:") || !q }
        if (ready.size < due.size) once("quiet${now / (30 * M)}") { Repo.log("wait", "Тихие часы: часть напоминаний подождёт", now) }
        if (ready.isEmpty()) return

        for ((key, list0) in ready.groupBy { it.key }) {
            val list = list0.toMutableList()
            val isPlace = key != "time" && !key.startsWith("route:")
            if (isPlace && (lastNotified[key] ?: 0) > now - cfg.cooldownMin * M && list.none { it.t.snoozeUntil != null }) {
                once("cool$key${lastNotified[key]}") { Repo.log("wait", "Анти-спам: здесь недавно уже напоминали, подожду до ${Fmt.time(lastNotified[key]!! + cfg.cooldownMin * M)}", now) }
                continue
            }
            // «скоро понадобится»: заметка «перед прогулкой» в ближайшие 15 минут едет в том же уведомлении
            if (isPlace && st.places.firstOrNull { it.id == key }?.kind == app.pomnyu.data.PlaceKind.HOME) {
                for (n in st.tasks) {
                    if (n.status != Status.ACTIVE || n.trigger.type != TriggerType.ROUTINE || list.any { it.t.id == n.id }) continue
                    val nx = Routine.nextDeparture(slots(st, now), now, dayType(now), n.trigger.part) ?: continue
                    if (nx.at - n.trigger.leadMin * M - now <= 15 * M && nx.at - now > -30 * M) {
                        list += Due(n, "", key)
                        Repo.log("wait", "«${n.title}» понадобится в ближайшие 15 минут — присоединяю", now)
                    }
                }
            }
            if (isPlace) lastNotified[key] = now
            val tasks = list.map { it.t }
            markNotified(tasks, now, out)
            Repo.log("notify", "Уведомление: " + tasks.joinToString(", ") { "«${it.title}»" } + " — " + list[0].why, now)
            out.notify(Notif(key, tasks, list[0].why, route = key.startsWith("route:")))
        }
    }

    private fun route(n: Task, now: Long, st: AppState, out: Out): Due? {
        val at = n.trigger.at ?: return null
        val to = Repo.resolvePlace(n.trigger.place, st)
        val toPres = to?.let { pres[it.id] }
        if (to != null && toPres?.state == PState.HERE) {
            Repo.log("route", "«${n.title}»: вы уже ${where(to)} — напоминание не нужно", now)
            markNotified(listOf(n), now, out, silent = true); return null
        }
        if (now > at + 20 * M) {
            Repo.log("route", "«${n.title}»: срок прошёл", now)
            markNotified(listOf(n), now, out, silent = true); return null
        }
        val from = here()
        val est = if (to != null) Travel.estimate(st, from, sig.lat, sig.lon, to) else Travel.Est(30, false, null)
        val leaveAt = at - (est.minutes + st.settings.bufferMin) * M
        if (now < leaveAt - 60_000) return null
        val fromPres = from?.let { pres[it.id] }
        val settled = (fromPres != null && now - fromPres.arrivedAt >= 60_000) ||
            (sig.activity == "still" && now - sig.activityAt >= 2 * M) || sig.activity == "unknown" || now - sig.fixAt > 15 * M
        if (!settled) {
            once("mv${n.id}") { Repo.log("wait", "«${n.title}»: вы в пути — не отвлекаю, напомню, как только остановитесь", now) }
            return null
        }
        val late = ((now - leaveAt) / M).toInt()
        val dest = to?.let { " ${whereTo(it)}" } ?: ""
        val road = "дорога ~${Travel.fmt(est.minutes)}" + if (est.learned) " (по вашим поездкам)" else ""
        val why = if (late >= 3) "Вы опаздываете на ${Travel.fmt(late)} — выходите сейчас$dest, $road"
        else "Пора выходить$dest: $road, будете к ${Fmt.time(at)}"
        return Due(n, why, "route:${n.id}")
    }

    private fun markNotified(tasks: List<Task>, now: Long, out: Out, silent: Boolean = false) {
        val ids = tasks.map { it.id }.toSet()
        Repo.update { s ->
            s.copy(tasks = s.tasks.map { t ->
                if (t.id !in ids) t else {
                    val nx = Recur.next(t, now)
                    if (nx != null) nx.copy(notifiedAt = if (silent) t.notifiedAt else now, snoozeUntil = null)
                    else t.copy(status = Status.NOTIFIED, notifiedAt = if (silent) t.notifiedAt else now, snoozeUntil = null)
                }
            })
        }
        Repo.s.tasks.filter { it.id in ids && it.status == Status.ACTIVE }.forEach { out.reschedule(it) }
    }

    private fun fireLeave(p: Place, now: Long, out: Out, pr: Pres) {
        pr.leaveFired = true
        val st = Repo.s
        val list = st.tasks.filter {
            it.status == Status.ACTIVE && it.trigger.type == TriggerType.LEAVE && Repo.resolvePlace(it.trigger.place, st)?.id == p.id &&
                (it.trigger.notBefore == null || now >= it.trigger.notBefore)
        }
        if (list.isEmpty()) return
        markNotified(list, now, out)
        Repo.log("notify", "При выходе: " + list.joinToString(", ") { "«${it.title}»" }, now)
        out.notify(Notif(p.id, list, "Вы выходите: ${p.name.lowercase()}", leaving = true))
    }

    private inline fun once(key: String, f: () -> Unit) { if (onceLogged.add(key)) f(); if (onceLogged.size > 500) onceLogged.clear() }

    fun where(p: Place) = when (p.kind) {
        app.pomnyu.data.PlaceKind.HOME -> "дома"
        app.pomnyu.data.PlaceKind.WORK -> "на работе"
        else -> "в месте «${p.name}»"
    }

    fun whereTo(p: Place) = when (p.kind) {
        app.pomnyu.data.PlaceKind.HOME -> "домой"
        app.pomnyu.data.PlaceKind.WORK -> "на работу"
        else -> "в «${p.name}»"
    }
}

/** Повторы: следующее срабатывание после уведомления. */
object Recur {
    fun next(t: Task, now: Long, z: ZoneId = ZoneId.systemDefault()): Task? {
        if (t.repeat == Repeat.NONE) return null
        val tr = t.trigger
        fun step(ms: Long): Long {
            var d = LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), z)
            do {
                d = when (t.repeat) { Repeat.WEEKLY -> d.plusWeeks(1); else -> d.plusDays(1) }
            } while (t.repeat == Repeat.WEEKDAYS && (d.dayOfWeek == DayOfWeek.SATURDAY || d.dayOfWeek == DayOfWeek.SUNDAY))
            return d.atZone(z).toInstant().toEpochMilli()
        }
        return when (tr.type) {
            TriggerType.TIME, TriggerType.ROUTE -> {
                var at = tr.at ?: return null
                while (at <= now) at = step(at)
                t.copy(trigger = tr.copy(at = at), status = Status.ACTIVE,
                    day = Instant.ofEpochMilli(at).atZone(z).toLocalDate().toEpochDay())
            }
            else -> if (t.repeat == Repeat.EVERY_TIME) {
                // «каждый раз»: снова ждёт следующего прихода
                t.copy(trigger = tr.copy(notBefore = now + 5 * 60_000), status = Status.ACTIVE)
            } else {
                // по месту: снова активна со следующего дня
                val start = Instant.ofEpochMilli(now).atZone(z).toLocalDate().plusDays(1).atStartOfDay(z).toInstant().toEpochMilli()
                t.copy(trigger = tr.copy(notBefore = start), status = Status.ACTIVE)
            }
        }
    }
}
