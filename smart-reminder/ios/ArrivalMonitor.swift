import CoreLocation
import UserNotifications
import AppIntents

/// «Помню» на iOS.
///
/// iOS не даёт приложению следить за Wi-Fi в фоне, зато мониторинг регионов (геозон)
/// будит приложение даже после закрытия. Минуту ожидания делаем отложенным уведомлением,
/// которое отменяется, если человек ушёл раньше.
/// Wi-Fi подключаем через «Команды»: автоматизация «При подключении к Home_5G» → действие «Я дома» (ниже).
@MainActor
final class ArrivalMonitor {
    static let shared = ArrivalMonitor()
    private var monitor: CLMonitor?          // iOS 17+; до 20 зон на приложение
    private let center = UNUserNotificationCenter.current()

    func start(places: [Place]) async {
        let m = await CLMonitor("pomnyu")
        monitor = m
        for p in places {
            let region = CLMonitor.CircularGeographicCondition(center: p.coordinate, radius: 120)
            await m.add(region, identifier: p.id, assuming: .unsatisfied)
        }
        registerCategories()
        for try await event in await m.events {
            switch event.state {
            case .satisfied:   await didEnter(event.identifier, source: .gps)
            case .unsatisfied: await didExit(event.identifier)
            default: break
            }
        }
    }

    enum Source { case gps, wifi }

    /// Вход в место: ставим уведомление на +60 с (Wi-Fi уже подтвердил — можно на +30 с).
    func didEnter(_ placeId: String, source: Source) async {
        let store = NoteStore.shared
        guard !store.quietHours(), !store.recentlyNotified(placeId, within: 600) else { return }
        var notes = store.pending(arriveAt: placeId)
        notes += store.routineSoon(placeId, within: 15 * 60)   // «перед прогулкой» — в то же уведомление
        guard !notes.isEmpty else { return }

        let c = UNMutableNotificationContent()
        c.title = notes.count == 1 ? notes[0].title : "Не забудьте (\(notes.count))"
        c.body = notes.flatMap(\.items).joined(separator: " · ")
        c.categoryIdentifier = "ARRIVAL"
        c.interruptionLevel = .timeSensitive
        c.userInfo = ["ids": notes.map(\.id)]
        let delay: TimeInterval = source == .wifi ? 30 : 60
        try? await center.add(UNNotificationRequest(
            identifier: "arrive-\(placeId)", content: c,
            trigger: UNTimeIntervalNotificationTrigger(timeInterval: delay, repeats: false)))
        store.markScheduled(notes, placeId: placeId)
    }

    /// Ушли раньше минуты — отменяем; плюс показываем заметки «при выходе».
    func didExit(_ placeId: String) async {
        center.removePendingNotificationRequests(withIdentifiers: ["arrive-\(placeId)"])
        NoteStore.shared.unmarkScheduled(placeId: placeId)
        let leave = NoteStore.shared.pending(leaveFrom: placeId)
        guard !leave.isEmpty else { return }
        let c = UNMutableNotificationContent()
        c.title = "Выходите? Возьмите:"
        c.body = leave.map(\.title).joined(separator: " · ")
        c.categoryIdentifier = "LEAVE"
        try? await center.add(UNNotificationRequest(identifier: "leave-\(placeId)", content: c, trigger: nil))
    }

    private func registerCategories() {
        let done = UNNotificationAction(identifier: "done", title: "Готово")
        let snooze = UNNotificationAction(identifier: "snooze", title: "Через 10 мин")
        let onLeave = UNNotificationAction(identifier: "on_leave", title: "При выходе")
        center.setNotificationCategories([
            UNNotificationCategory(identifier: "ARRIVAL", actions: [done, snooze, onLeave], intentIdentifiers: []),
            UNNotificationCategory(identifier: "LEAVE", actions: [done], intentIdentifiers: [])
        ])
    }
}

/// Действие для «Команд»: пользователь один раз создаёт автоматизацию
/// «Когда iPhone подключается к Wi-Fi Home_5G → Помню: Я дома» и выключает «Спрашивать перед запуском».
struct ImHomeIntent: AppIntent {
    static var title: LocalizedStringResource = "Я дома"
    static var openAppWhenRun = false

    @Parameter(title: "Место", default: "home") var placeId: String

    @MainActor
    func perform() async throws -> some IntentResult {
        await ArrivalMonitor.shared.didEnter(placeId, source: .wifi)
        return .result()
    }
}
