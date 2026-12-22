package app.pomnyu

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Одно уведомление со всем списком (InboxStyle) и тремя кнопками:
 * «Готово», «Через 10 мин», «При выходе» — последняя переносит список на момент выхода из дома.
 */
object Notifier {
    private const val CHANNEL = "smart"

    fun createChannel(ctx: Context) {
        val ch = NotificationChannel(CHANNEL, "Умные напоминания", NotificationManager.IMPORTANCE_HIGH)
            .apply { description = "По приходу, уходу и времени" }
        ctx.getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
    }

    fun show(ctx: Context, notes: List<Note>, reason: String, leaving: Boolean = false) {
        val ids = notes.map { it.id }.toLongArray()
        val items = notes.flatMap { it.items }
        val title = if (notes.size == 1) notes[0].title else "Не забудьте: " + notes.joinToString(" и ") { it.title.lowercase() }

        val style = NotificationCompat.InboxStyle().setSummaryText(reason)
        items.take(7).forEach { style.addLine("• $it") }
        if (items.size > 7) style.addLine("и ещё ${items.size - 7}")

        val b = NotificationCompat.Builder(ctx, CHANNEL)
            .setSmallIcon(R.drawable.ic_pomnyu)
            .setContentTitle(title)
            .setContentText(items.joinToString(" · ").ifEmpty { reason })
            .setStyle(style)
            .setCategory(NotificationCompat.CATEGORY_REMINDER)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setContentIntent(openApp(ctx, ids))
            .addAction(0, "Готово", action(ctx, "done", ids))
            .addAction(0, "Через 10 мин", action(ctx, "snooze", ids))
        if (!leaving) b.addAction(0, "При выходе", action(ctx, "on_leave", ids))

        NotificationManagerCompat.from(ctx).notify(ids.first().toInt(), b.build())
    }

    private fun action(ctx: Context, what: String, ids: LongArray) = PendingIntent.getBroadcast(
        ctx, (what + ids.joinToString()).hashCode(),
        Intent(ctx, NotificationActionReceiver::class.java).putExtra("what", what).putExtra("ids", ids),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun openApp(ctx: Context, ids: LongArray) = PendingIntent.getActivity(
        ctx, ids.first().toInt(),
        Intent(ctx, MainActivity::class.java).putExtra("open_notes", ids),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )
}

class NotificationActionReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val ids = intent.getLongArrayExtra("ids") ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            val notes = PomnyuDb.get(ctx).notes()
            when (intent.getStringExtra("what")) {
                "done" -> ids.forEach { notes.markDone(it) }
                "snooze" -> ids.forEach { notes.snooze(it, System.currentTimeMillis() + 10 * 60_000) }.also { TimeAlarms.schedule(ctx) }
                "on_leave" -> ids.forEach { notes.convertToLeave(it) }
            }
            // Ответы пользователя — обучающие данные: часто «Через 10 мин» → увеличить задержку для этого места
            Feedback.record(ctx, ids, intent.getStringExtra("what"))
            NotificationManagerCompat.from(ctx).cancel(ids.first().toInt())
            pending.finish()
        }
    }
}
