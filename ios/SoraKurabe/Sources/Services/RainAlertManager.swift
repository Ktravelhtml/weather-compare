import Foundation
import UserNotifications
import BackgroundTasks
import WidgetKit

/// 雨の降り出し通知 + バックグラウンド更新（BGAppRefreshTask）
public final class RainAlertManager: @unchecked Sendable {
    public static let shared = RainAlertManager()
    public static let taskIdentifier = "app.sorakurabe.raincheck"

    public func registerBackgroundTask() {
        BGTaskScheduler.shared.register(forTaskWithIdentifier: Self.taskIdentifier, using: nil) { task in
            guard let refreshTask = task as? BGAppRefreshTask else {
                task.setTaskCompleted(success: false)
                return
            }
            self.handleAppRefresh(task: refreshTask)
        }
    }

    public func requestPermission() async -> Bool {
        do {
            return try await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge])
        } catch {
            return false
        }
    }

    public func updateSchedule() {
        guard CityPrefs.isRainNotifyEnabled else {
            BGTaskScheduler.shared.cancel(taskRequestWithIdentifier: Self.taskIdentifier)
            return
        }
        let req = BGAppRefreshTaskRequest(identifier: Self.taskIdentifier)
        req.earliestBeginDate = Date(timeIntervalSinceNow: 15 * 60)
        try? BGTaskScheduler.shared.submit(req)
    }

    /// 降り出し（今は雨なし → 30分以内に雨）を探す
    public static func onset(points: [RainPoint], nowIndex: Int) -> RainPoint? {
        let nowMmh = (nowIndex < points.count ? points[nowIndex].mmh : nil) ?? 0
        if nowMmh > 0 { return nil }
        return points.dropFirst(nowIndex + 1).prefix(6).first { ($0.mmh ?? 0) > 0 }
    }

    public func checkAndNotifyIfNeeded() async {
        guard CityPrefs.isRainNotifyEnabled else { return }
        let city = CityPrefs.currentCity()
        guard let nowcast = try? await NowcastRepository.load(city: city),
              let start = Self.onset(points: nowcast.points, nowIndex: nowcast.nowIndex) else {
            return
        }
        if let last = CityPrefs.lastRainNotifiedAt, Date().timeIntervalSince(last) < 90 * 60 {
            return
        }
        let maxRain = nowcast.points.dropFirst(nowcast.nowIndex + 1).compactMap(\.mmh).max() ?? 0
        let content = UNMutableNotificationContent()
        content.title = "\(city.name)で雨が降り出しそうです"
        content.body = "\(start.time.hhmm)ごろから\(strengthText(maxRain))の予報（気象庁ナウキャスト）"
        content.sound = .default

        let req = UNNotificationRequest(identifier: "rain_onset_\(Int(Date().timeIntervalSince1970))", content: content, trigger: nil)
        try? await UNUserNotificationCenter.current().add(req)
        CityPrefs.lastRainNotifiedAt = Date()
    }

    private struct BGTaskBox: @unchecked Sendable {
        let task: BGAppRefreshTask
    }

    private func handleAppRefresh(task: BGAppRefreshTask) {
        updateSchedule()
        let box = BGTaskBox(task: task)
        let work = Task {
            await checkAndNotifyIfNeeded()
            WidgetCenter.shared.reloadAllTimelines()
            box.task.setTaskCompleted(success: true)
        }
        task.expirationHandler = {
            work.cancel()
        }
    }

    private func strengthText(_ mmh: Double) -> String {
        switch mmh {
        case ..<1: return "ごく弱い雨"
        case ..<5: return "弱い雨"
        case ..<10: return "雨"
        case ..<20: return "やや強い雨"
        case ..<30: return "強い雨"
        case ..<50: return "激しい雨"
        default: return "非常に激しい雨"
        }
    }
}
