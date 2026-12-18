package app.pomnyu

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.wifi.WifiInfo
import android.net.wifi.WifiManager

/**
 * Подключение к домашнему Wi-Fi — самый точный признак «я дома» (уверенность 0,95):
 * GPS в квартире ошибается на 30–150 м, а роутер стоит у вас в комнате.
 *
 * registerNetworkCallback(request, PendingIntent) работает в фоне: система будит
 * WifiReceiver при каждом подключении, даже если приложение выгружено.
 *
 * Ограничения, о которых надо знать:
 *  - имя сети (SSID) отдаётся только при разрешении на точную геолокацию и включённой геолокации;
 *  - о ОТКЛЮЧЕНИИ PendingIntent не сообщает: уход определяем по геозоне EXIT
 *    (или по пропаже Wi-Fi при следующей проверке в DecisionWorker).
 */
object WifiWatcher {

    fun start(ctx: Context) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val request = NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .build()
        val pi = PendingIntent.getBroadcast(
            ctx, 1, Intent(ctx, WifiReceiver::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        cm.registerNetworkCallback(request, pi)
    }

    /** Текущий SSID без кавычек или null. */
    @Suppress("DEPRECATION")
    fun currentSsid(ctx: Context, network: Network? = null): String? {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(network ?: cm.activeNetwork)
        var ssid = (caps?.transportInfo as? WifiInfo)?.ssid
        if (ssid == null || ssid == WifiManager.UNKNOWN_SSID) {
            // На Android 12+ из фонового PendingIntent SSID часто скрыт — запасной путь
            ssid = ctx.applicationContext.getSystemService(WifiManager::class.java).connectionInfo?.ssid
        }
        return ssid?.removeSurrounding("\"")?.takeIf { it != "<unknown ssid>" }
    }
}

class WifiReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        @Suppress("DEPRECATION")
        val network: Network? = intent.getParcelableExtra(ConnectivityManager.EXTRA_NETWORK)
        val ssid = WifiWatcher.currentSsid(ctx, network) ?: return
        val place = PlaceStore.get(ctx).bySsid(ssid) ?: return   // незнакомая сеть — игнорируем
        DecisionWorker.enqueue(ctx, place.id, Signal.WifiConnected(ssid))
    }
}
