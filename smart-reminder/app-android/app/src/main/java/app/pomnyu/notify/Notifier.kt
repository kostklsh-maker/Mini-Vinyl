package app.pomnyu.notify

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import app.pomnyu.MainActivity
import app.pomnyu.R
import app.pomnyu.data.Repo
import app.pomnyu.data.Status
import app.pomnyu.data.Task
import app.pomnyu.data.TriggerType
import app.pomnyu.logic.Engine
import app.pomnyu.sense.TrackerService

object Notifier {
    const val CH_REMIND = "remind"
    const val CH_ROUTE = "route"
    const val CH_TRACK = "track"
    const val TRACK_ID = 1

    fun channels(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH_REMIND, "Напоминания", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "По месту и времени"
        })
        nm.createNotificationChannel(NotificationChannel(CH_ROUTE, "Пора выходить", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Когда пора выдвигаться в следующую точку"
        })
        nm.createNotificationChannel(NotificationChannel(CH_TRACK, "Фоновая работа", NotificationManager.IMPORTANCE_MIN).apply {
            description = "Постоянное уведомление, без которого Android останавливает определение места"
            setShowBadge(false)
        })
    }

    private fun openApp(ctx: Context) = PendingIntent.getActivity(
        ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    private fun action(ctx: Context, act: String, ids: LongArray, nid: Int, req: Int) = PendingIntent.getBroadcast(
        ctx, req, Intent(ctx, ActionReceiver::class.java).setAction(act).putExtra("ids", ids).putExtra("nid", nid),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
    )

    fun show(ctx: Context, n: Engine.Notif) {
        if (!NotificationManagerCompat.from(ctx).areNotificationsEnabled()) return
        val tasks = n.tasks
        val ids = tasks.map { it.id }.toLongArray()
        val nid = (n.key.hashCode() and 0x7fffffff) % 100000 + 10
        val rain = Engine.rain == true
        val title = if (tasks.size == 1) tasks[0].title else tasks.joinToString(" · ") { it.title }.let { if (it.length > 60) "${tasks.size} напоминания" else it }

        val lines = mutableListOf<String>()
        for (t in tasks) {
            if (tasks.size > 1) lines += t.title
            val items = Weather.filter(t.items.filterNot { it.done }.map { it.text }, rain)
            items.keep.forEach { lines += (if (tasks.size > 1) "  • " else "• ") + it }
            if (items.skip.isNotEmpty()) lines += "не брать: " + items.skip.joinToString(", ") + " — идёт дождь"
            if (t.note.isNotBlank()) lines += t.note
        }
        val short = when {
            n.route -> n.why
            lines.isNotEmpty() -> lines.filter { !it.startsWith("  ") }.joinToString(" · ").removePrefix("• ").replace(" · • ", " · ")
            else -> n.why
        }
        val style = NotificationCompat.InboxStyle().setSummaryText(n.why)
        (if (n.route) listOf(n.why) + lines else lines).take(7).forEach { style.addLine(it) }

        val b = NotificationCompat.Builder(ctx, if (n.route) CH_ROUTE else CH_REMIND)
            .setSmallIcon(R.drawable.ic_stat)
            .setColor(0xFF0E5A57.toInt())
            .setContentTitle(title)
            .setContentText(short)
            .setStyle(if (lines.isEmpty() && !n.route) NotificationCompat.BigTextStyle().bigText(n.why) else style)
            .setContentIntent(openApp(ctx))
            .setAutoCancel(true)
            .setCategory(if (n.route) NotificationCompat.CATEGORY_NAVIGATION else NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(false)
            .addAction(0, "Готово", action(ctx, ActionReceiver.DONE, ids, nid, nid * 4))
            .addAction(0, "Через 10 мин", action(ctx, ActionReceiver.SNOOZE, ids, nid, nid * 4 + 1))
        if (!n.leaving && !n.route && tasks.any { it.trigger.type != TriggerType.LEAVE })
            b.addAction(0, "При выходе", action(ctx, ActionReceiver.ON_LEAVE, ids, nid, nid * 4 + 2))
        try { NotificationManagerCompat.from(ctx).notify(nid, b.build()) } catch (_: SecurityException) {}
    }

    fun tracking(ctx: Context, text: String): android.app.Notification =
        NotificationCompat.Builder(ctx, CH_TRACK)
            .setSmallIcon(R.drawable.ic_stat)
            .setColor(0xFF0E5A57.toInt())
            .setContentTitle("Помню рядом")
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setContentIntent(openApp(ctx))
            .setPriority(NotificationCompat.PRIORITY_MIN)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .build()
}

/** «если нет дождя» / «если дождь» в пунктах списка. */
object Weather {
    private val DRY = Regex("\\s*\\(?\\s*если\\s+(?:нет|не\\s+будет)\\s+дожд[ья]\\s*\\)?", RegexOption.IGNORE_CASE)
    private val WET = Regex("\\s*\\(?\\s*если\\s+(?:будет\\s+|идёт\\s+|идет\\s+)?дожд[ья]?\\s*\\)?", RegexOption.IGNORE_CASE)

    data class Split(val keep: List<String>, val skip: List<String>)

    fun filter(items: List<String>, rain: Boolean): Split {
        val keep = mutableListOf<String>(); val skip = mutableListOf<String>()
        for (it in items) {
            when {
                DRY.containsMatchIn(it) -> if (rain) skip += it.replace(DRY, "").trim() else keep += it.replace(DRY, "").trim()
                WET.containsMatchIn(it) -> if (rain) keep += it.replace(WET, "").trim() else skip += it.replace(WET, "").trim()
                else -> keep += it
            }
        }
        return Split(keep, if (rain) skip else emptyList())
    }
}

class ActionReceiver : BroadcastReceiver() {
    companion object {
        const val DONE = "app.pomnyu.DONE"
        const val SNOOZE = "app.pomnyu.SNOOZE"
        const val ON_LEAVE = "app.pomnyu.ON_LEAVE"
    }

    override fun onReceive(ctx: Context, i: Intent) {
        Repo.init(ctx)
        val ids = i.getLongArrayExtra("ids") ?: return
        val now = System.currentTimeMillis()
        NotificationManagerCompat.from(ctx).cancel(i.getIntExtra("nid", 0))
        for (id in ids) {
            val t = Repo.task(id) ?: continue
            when (i.action) {
                DONE -> Repo.editTask(id) {
                    if (it.status == Status.NOTIFIED) it.copy(status = Status.DONE, doneAt = now) else it
                }
                SNOOZE -> {
                    Repo.editTask(id) { it.copy(status = Status.ACTIVE, snoozeUntil = now + 10 * 60_000) }
                    Alarms.at(ctx, now + 10 * 60_000, id)
                }
                ON_LEAVE -> {
                    val here = Engine.here()
                    val place = here?.id ?: t.trigger.place ?: "kind:HOME"
                    Repo.editTask(id) { it.copy(status = Status.ACTIVE, snoozeUntil = null, trigger = it.trigger.copy(type = TriggerType.LEAVE, place = place, notBefore = null)) }
                }
            }
            Repo.log("action", when (i.action) { DONE -> "«${t.title}»: готово"; SNOOZE -> "«${t.title}»: отложено на 10 минут"; else -> "«${t.title}»: напомню при выходе" }, now)
        }
        TrackerService.poke(ctx)
    }
}

/**
 * Будильники: точное время (TIME), запасной сигнал «пора выходить» (ROUTE) и отложенные.
 * Срабатывание будит сервис, а решение принимает движок — так «пора выходить» учитывает, где вы сейчас.
 */
object Alarms {
    fun at(ctx: Context, at: Long, id: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val pi = PendingIntent.getBroadcast(
            ctx, (id % Int.MAX_VALUE).toInt(), Intent(ctx, AlarmReceiver::class.java).putExtra("id", id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val exact = Build.VERSION.SDK_INT < 31 || am.canScheduleExactAlarms()
        if (exact) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
        else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, pi)
    }

    fun schedule(ctx: Context, t: Task) {
        if (t.status != Status.ACTIVE) return
        val now = System.currentTimeMillis()
        val when_ = when {
            t.snoozeUntil != null -> t.snoozeUntil
            t.trigger.type == TriggerType.TIME -> t.trigger.at
            // для маршрута будим за 2 часа, за час и за 20 минут: точный момент считает движок
            t.trigger.type == TriggerType.ROUTE -> t.trigger.at?.let { at ->
                listOf(at - 120 * 60_000, at - 60 * 60_000, at - 40 * 60_000, at - 20 * 60_000).firstOrNull { it > now + 30_000 }
            }
            t.trigger.notBefore != null -> t.trigger.notBefore
            else -> null
        } ?: return
        if (when_ > now) at(ctx, when_, t.id)
    }

    fun scheduleAll(ctx: Context) { Repo.s.tasks.forEach { schedule(ctx, it) } }
}

class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        Repo.init(ctx)
        TrackerService.poke(ctx, fromAlarm = true)
        // маршрут: следующий запасной будильник
        Repo.task(i.getLongExtra("id", -1))?.let { Alarms.schedule(ctx, it) }
    }
}
