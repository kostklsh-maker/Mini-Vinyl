package app.pomnyu

import android.app.Application
import app.pomnyu.data.Item
import app.pomnyu.data.Repeat
import app.pomnyu.data.Repo
import app.pomnyu.data.Task
import app.pomnyu.data.Trigger
import app.pomnyu.data.TriggerType
import app.pomnyu.notify.Notifier

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Repo.init(this)
        Notifier.channels(this)
        seed()
    }

    /** Первая заметка — ваш набор для прогулки с собакой: напомнит, когда вернётесь домой после отсутствия от 20 минут. */
    private fun seed() {
        if (Repo.s.nextId > 1) return
        val id = Repo.newId()
        Repo.upsertTask(
            Task(
                id = id, title = "Собраться перед выходом",
                items = listOf("Пакетики", "Питьё", "Синтезатор (если нет дождя)", "Табак", "Зажигалка").map { Item(it) },
                trigger = Trigger(TriggerType.ARRIVE, place = "kind:HOME", dwellSec = 60, minAwayMin = 20),
                repeat = Repeat.EVERY_TIME,
                raw = "Когда приду домой, собраться перед выходом: пакетики, питьё, синтезатор (если нет дождя), табак, зажигалка"
            )
        )
    }
}
