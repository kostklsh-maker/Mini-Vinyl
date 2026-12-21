package app.pomnyu.sense

import android.Manifest
import android.annotation.SuppressLint
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.pomnyu.data.Repo
import app.pomnyu.data.Status
import app.pomnyu.data.TriggerType
import app.pomnyu.logic.Engine
import app.pomnyu.logic.Geo
import app.pomnyu.notify.Alarms
import app.pomnyu.notify.Notifier
import com.google.android.gms.location.ActivityRecognition
import com.google.android.gms.location.ActivityRecognitionResult
import com.google.android.gms.location.DetectedActivity
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationCallback
import com.google.android.gms.location.LocationRequest
import com.google.android.gms.location.LocationResult
import com.google.android.gms.location.LocationServices
import com.google.android.gms.location.Priority
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * Фоновая служба: держит определение места включённым и раз в 15 секунд спрашивает движок, пора ли напомнить.
 * Источники: GPS/сеть (Fused Location), Wi-Fi (имя сети), датчик движения (Activity Recognition), геозоны как запасной будильник.
 * Частота GPS подстраивается: рядом с местами и при приходе/уходе — часто и точно, дома в покое — редко и экономно.
 */
class TrackerService : Service() {

    companion object {
        @Volatile var running = false
        private const val ACT_TICK = "tick"

        fun start(ctx: Context) {
            Repo.init(ctx)
            if (!Repo.s.settings.tracking || !hasLocation(ctx)) return
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, TrackerService::class.java))
            } catch (e: Exception) {
                Repo.log("error", "Не удалось запустить фоновую службу: ${e.javaClass.simpleName}")
            }
        }

        fun stop(ctx: Context) = ctx.stopService(Intent(ctx, TrackerService::class.java))

        /** Разбудить: пересчитать сейчас (после действия в уведомлении, будильника, геозоны). */
        fun poke(ctx: Context, fromAlarm: Boolean = false) {
            if (running) {
                ctx.startService(Intent(ctx, TrackerService::class.java).setAction(ACT_TICK))
            } else start(ctx)
        }

        fun hasLocation(ctx: Context) =
            ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

        fun has(ctx: Context, p: String) = ContextCompat.checkSelfPermission(ctx, p) == PackageManager.PERMISSION_GRANTED
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val fused by lazy { LocationServices.getFusedLocationProviderClient(this) }
    private var mode = -1
    private var netCb: ConnectivityManager.NetworkCallback? = null
    private var lastText = ""
    private var lastWeather = 0L
    private var lastFix: Location? = null
    private var placesHash = 0

    private val out = object : Engine.Out {
        override fun notify(n: Engine.Notif) = Notifier.show(this@TrackerService, n)
        override fun reschedule(t: app.pomnyu.data.Task) = Alarms.schedule(this@TrackerService, t)
    }

    private val locCb = object : LocationCallback() {
        override fun onLocationResult(r: LocationResult) {
            val l = r.lastLocation ?: return
            Engine.onLocation(l.latitude, l.longitude, if (l.hasAccuracy()) l.accuracy else 100f, System.currentTimeMillis())
            inferMotion(l)
            lastFix = l
            tick()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        Repo.init(this)
        Notifier.channels(this)
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0
        try {
            ServiceCompat.startForeground(this, Notifier.TRACK_ID, Notifier.tracking(this, "Слежу за местом и временем"), type)
        } catch (e: Exception) {
            Repo.log("error", "Android не дал запустить фоновую службу: ${e.javaClass.simpleName}")
            stopSelf(); return
        }
        running = true
        restorePresence()
        Repo.log("service", "Фоновая служба запущена")
        startWifi()
        startActivity()
        syncGeofences()
        setMode(1)
        Alarms.scheduleAll(this)
        scope.launch {
            while (isActive) {
                tick()
                delay(15_000)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACT_TICK) tick()
        return START_STICKY
    }

    override fun onDestroy() {
        running = false
        savePresence()
        scope.cancel()
        runCatching { fused.removeLocationUpdates(locCb) }
        netCb?.let { runCatching { getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(it) } }
        super.onDestroy()
    }

    private fun tick() {
        if (!running) return
        val ph = Repo.s.places.hashCode()
        if (ph != placesHash) { placesHash = ph; syncGeofences(); Engine.invalidate() }
        Engine.tick(out)
        adaptMode()
        updateText()
        savePresence()
        weather()
    }

    // ---------- частота GPS ----------

    private fun adaptMode() {
        val now = System.currentTimeMillis()
        val st = Repo.s
        val s = Engine.sig
        val busy = Engine.pres.values.any { it.state == Engine.PState.ARRIVING || it.state == Engine.PState.LEAVING }
        val moving = s.activity in setOf("walking", "running", "bicycle", "vehicle")
        val near = s.lat != null && st.places.any { Geo.dist(s.lat, s.lon!!, it.lat, it.lon) < it.radius + 500 }
        val routeSoon = st.tasks.any { it.status == Status.ACTIVE && it.trigger.type == TriggerType.ROUTE && (it.trigger.at ?: 0) - now in 0..(3 * 3600_000L) }
        val m = when {
            busy || (near && moving) -> 3                 // точно, каждые 10 с
            moving || routeSoon -> 2                      // каждые 30 с
            Engine.here() != null -> 0                    // на месте: редко
            else -> 1
        }
        setMode(m)
    }

    @SuppressLint("MissingPermission")
    private fun setMode(m: Int) {
        if (m == mode || !hasLocation(this)) return
        mode = m
        val req = when (m) {
            3 -> LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 10_000).setMinUpdateIntervalMillis(5_000).build()
            2 -> LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 30_000).setMinUpdateIntervalMillis(15_000).build()
            1 -> LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 60_000).setMinUpdateIntervalMillis(30_000).build()
            else -> LocationRequest.Builder(Priority.PRIORITY_BALANCED_POWER_ACCURACY, 180_000).setMinUpdateIntervalMillis(60_000).setMinUpdateDistanceMeters(25f).build()
        }
        runCatching {
            fused.removeLocationUpdates(locCb)
            fused.requestLocationUpdates(req, locCb, Looper.getMainLooper())
        }.onFailure { Repo.log("error", "GPS: ${it.javaClass.simpleName}") }
    }

    /** Если датчика движения нет или он молчит — оцениваем движение по скорости GPS. */
    private fun inferMotion(l: Location) {
        val now = System.currentTimeMillis()
        if (now - Engine.sig.activityAt < 3 * 60_000 && Engine.sig.activity != "unknown") return
        val prev = lastFix
        val speed = when {
            l.hasSpeed() -> l.speed
            prev != null && l.time > prev.time -> l.distanceTo(prev) / ((l.time - prev.time) / 1000f)
            else -> return
        }
        val a = when { speed < 0.4f -> "still"; speed < 2.5f -> "walking"; speed < 6f -> "bicycle"; else -> "vehicle" }
        if (a != Engine.sig.activity) Engine.sig = Engine.sig.copy(activity = a, activityAt = now - 3 * 60_000 + 30_000)
    }

    // ---------- Wi-Fi ----------

    private fun startWifi() {
        val cm = getSystemService(ConnectivityManager::class.java)
        val req = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
        val cb = if (Build.VERSION.SDK_INT >= 31) object : ConnectivityManager.NetworkCallback(FLAG_INCLUDE_LOCATION_INFO) {
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = wifi((c.transportInfo as? WifiInfo)?.ssid)
            override fun onLost(n: Network) = wifi(null)
        } else object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(n: Network, c: NetworkCapabilities) = wifi(legacySsid())
            override fun onLost(n: Network) = wifi(null)
        }
        runCatching { cm.registerNetworkCallback(req, cb); netCb = cb }
    }

    @Suppress("DEPRECATION")
    private fun legacySsid(): String? = runCatching { getSystemService(WifiManager::class.java).connectionInfo?.ssid }.getOrNull()

    private fun wifi(raw: String?) {
        val ssid = raw?.trim('"')?.takeUnless { it.isBlank() || it == "<unknown ssid>" || it == WifiManager.UNKNOWN_SSID }
        scope.launch { Engine.onWifi(ssid); tick() }
    }

    // ---------- движение ----------

    @SuppressLint("MissingPermission")
    private fun startActivity() {
        if (Build.VERSION.SDK_INT >= 29 && !has(this, Manifest.permission.ACTIVITY_RECOGNITION)) return
        val pi = PendingIntent.getBroadcast(this, 7, Intent(this, SenseReceiver::class.java).setAction(SenseReceiver.ACTIVITY),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
        runCatching { ActivityRecognition.getClient(this).requestActivityUpdates(20_000, pi) }
    }

    // ---------- геозоны: будят приложение, даже если Android его выгрузил ----------

    @SuppressLint("MissingPermission")
    private fun syncGeofences() {
        if (!has(this, Manifest.permission.ACCESS_FINE_LOCATION)) return
        val client = LocationServices.getGeofencingClient(this)
        val pi = PendingIntent.getBroadcast(this, 8, Intent(this, SenseReceiver::class.java).setAction(SenseReceiver.GEOFENCE),
            PendingIntent.FLAG_UPDATE_CURRENT or (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0))
        val places = Repo.s.places.take(90)
        runCatching {
            client.removeGeofences(pi).addOnCompleteListener {
                if (places.isEmpty()) return@addOnCompleteListener
                val req = GeofencingRequest.Builder()
                    .setInitialTrigger(0)
                    .addGeofences(places.map {
                        Geofence.Builder().setRequestId(it.id).setCircularRegion(it.lat, it.lon, maxOf(100f, it.radius.toFloat()))
                            .setExpirationDuration(Geofence.NEVER_EXPIRE)
                            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
                            .setNotificationResponsiveness(30_000).build()
                    }).build()
                runCatching { client.addGeofences(req, pi) }
            }
        }
    }

    // ---------- погода (для «синтезатор — если нет дождя») ----------

    private fun weather() {
        val now = System.currentTimeMillis()
        val s = Engine.sig
        if (!Repo.s.settings.weather || s.lat == null || now - lastWeather < 30 * 60_000) return
        lastWeather = now
        // координаты округляются до ~1 км: точное место сервису погоды не нужно
        val lat = "%.2f".format(java.util.Locale.US, s.lat); val lon = "%.2f".format(java.util.Locale.US, s.lon)
        scope.launch(Dispatchers.IO) {
            runCatching {
                val c = URL("https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=precipitation,weather_code").openConnection() as HttpURLConnection
                c.connectTimeout = 8000; c.readTimeout = 8000
                val j = JSONObject(c.inputStream.bufferedReader().readText()).getJSONObject("current")
                val code = j.optInt("weather_code"); val pr = j.optDouble("precipitation", 0.0)
                val rain = pr > 0.05 || code in 51..67 || code in 80..82 || code in 95..99
                if (Engine.rain != rain) Repo.log("weather", if (rain) "Погода: идёт дождь" else "Погода: без дождя")
                Engine.rain = rain
            }
        }
    }

    // ---------- постоянное уведомление ----------

    private fun updateText() {
        val st = Repo.s
        val here = Engine.here()
        val waiting = st.tasks.count { it.status == Status.ACTIVE && it.trigger.type in setOf(TriggerType.ARRIVE, TriggerType.LEAVE, TriggerType.ROUTINE) }
        val route = st.tasks.filter { it.status == Status.ACTIVE && it.trigger.type == TriggerType.ROUTE && it.trigger.at != null }.minByOrNull { it.trigger.at!! }
        val parts = mutableListOf<String>()
        parts += here?.let { Engine.where(it).replaceFirstChar { c -> c.uppercase() } } ?: (if (Engine.sig.activity == "vehicle") "В пути" else "Вне мест")
        if (route != null) parts += "к ${app.pomnyu.logic.Fmt.time(route.trigger.at!!)}: ${route.title}"
        else if (waiting > 0) parts += "ждут места: $waiting"
        val text = parts.joinToString(" · ")
        if (text != lastText) {
            lastText = text
            runCatching { NotificationManagerCompat.from(this).notify(Notifier.TRACK_ID, Notifier.tracking(this, text)) }
        }
    }

    // ---------- состояние «где я» переживает перезапуск службы ----------

    private fun savePresence() {
        val o = JSONObject()
        Engine.pres.forEach { (k, p) -> o.put(k, JSONObject().put("s", p.state.name).put("a", p.arrivedAt).put("c", p.conf)) }
        o.put("_t", System.currentTimeMillis())
        getSharedPreferences("pres", MODE_PRIVATE).edit().putString("p", o.toString()).apply()
    }

    private fun restorePresence() {
        val raw = getSharedPreferences("pres", MODE_PRIVATE).getString("p", null) ?: return
        runCatching {
            val o = JSONObject(raw)
            if (System.currentTimeMillis() - o.optLong("_t") > 30 * 60_000) return
            for (k in o.keys()) {
                if (k == "_t") continue
                val j = o.getJSONObject(k)
                val st = Engine.PState.valueOf(j.getString("s"))
                if (st != Engine.PState.HERE) continue
                Engine.pres[k] = Engine.Pres().apply { state = st; arrivedAt = j.getLong("a"); since = arrivedAt; conf = j.optDouble("c") }
            }
        }
    }
}

/** Датчик движения и геозоны. */
class SenseReceiver : BroadcastReceiver() {
    companion object {
        const val ACTIVITY = "app.pomnyu.ACTIVITY"
        const val GEOFENCE = "app.pomnyu.GEOFENCE"
    }

    override fun onReceive(ctx: Context, i: Intent) {
        Repo.init(ctx)
        when (i.action) {
            ACTIVITY -> {
                val r = ActivityRecognitionResult.extractResult(i) ?: return
                val a = r.mostProbableActivity
                if (a.confidence < 50) return
                val name = when (a.type) {
                    DetectedActivity.STILL -> "still"; DetectedActivity.WALKING, DetectedActivity.ON_FOOT -> "walking"
                    DetectedActivity.RUNNING -> "running"; DetectedActivity.ON_BICYCLE -> "bicycle"
                    DetectedActivity.IN_VEHICLE -> "vehicle"; DetectedActivity.TILTING -> return
                    else -> "unknown"
                }
                Engine.onActivity(name, System.currentTimeMillis())
                if (TrackerService.running) TrackerService.poke(ctx)
            }
            GEOFENCE -> {
                Repo.log("geofence", "Геозона: сигнал от Android")
                TrackerService.poke(ctx)
            }
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, i: Intent) {
        Repo.init(ctx)
        Notifier.channels(ctx)
        Alarms.scheduleAll(ctx)
        TrackerService.start(ctx)
    }
}
