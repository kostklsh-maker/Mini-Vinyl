package app.pomnyu

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingEvent
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices

/**
 * Места пользователя («Дом», «Работа», «Магазин»…) как геозоны Google Play Services.
 *
 * Главное: переход DWELL с loiteringDelay = 60 с. Система сама дожидается, пока человек
 * пробудет внутри зоны минуту, и только тогда будит приложение, — именно «через минуту
 * после прихода», без собственного таймера и без постоянного GPS.
 */
data class Place(
    val id: String,
    val name: String,
    val lat: Double,
    val lng: Double,
    val radiusM: Float = 120f,   // меньше 100 м в городе даёт ложные срабатывания
    val ssid: String? = null     // домашняя/рабочая сеть — второй, более точный сигнал
)

object Places {

    private fun pendingIntent(ctx: Context): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, 0, Intent(ctx, GeofenceReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE // MUTABLE обязателен: система дописывает событие
        )

    @SuppressLint("MissingPermission") // разрешения запрашиваются на экране онбординга
    fun register(ctx: Context, places: List<Place>) {
        if (places.isEmpty()) return
        val fences = places.map { p ->
            Geofence.Builder()
                .setRequestId(p.id)
                .setCircularRegion(p.lat, p.lng, p.radiusM)
                .setTransitionTypes(
                    Geofence.GEOFENCE_TRANSITION_ENTER or   // «похоже, подходим» — можно подготовиться
                    Geofence.GEOFENCE_TRANSITION_DWELL or   // «пробыл минуту» — время напоминать
                    Geofence.GEOFENCE_TRANSITION_EXIT       // «ушёл» — напоминания «при выходе»
                )
                .setLoiteringDelay(60_000)
                .setNotificationResponsiveness(30_000)      // экономим батарею: задержка до 30 с допустима
                .setExpirationDuration(Geofence.NEVER_EXPIRE)
                .build()
        }
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(0) // если человек уже дома в момент создания — не напоминать сразу
            .addGeofences(fences)
            .build()
        LocationServices.getGeofencingClient(ctx).addGeofences(request, pendingIntent(ctx))
    }
}

/** Сюда система присылает события геозон, даже если приложение закрыто. */
class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val ev = GeofencingEvent.fromIntent(intent) ?: return
        if (ev.hasError()) return
        val accuracy = ev.triggeringLocation?.accuracy ?: 100f
        val signal = when (ev.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> Signal.GpsEnter(accuracy)
            Geofence.GEOFENCE_TRANSITION_DWELL -> Signal.GpsDwell(accuracy)
            Geofence.GEOFENCE_TRANSITION_EXIT -> Signal.GpsExit
            else -> return
        }
        ev.triggeringGeofences?.forEach { fence ->
            // Тяжёлую работу (база, решение, уведомление) отдаём WorkManager — у ресивера ~10 с
            DecisionWorker.enqueue(ctx, fence.requestId, signal)
        }
    }
}
