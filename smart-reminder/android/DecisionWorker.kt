package app.pomnyu

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.Calendar
import java.util.concurrent.TimeUnit

/** Сигналы, из которых складывается «я в этом месте». */
sealed class Signal(val key: String) {
    class GpsEnter(val accuracy: Float) : Signal("gps_enter")
    class GpsDwell(val accuracy: Float) : Signal("gps_dwell")
    object GpsExit : Signal("gps_exit")
    class WifiConnected(val ssid: String) : Signal("wifi")
}

/**
 * Решает, показывать ли напоминание. Это порт demo/engine.js:
 *   уверенность → подтверждение → минута на месте → анти-спам → одно уведомление.
 */
class DecisionWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {

    companion object {
        private const val CONFIRM = 0.75
        private const val COOLDOWN_MS = 10 * 60_000L
        private const val DWELL_MS = 60_000L
        private const val LEAVE_HYSTERESIS_MS = 2 * 60_000L

        fun enqueue(ctx: Context, placeId: String, s: Signal, delayMs: Long = 0) {
            val data = Data.Builder().putString("place", placeId).putString("signal", s.key)
                .apply {
                    if (s is Signal.GpsEnter) putFloat("acc", s.accuracy)
                    if (s is Signal.GpsDwell) putFloat("acc", s.accuracy)
                    if (s is Signal.WifiConnected) putString("ssid", s.ssid)
                }.build()
            val req = OneTimeWorkRequestBuilder<DecisionWorker>()
                .setInputData(data)
                .setInitialDelay(delayMs, TimeUnit.MILLISECONDS)
                .build()
            // Одна очередь на место: Wi-Fi и GPS, пришедшие почти одновременно, не дадут двух уведомлений
            WorkManager.getInstance(ctx).enqueueUniqueWork("place-$placeId-${s.key}", ExistingWorkPolicy.REPLACE, req)
        }
    }

    override suspend fun doWork(): Result {
        val placeId = inputData.getString("place") ?: return Result.success()
        val db = PomnyuDb.get(applicationContext)
        val presence = db.presence().get(placeId) ?: Presence(placeId)
        val now = System.currentTimeMillis()

        when (inputData.getString("signal")) {
            "gps_enter" -> presence.gpsConf = gpsConf(inputData.getFloat("acc", 100f))
            "gps_dwell" -> { presence.gpsConf = gpsConf(inputData.getFloat("acc", 100f)); presence.gpsDwellAt = now }
            "wifi" -> presence.wifiConf = 0.95
            "gps_exit" -> {
                presence.gpsConf = 0.0
                // Wi-Fi ещё держится? Значит, GPS «уплыл», а человек дома
                val ssid = WifiWatcher.currentSsid(applicationContext)
                if (ssid != null && ssid == db.places().get(placeId)?.ssid) presence.wifiConf = 0.95 else presence.wifiConf = 0.0
            }
        }

        val conf = combine(presence.gpsConf, presence.wifiConf, Activity.current(applicationContext))
        val wasHere = presence.state == State.HERE

        if (conf >= CONFIRM || (presence.gpsDwellAt != null && conf >= 0.5)) {
            if (!wasHere) { presence.state = State.HERE; presence.arrivedAt = now }
        } else if (conf == 0.0 && wasHere) {
            presence.state = State.LEAVING; presence.leftAt = now
            fireLeave(db, placeId, now)                               // «взять зонт» — сразу, на пороге
            enqueue(applicationContext, placeId, Signal.GpsExit, LEAVE_HYSTERESIS_MS) // перепроверим через 2 мин
        } else if (presence.state == State.LEAVING && now - (presence.leftAt ?: now) >= LEAVE_HYSTERESIS_MS) {
            presence.state = State.AWAY; presence.gpsDwellAt = null
        }
        db.presence().put(presence)

        if (presence.state == State.HERE) {
            val waited = now - (presence.arrivedAt ?: now)
            if (waited < DWELL_MS) {
                // Пришли по Wi-Fi раньше, чем GPS-DWELL: досчитаем минуту сами
                enqueue(applicationContext, placeId, Signal.WifiConnected("recheck"), DWELL_MS - waited)
            } else fireArrive(db, placeId, presence.arrivedAt!!, now)
        }
        return Result.success()
    }

    private fun gpsConf(acc: Float) = when { acc <= 30 -> 0.8; acc <= 100 -> 0.6; else -> 0.35 }

    private fun combine(gps: Double, wifi: Double, act: Activity): Double {
        var c = maxOf(gps, wifi)
        if (gps > 0 && wifi > 0) c = 0.99
        if (act == Activity.IN_VEHICLE) c *= 0.4   // проезжаем мимо дома на машине — не считается
        return c
    }

    private suspend fun fireArrive(db: PomnyuDb, placeId: String, arrivedAt: Long, now: Long) {
        // Только заметки, созданные ДО прихода: новая заметка «когда приду домой», надиктованная дома, ждёт следующего прихода
        val due = db.notes().activeArrive(placeId).filter { it.createdAt < arrivedAt && (it.notBefore ?: 0) <= now }.toMutableList()
        if (due.isEmpty()) return
        if (quietHours(now)) { enqueueMorning(placeId); return }
        val last = db.presence().lastNotified(placeId) ?: 0
        if (now - last < COOLDOWN_MS) { enqueue(applicationContext, placeId, Signal.WifiConnected("recheck"), COOLDOWN_MS - (now - last)); return }

        // Подтягиваем «перед прогулкой», если она в ближайшие 15 минут: одно уведомление вместо двух
        Routine.next(db, now)?.let { walkAt -> if (walkAt - now in 0..15 * 60_000L) due += db.notes().activeRoutine(placeId) }

        db.presence().setLastNotified(placeId, now)
        due.forEach { db.notes().markNotified(it.id, now) }
        Notifier.show(applicationContext, due, reason = "Вы ${db.places().get(placeId)?.where ?: "на месте"}")
    }

    private suspend fun fireLeave(db: PomnyuDb, placeId: String, now: Long) {
        val due = db.notes().activeLeave(placeId).filter { (it.notBefore ?: 0) <= now }
        if (due.isEmpty()) return
        due.forEach { db.notes().markNotified(it.id, now) }
        Notifier.show(applicationContext, due, reason = "Вы выходите", leaving = true)
    }

    private fun quietHours(now: Long): Boolean {
        val h = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        return h >= 23 || h < 7
    }

    private fun enqueueMorning(placeId: String) {
        val c = Calendar.getInstance().apply {
            if (get(Calendar.HOUR_OF_DAY) >= 7) add(Calendar.DAY_OF_YEAR, 1)
            set(Calendar.HOUR_OF_DAY, 7); set(Calendar.MINUTE, 0)
        }
        enqueue(applicationContext, placeId, Signal.WifiConnected("recheck"), c.timeInMillis - System.currentTimeMillis())
    }
}

enum class State { AWAY, HERE, LEAVING }

/** Состояние присутствия хранится в Room, потому что воркер каждый раз запускается «с нуля». */
data class Presence(
    val placeId: String,
    var state: State = State.AWAY,
    var gpsConf: Double = 0.0,
    var wifiConf: Double = 0.0,
    var arrivedAt: Long? = null,
    var leftAt: Long? = null,
    var gpsDwellAt: Long? = null
)
