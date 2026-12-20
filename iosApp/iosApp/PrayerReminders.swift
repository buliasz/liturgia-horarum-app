// SPDX-FileCopyrightText: 2026 Bartlomiej Uliasz
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI
import UIKit
import UserNotifications
import sharedKit

/// Prayer reminders: daily local notifications at the times chosen in the settings.
final class PrayerReminders: NSObject, ObservableObject, UNUserNotificationCenterDelegate {
    static let shared = PrayerReminders()

    @Published private(set) var enabled = false
    /// Minutes after midnight of the chosen reminders; a prayer without a reminder is missing.
    @Published private(set) var times: [PrayerReminder: Int] = [:]
    /// The user blocked the notifications of the app.
    @Published private(set) var blocked = false
    /// Called when the app is opened from a reminder.
    var onOpened: (() -> Void)?

    private let settings = IosSettingsKt.createIosSettings()
    private let center = UNUserNotificationCenter.current()

    private override init() {
        super.init()
        enabled = settings.remindersEnabled
        for reminder in PrayerReminder.entries {
            if let minutes = settings.getReminderMinutes(reminder: reminder) {
                times[reminder] = Int(truncating: minutes)
            }
        }
    }

    /// Called at launch: the delegate must be set before the app finishes launching.
    func start() {
        center.delegate = self
        schedule()
    }

    func setEnabled(_ value: Bool) {
        enabled = value
        settings.remindersEnabled = value
        guard value else { return schedule() }
        center.requestAuthorization(options: [.alert, .sound]) { [weak self] _, _ in
            DispatchQueue.main.async {
                self?.schedule()
                self?.refreshPermission()
            }
        }
    }

    /// `nil` switches the reminder of that prayer off.
    func setTime(_ minutes: Int?, for reminder: PrayerReminder) {
        times[reminder] = minutes
        settings.setReminderMinutes(reminder: reminder, minutes: minutes.map { KotlinInt(int: Int32($0)) })
        schedule()
    }

    func refreshPermission() {
        center.getNotificationSettings { [weak self] current in
            DispatchQueue.main.async { self?.blocked = current.authorizationStatus == .denied }
        }
    }

    private func schedule() {
        center.removePendingNotificationRequests(withIdentifiers: PrayerReminder.entries.map(Self.identifier))
        guard enabled else { return }
        for (reminder, minutes) in times {
            let content = UNMutableNotificationContent()
            // Translated when shown, so it follows a later change of the language.
            content.title = NSString.localizedUserNotificationString(forKey: Self.titleKey(reminder), arguments: nil)
            content.body = NSString.localizedUserNotificationString(forKey: "Time for prayer", arguments: nil)
            content.sound = .default
            let trigger = UNCalendarNotificationTrigger(
                dateMatching: DateComponents(hour: minutes / 60, minute: minutes % 60), repeats: true
            )
            center.add(UNNotificationRequest(identifier: Self.identifier(reminder), content: content, trigger: trigger))
        }
    }

    private static func identifier(_ reminder: PrayerReminder) -> String { "reminder.\(reminder.id)" }

    /// Key of the prayer's name in Localizable.strings.
    static func titleKey(_ reminder: PrayerReminder) -> String {
        switch reminder {
        case .officeOfReadings: return "Office of Readings"
        case .morningPrayer: return "Morning Prayer"
        case .daytimePrayer: return "Daytime Prayer"
        case .eveningPrayer: return "Evening Prayer"
        default: return "Night Prayer"
        }
    }

    // MARK: UNUserNotificationCenterDelegate

    /// Reminders are shown also while the app is open.
    func userNotificationCenter(
        _ center: UNUserNotificationCenter, willPresent notification: UNNotification,
        withCompletionHandler completionHandler: @escaping (UNNotificationPresentationOptions) -> Void
    ) {
        completionHandler([.banner, .list, .sound])
    }

    func userNotificationCenter(
        _ center: UNUserNotificationCenter, didReceive response: UNNotificationResponse,
        withCompletionHandler completionHandler: @escaping () -> Void
    ) {
        DispatchQueue.main.async {
            self.onOpened?()
            completionHandler()
        }
    }
}

/// Settings section: the main switch and, when it is on, a switch and a time for each prayer.
struct RemindersSection: View {
    @ObservedObject private var reminders = PrayerReminders.shared

    var body: some View {
        Section(header: Text("Reminders")) {
            Toggle("Prayer reminders", isOn: Binding(
                get: { reminders.enabled },
                set: { reminders.setEnabled($0) }
            ))
            .onAppear { reminders.refreshPermission() }
            .onReceive(NotificationCenter.default.publisher(for: UIApplication.didBecomeActiveNotification)) { _ in
                reminders.refreshPermission()
            }
            if reminders.enabled {
                ForEach(PrayerReminder.entries, id: \.id) { reminder in
                    row(reminder)
                }
                if reminders.blocked {
                    Text("Notifications of this app are blocked, so the reminders will not be shown.")
                        .font(.footnote)
                        .foregroundColor(.secondary)
                    Button("Open Settings") {
                        if let url = URL(string: UIApplication.openSettingsURLString) {
                            UIApplication.shared.open(url)
                        }
                    }
                }
            }
        }
    }

    private func row(_ reminder: PrayerReminder) -> some View {
        let title = LocalizedStringKey(PrayerReminders.titleKey(reminder))
        return HStack {
            Text(title)
            Spacer()
            if let minutes = reminders.times[reminder] {
                DatePicker(title, selection: Binding(
                    get: { Self.date(minutes) },
                    set: { reminders.setTime(Self.minutes($0), for: reminder) }
                ), displayedComponents: .hourAndMinute)
                .datePickerStyle(.compact)
                .labelsHidden()
            }
            Toggle(title, isOn: Binding(
                get: { reminders.times[reminder] != nil },
                set: { reminders.setTime($0 ? Int(reminder.defaultMinutes) : nil, for: reminder) }
            ))
            .labelsHidden()
        }
    }

    private static func date(_ minutes: Int) -> Date {
        Calendar.current.date(bySettingHour: minutes / 60, minute: minutes % 60, second: 0, of: Date()) ?? Date()
    }

    private static func minutes(_ date: Date) -> Int {
        let parts = Calendar.current.dateComponents([.hour, .minute], from: date)
        return (parts.hour ?? 0) * 60 + (parts.minute ?? 0)
    }
}
