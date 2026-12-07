// DailyScore/App/DailyScoreApp.swift
import SwiftUI
import SwiftData

@main
struct DailyScoreApp: App {
    /// 数据容器在 App 启动时就建好：手表发消息时系统可能只在后台唤醒 App（不创建界面），同步也要能读写数据。
    /// 与原来 .modelContainer(for:) 用的是同一个默认存储位置。
    private let container: ModelContainer

    init() {
        do {
            container = try ModelContainer(for: DayRecord.self, PlannedItem.self, SavedPlace.self)
        } catch {
            fatalError("无法打开数据：\(error)")
        }
        WatchSync.shared.activate(container: container)
        // 提醒上的「签到 / 完成」按钮（手表上也能点）：后台被唤醒时也要能处理，所以在这里设置
        NotificationActionHandler.shared.activate()
    }

    var body: some Scene {
        WindowGroup {
            RootView()
        }
        .modelContainer(container)
    }
}

struct RootView: View {
    @Environment(\.modelContext) private var context
    @Environment(\.scenePhase) private var scenePhase
    @State private var permissionsAsked = false
    @AppStorage("ds.onboarded") private var onboarded = false
    @State private var tutorial = DSTutorialCoach()
    @State private var tab = 0

    private let calendar = Calendar.current

    var body: some View {
        TabView(selection: $tab) {
            Tab("今日", systemImage: "checklist", value: 0) {
                NavigationStack { TodayContainer(calendar: calendar) }
            }
            Tab("统计", systemImage: "chart.xyaxis.line", value: 1) {
                NavigationStack { StatsView().navigationTitle("统计") }
            }
            Tab("设置", systemImage: "gearshape", value: 2) {
                NavigationStack {
                    SettingsView(
                        installDate: AppInfo.installDate,
                        snapshotDate: AppInfo.importedSnapshotDate,
                        onOpenSystemSettings: AppInfo.openSystemSettings,
                        calendar: calendar,
                        onImport: { data in try importSnapshot(data) },
                        onRestartTutorial: { tab = 0; tutorial.restart() }
                    )
                    .navigationTitle("设置")
                    .toolbar {
                        ToolbarItem(placement: .topBarTrailing) {
                            NavigationLink { CalendarSyncView() } label: { Image(systemName: "calendar.badge.plus") }
                        }
                        ToolbarItem(placement: .topBarTrailing) {
                            NavigationLink { ReminderLabView() } label: { Image(systemName: "bell.badge") }
                        }
                    }
                }
            }
        }
        .environment(tutorial)
        .onChange(of: onboarded, initial: true) { _, done in
            // 先清掉上次跳过或闪退留下的导引项目，再在引导页结束（或旧用户升级后）出现一次使用导引
            if tutorial.onCleanup == nil {
                tutorial.onCleanup = { [context, calendar] in DayLifecycle.removeTutorialItems(context: context, calendar: calendar) }
                tutorial.cleanupOnLaunch()
            }
            if done, tutorial.startIfNeeded() { tab = 0 }
        }
        .fullScreenCover(isPresented: Binding(get: { !onboarded }, set: { _ in })) {
            OnboardingView()
        }
        .task(id: onboarded && !tutorial.isActive) {
            // 首次启动由引导页逐项请求权限；引导页和使用导引都结束后再补齐（已授权的不会再弹），免得系统弹窗盖住导引
            guard onboarded, !tutorial.isActive, !permissionsAsked else { return }
            permissionsAsked = true
            _ = await ReminderLab.notificationAuthorization()
            _ = await ReminderLab.alarmAuthorization()
            if HealthService.isAvailable { try? await HealthService.requestAuthorization() }
            await ReminderService.ensureMorningAlarm()
        }
        .onChange(of: scenePhase) { _, phase in
            if phase == .active {
                DayLifecycle.settleIfNeeded(before: .now, context: context, calendar: calendar)
                // 免打扰时段过去后，把早上的闹钟换回每天重复的那个
                if permissionsAsked { Task { await ReminderService.ensureMorningAlarm() } }
            }
        }
    }

    /// 导入网页备份：校验 → 保存 → 若今天的计划还没锁定，就按新数据重新生成。
    @MainActor
    private func importSnapshot(_ data: Data) throws -> String {
        let summary = try DSImportService.importSnapshot(data)
        // 今天和已经提前规划的未来几天（未锁定的）都按新数据重排；自建 / 复制来的项目保留
        let count = try DayLifecycle.regenerateUpcoming(context: context, calendar: calendar)
        if let today = try DayLifecycle.fetchDay(calendar.startOfDay(for: .now), context: context) {
            Task { await ReminderService.reschedule(items: DayLifecycle.reminderItems(today), day: today.date, calendar: calendar) }
            let todayNote = today.planLockedAt == nil ? "今天的计划已按新数据重新生成" : "今天已锁定，明天起生效"
            return summary + "；" + todayNote + (count > 1 ? "（另有 \(count - 1) 天提前规划的计划一起更新，自己加的项目都保留）" : "")
        }
        return summary
    }
}

/// 今日页的数据与操作：生成当天记录、打卡、计时、早间确认。
struct TodayContainer: View {
    let calendar: Calendar
    @Environment(\.modelContext) private var context
    @Environment(\.scenePhase) private var scenePhase
    @State private var record: DayRecord?
    @State private var errorText: String?
    @State private var showMorning = false
    @State private var focusing: PlannedItem?

    var body: some View {
        TimelineView(.periodic(from: .now, by: 30)) { timeline in
            content(now: timeline.date)
        }
        .navigationTitle("今日")
        .task { load() }
        .onChange(of: scenePhase) { _, phase in if phase == .active { load() } }
        .sheet(isPresented: $showMorning) {
            if let record {
                MorningConfirmView(day: record, suggestedWeight: record.suggestedWeight, onLock: {
                    Task {
                        await DayLifecycle.lock(record, context: context, calendar: calendar)
                        showMorning = false
                    }
                }, calendar: calendar)
            }
        }
        .fullScreenCover(item: $focusing) { item in
            FocusTimerView(item: item) {
                DayLifecycle.stopFocus(item, context: context)
                focusing = nil
            }
        }
    }

    @ViewBuilder
    private func content(now: Date) -> some View {
        if let record, calendar.isDate(record.date, inSameDayAs: now) {
            let result = DayLifecycle.score(record, calendar: calendar)
            TodayView(
                day: record, score: result.score, now: now,
                onCheckIn: { item in Task { await DayLifecycle.complete(item, context: context) } },
                onStartFocus: { item in
                    DayLifecycle.startFocus(item, context: context)
                    focusing = item
                },
                onStopFocus: { item in DayLifecycle.stopFocus(item, context: context) },
                onComplete: { item in Task { await DayLifecycle.complete(item, context: context) } },
                onOpenMorning: { showMorning = true },
                calendar: calendar
            )
        } else if let errorText {
            ContentUnavailableView("计划生成失败", systemImage: "exclamationmark.triangle",
                                   description: Text(errorText))
        } else {
            ProgressView("正在生成今天的计划…")
                .onAppear { load() }
        }
    }

    private func load() {
        let today = calendar.startOfDay(for: .now)
        if let record, record.date == today { return }
        do {
            // 应用里自带的计划换了（比如删掉过期的内容）：没锁定的今天和以后重新生成
            _ = try DayLifecycle.refreshIfBundledPlanChanged(context: context, calendar: calendar)
            let existed = try DayLifecycle.fetchDay(today, context: context) != nil
            let day = try DayLifecycle.ensureDay(today, context: context, calendar: calendar)
            record = day
            errorText = nil
            if existed { DayLifecycle.didChange(day, calendar: calendar) }   // 新的一天或回到前台时刷新小组件
            Task { await DayLifecycle.refreshHealth(day, context: context, calendar: calendar) }
            // 今天的提醒每天排一次。不能只看「是不是刚生成」：提前规划的天在当天之前就已经存在了
            _ = DayLifecycle.scheduleRemindersIfNeeded(day, calendar: calendar)
        } catch {
            errorText = error.localizedDescription
        }
    }
}

enum AppInfo {
    /// 免费签名从安装起 7 天有效；用 App 包的创建时间近似安装时间。
    static var installDate: Date {
        let attrs = try? FileManager.default.attributesOfItem(atPath: Bundle.main.bundlePath)
        return attrs?[.creationDate] as? Date ?? .now
    }

    static var importedSnapshotDate: Date? {
        let attrs = try? FileManager.default.attributesOfItem(atPath: PlannerBridge.importedSnapshotURL.path)
        return attrs?[.modificationDate] as? Date
    }

    @MainActor
    static func openSystemSettings() {
        if let url = URL(string: UIApplication.openSettingsURLString) {
            UIApplication.shared.open(url)
        }
    }
}
