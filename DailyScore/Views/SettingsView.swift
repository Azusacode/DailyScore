// DailyScore/Views/SettingsView.swift
import SwiftData
import SwiftUI

/// 设置：地点、计划数据、日历、AI、提醒说明、签名有效期、评分规则。
struct SettingsView: View {
    let installDate: Date
    let snapshotDate: Date?

    private let onOpenSystemSettings: () -> Void
    private let calendar: Calendar
    private let now: Date
    private let currentLocation: () async -> (Double, Double)?
    private let onImport: (Data) throws -> String
    private let onRestartTutorial: () -> Void

    @Query(sort: \SavedPlace.kindRaw) private var places: [SavedPlace]
    @Environment(\.modelContext) private var context
    @AppStorage("ds.showRules") private var showRules = false
    @State private var healthEnabled = HealthService.isEnabled
    @State private var shareHealthWithAI = HealthService.shareWithAI
    @State private var healthError: String?
    @State private var sleepGoal = DSSleepGoal.current
    @State private var ielts: DSIeltsProgress?
    @State private var ieltsDay = 1
    @State private var showIELTSAlert = false

    init(
        installDate: Date,
        snapshotDate: Date?,
        onOpenSystemSettings: @escaping () -> Void,
        calendar: Calendar = .current,
        now: Date = .now,
        currentLocation: @escaping () async -> (Double, Double)? = {
            guard let location = await LocationService.currentLocation() else { return nil }
            return (location.coordinate.latitude, location.coordinate.longitude)
        },
        onImport: @escaping (Data) throws -> String = { data in
            try DSImportService.importSnapshot(data)
        },
        onRestartTutorial: @escaping () -> Void = {}
    ) {
        self.installDate = installDate
        self.snapshotDate = snapshotDate
        self.onOpenSystemSettings = onOpenSystemSettings
        self.calendar = calendar
        self.now = now
        self.currentLocation = currentLocation
        self.onImport = onImport
        self.onRestartTutorial = onRestartTutorial
    }

    var body: some View {
        List {
            Section {
                ForEach(PlaceKind.savable, id: \.self) { kind in
                    placeRow(kind)
                }
            } header: {
                sectionLabel("地点", "mappin.and.ellipse")
            } footer: {
                Text("学校和家没设置会按定位失败处理；其他地点没设置就不核对位置。户外和任意地点不定位。")
            }

            Section {
                NavigationLink {
                    ImportView(onImport: onImport)
                } label: {
                    LabeledContent {
                        Text(snapshotDate.map { DSFormat.date($0, calendar: calendar) } ?? "未导入")
                            .foregroundStyle(.secondary)
                    } label: {
                        Label("计划数据", systemImage: "doc.badge.arrow.up")
                    }
                }

                NavigationLink {
                    DSProgressExportView(calendar: calendar)
                } label: {
                    Label("导出进度", systemImage: "square.and.arrow.up")
                }
            } header: {
                sectionLabel("数据", "externaldrive")
            } footer: {
                Text("导入网页导出的备份后，新计划从下一次生成开始生效；导出进度可以生成 JSON（写回网页）或 CSV。")
            }

            Section {
                NavigationLink {
                    CalendarSyncView()
                } label: {
                    LabeledContent {
                        Text(CalendarSync.isEnabled ? "已开启" : "未开启")
                            .foregroundStyle(.secondary)
                    } label: {
                        Label("同步到系统日历", systemImage: "calendar")
                    }
                }
            } header: {
                sectionLabel("日历", "calendar.badge.clock")
            }

            Section {
                Picker("目标入睡时间", selection: Binding(
                    get: { sleepGoal.bedtimeMinutes },
                    set: { value in
                        sleepGoal.bedtimeMinutes = value
                        DSSleepGoal.current = sleepGoal
                    }
                )) {
                    ForEach(Array(stride(from: DSSleepGoal.bedtimeRange.lowerBound,
                                        through: DSSleepGoal.bedtimeRange.upperBound, by: 15)), id: \.self) { minutes in
                        Text(bedtimeText(minutes)).tag(minutes)
                    }
                }

                Stepper(
                    "目标睡眠时长 \(durationText(sleepGoal.durationMinutes))",
                    value: Binding(
                        get: { sleepGoal.durationMinutes },
                        set: { value in
                            sleepGoal.durationMinutes = min(max(value, DSSleepGoal.durationRange.lowerBound),
                                                             DSSleepGoal.durationRange.upperBound)
                            DSSleepGoal.current = sleepGoal
                        }
                    ),
                    in: DSSleepGoal.durationRange,
                    step: 30
                )

                VStack(alignment: .leading, spacing: 4) {
                    Text(sleepStandardText)
                        .font(.footnote)
                    Text("改目标后，过去几天的作息分也按新目标重算。")
                        .font(.caption2)
                        .foregroundStyle(.secondary)
                }
                .padding(.vertical, 2)
            } header: {
                sectionLabel("作息目标", "bed.double")
            }

            if DSIeltsWords.hasPlan {
                ieltsSection
            }

            Section {
                Toggle("读取健康数据", isOn: Binding(
                    get: { healthEnabled },
                    set: { newValue in
                        healthEnabled = newValue
                        if newValue {
                            Task {
                                do {
                                    try await HealthService.requestAuthorization()
                                    healthEnabled = HealthService.isEnabled
                                } catch {
                                    healthError = error.localizedDescription
                                    healthEnabled = false
                                }
                            }
                        } else {
                            HealthService.isEnabled = false
                        }
                    }
                ))
                Toggle("AI 点评附上健康摘要", isOn: $shareHealthWithAI)
                    .onChange(of: shareHealthWithAI) { _, newValue in
                        HealthService.shareWithAI = newValue
                    }
                Text("会发送睡眠时长、入睡时间、步数、心率等数值给 DeepSeek；关闭后不发送。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                Text("iOS 不会告诉 App 是否被拒绝读取；读不到数据时去 设置 → 健康 → 数据访问与设备 → DailyScore 检查。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                if let healthError {
                    Text(healthError)
                        .font(.footnote)
                        .foregroundStyle(.red)
                }
            } header: {
                sectionLabel("健康", "heart.text.square")
            }

            Section {
                NavigationLink {
                    AISettingsView()
                } label: {
                    LabeledContent {
                        Text(aiStatus)
                            .foregroundStyle(.secondary)
                    } label: {
                        Label("DeepSeek AI", systemImage: "sparkles")
                    }
                }
            } header: {
                sectionLabel("AI", "sparkles")
            } footer: {
                Text("启用后可以在今日页生成点评，也能用一句话安排或调整计划。")
            }

            Section {
                Button {
                    UserDefaults.standard.set(false, forKey: DSTutorial.doneKey)
                    onRestartTutorial()
                } label: {
                    Label("重新查看使用导引", systemImage: "questionmark.circle")
                }
            } header: {
                sectionLabel("使用", "book")
            } footer: {
                Text("从今日页第 1 步开始，带你添加一个示例项目，再教你把卡片向左滑删除。")
            }

            Section {
                DSQuietSettingsRows(calendar: calendar)
            } header: {
                sectionLabel("免打扰", "moon")
            } footer: {
                Text("面试、考试时打开：这段时间 DailyScore 的提醒不响、不震动、不亮屏，只进通知中心，闹钟也不响；到时间自动结束。也可以在今日页右上角的月亮打开，或长按某一项选「这段时间免打扰」提前安排。")
            }

            Section {
                VStack(alignment: .leading, spacing: DSTheme.Spacing.xs) {
                    Text("强提醒不会被静音")
                        .font(.subheadline.weight(.semibold))
                    Text("课程、自习、健身开始和每天 08:00 的早间确认使用系统闹钟，勿扰模式下也会响（需要安静时用上面的「免打扰」）。催促类提醒是普通通知，想在勿扰时也弹出，需要把 DailyScore 加入「设置 → 专注模式 → 勿扰模式 → App」。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Button {
                        onOpenSystemSettings()
                    } label: {
                        Label("打开系统设置", systemImage: "gear")
                    }
                    .buttonStyle(.bordered)
                    .controlSize(.small)
                }
                .padding(.vertical, 4)
            } header: {
                sectionLabel("提醒", "bell.badge")
            }

            Section {
                LabeledContent {
                    Text("\(remainingDays) 天")
                        .font(.subheadline.weight(.semibold).monospacedDigit())
                        .foregroundStyle(remainingDays <= 1 ? Color.red : Color.primary)
                } label: {
                    Label("剩余有效期", systemImage: "signature")
                }
                if remainingDays <= 1 {
                    Text("连上 Mac 在 Xcode 里重新运行")
                        .font(.footnote)
                        .foregroundStyle(.red)
                }
            } header: {
                sectionLabel("签名", "signature")
            } footer: {
                Text("自签安装 7 天后过期，过期后 App 打不开。")
            }

            Section {
                Toggle("显示评分规则", isOn: $showRules)
            } footer: {
                Text("打开后显示完整的评分规则。")
            }

            if showRules {
                Section {
                    ForEach(ruleRows, id: \.title) { row in
                        LabeledContent(row.title) {
                            Text(row.value)
                                .foregroundStyle(.secondary)
                                .multilineTextAlignment(.trailing)
                        }
                    }
                } header: {
                    sectionLabel("评分规则", "list.bullet.rectangle")
                } footer: {
                    Text("规则固定，暂不可改。")
                }
            }
        }
        .navigationTitle("设置")
        .task { refreshIELTS() }
        .alert("已按第 \(ieltsDay) 天重新安排", isPresented: $showIELTSAlert) {
            Button("好", role: .cancel) {}
        }
    }

    // MARK: 英语单词

    @ViewBuilder
    private var ieltsSection: some View {
        Section {
            if let ielts {
                LabeledContent("进度") {
                    Text("第 \(ielts.currentDay) 天 / 共 \(ielts.totalDays) 天")
                        .foregroundStyle(.secondary)
                }
                LabeledContent("已背单词") {
                    Text("\(ielts.learnedWords) / \(ielts.totalWords) 词")
                        .foregroundStyle(.secondary)
                }
                Stepper(value: Binding(
                    get: { ieltsDay },
                    set: { newValue in
                        ieltsDay = newValue
                        applyIELTSDay(newValue)
                    }
                ), in: 1...max(ielts.totalDays, 1)) {
                    LabeledContent {
                        Text("还剩 \(remainingIELTSDays(ielts)) 天")
                            .foregroundStyle(.secondary)
                    } label: {
                        Text("今天是第 \(ieltsDay) 天")
                    }
                }
                Text("改这里会按新的天数重排今天（未锁定时）和以后的单词任务。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            } else {
                ProgressView()
            }
        } header: {
            sectionLabel("英语单词", "textformat.abc")
        }
    }

    private func remainingIELTSDays(_ progress: DSIeltsProgress) -> Int {
        max(progress.totalDays - (ieltsDay - 1), 0)
    }

    private func refreshIELTS() {
        guard DSIeltsWords.hasPlan else {
            ielts = nil
            return
        }
        let progress = DSIeltsWords.progress(context: context, calendar: calendar)
        ielts = progress
        if ieltsDay != progress.currentDay {
            ieltsDay = progress.currentDay
        }
    }

    private func applyIELTSDay(_ day: Int) {
        DSIeltsWords.setCurrentDay(day, context: context, calendar: calendar)
        refreshIELTS()
        showIELTSAlert = true
    }

    // MARK: 行

    private func sectionLabel(_ title: String, _ symbol: String) -> some View {
        Label(title, systemImage: symbol)
    }

    private func placeRow(_ kind: PlaceKind) -> some View {
        NavigationLink {
            PlaceEditorView(kind: kind, currentLocation: currentLocation)
        } label: {
            LabeledContent {
                Text(placeSummary(kind))
                    .foregroundStyle(.secondary)
            } label: {
                Label(kind.title, systemImage: kind.icon)
            }
        }
    }

    private func placeSummary(_ kind: PlaceKind) -> String {
        guard let place = places.first(where: { $0.kind == kind }) else { return "未设置" }
        return "已设置 · 半径 \(Int(place.radius)) 米"
    }

    private var aiStatus: String {
        guard DeepSeekService.isEnabled else { return "未启用" }
        return DeepSeekService.hasKey ? "已启用" : "缺少 Key"
    }

    // MARK: 计算

    private var expiryDate: Date {
        calendar.date(byAdding: .day, value: 7, to: calendar.startOfDay(for: installDate)) ?? installDate
    }

    private var remainingDays: Int {
        let days = calendar.dateComponents(
            [.day],
            from: calendar.startOfDay(for: now),
            to: expiryDate
        ).day ?? 0
        return max(0, days)
    }

    private func bedtimeText(_ minutes: Int) -> String {
        let value = (minutes + 1440) % 1440
        return String(format: "%02d:%02d", value / 60, value % 60)
    }

    private func durationText(_ minutes: Int) -> String {
        let hours = minutes / 60
        let rest = minutes % 60
        return rest == 0 ? "\(hours) 小时" : "\(hours) 小时 \(rest) 分"
    }

    private var sleepStandardText: String {
        let rules = ScoringRules.default
        let bed = rules.bedtimeTiers
            .map { "\(bedtimeText($0.minutesAfterMidnight)) 前 \(Int($0.points)) 分" }
            .joined(separator: " · ")
        let duration = rules.durationTiers
            .map { "≥\(durationText($0.minutes)) \(Int($0.points)) 分" }
            .joined(separator: " · ")
        return "入睡：\(bed) ；时长：\(duration)"
    }

    private var ruleRows: [(title: String, value: String)] {
        let rules = ScoringRules.default
        let morningFull = String(format: "%02d:%02d", rules.morningFullBefore.hour, rules.morningFullBefore.minute)
        let morningPartial = String(format: "%02d:%02d", rules.morningPartialBefore.hour, rules.morningPartialBefore.minute)
        let bedtimeRule = rules.bedtimeTiers.map { tier -> String in
            let minutes = tier.minutesAfterMidnight
            let clock: String
            if minutes == 0 {
                clock = "24:00"
            } else {
                clock = String(format: "%02d:%02d", minutes / 60, minutes % 60)
            }
            return "\(clock) 前 \(Int(tier.points))"
        }.joined(separator: " · ")
        let durationRule = rules.durationTiers
            .map { "≥\(Int($0.minutes / 60)) 小时 \(Int($0.points)) 分" }
            .joined(separator: " · ")
        return [
            ("早间满分", "\(DSFormat.points(rules.morningMax)) 分"),
            ("作息满分", "\(DSFormat.points(rules.sleepMax)) 分"),
            ("入睡时间", bedtimeRule),
            ("睡眠时长", durationRule),
            ("任务满分", "\(DSFormat.points(rules.tasksMax)) 分"),
            ("拿满早间分", "\(morningFull) 前锁定计划"),
            ("部分早间分", "\(morningPartial) 前锁定 \(DSFormat.points(rules.morningPartialPoints)) 分"),
            ("计划下限", "建议权重的 \(Int(rules.minPlanRatio * 100))%"),
            ("签到时限", "开始后 \(rules.checkInMinutes) 分钟"),
            ("迟到签到", "完成度 \(Int(rules.lateAttendanceCompletion * 100))%"),
            ("完成宽限", "计划结束后 \(rules.graceMinutes) 分钟"),
            ("22 点后完成", "时间系数 \(Int(rules.afterNightFactor * 100))%"),
            ("超时完成", "时间系数 \(Int(rules.lateFactor * 100))%"),
            ("不在计划地点", "地点系数 \(Int(rules.outsideFactor * 100))%"),
            ("定位失败", "地点系数 \(Int(rules.unknownLocationFactor * 100))%"),
            ("专注达标", "预计时长的 \(Int(rules.studyFullRatio * 100))%"),
            ("没开计时", "完成度 \(Int(rules.studyNoTimerCompletion * 100))%"),
        ]
    }
}

// MARK: - 预览

#Preview("设置") {
    SettingsPreview(installDate: Date.now.addingTimeInterval(-5 * 86_400))
}

#Preview("设置 · 签名将过期 · 深色") {
    SettingsPreview(installDate: Date.now.addingTimeInterval(-6.5 * 86_400))
        .preferredColorScheme(.dark)
}

private struct SettingsPreview: View {
    let installDate: Date

    var body: some View {
        NavigationStack {
            SettingsView(
                installDate: installDate,
                snapshotDate: Date.now,
                onOpenSystemSettings: {},
                calendar: PreviewData.calendar
            )
        }
        .modelContainer(PreviewData.container)
    }
}

// MARK: - 导出进度

private enum DSExportRange: String, CaseIterable, Identifiable {
    case week, month, all

    var id: String { rawValue }

    var title: String {
        switch self {
        case .week: return "最近 7 天"
        case .month: return "最近 30 天"
        case .all: return "全部"
        }
    }

    var days: Int? {
        switch self {
        case .week: return 7
        case .month: return 30
        case .all: return nil
        }
    }
}

private struct DSProgressExportView: View {
    let calendar: Calendar

    @Query(sort: \DayRecord.date, order: .reverse) private var records: [DayRecord]
    @State private var range: DSExportRange = .week
    @State private var jsonURL: URL?
    @State private var csvURL: URL?
    @State private var errorText: String?

    var body: some View {
        List {
            Section("范围") {
                Picker("范围", selection: $range) {
                    ForEach(DSExportRange.allCases) { range in
                        Text(range.title).tag(range)
                    }
                }
                .pickerStyle(.segmented)
            }

            Section {
                if let jsonURL {
                    ShareLink(item: jsonURL) {
                        Label("分享 JSON", systemImage: "curlybraces")
                    }
                }
                if let csvURL {
                    ShareLink(item: csvURL) {
                        Label("分享 CSV", systemImage: "tablecells")
                    }
                }
                if let errorText {
                    Text(errorText)
                        .font(.footnote)
                        .foregroundStyle(.red)
                }
                if jsonURL == nil && errorText == nil {
                    ProgressView()
                }
            } header: {
                Text("分享")
            } footer: {
                Text("JSON 用来把进度写回网页；CSV 可以直接用表格打开。文件生成在临时目录，分享后系统会自行清理。")
            }
        }
        .navigationTitle("导出进度")
        .navigationBarTitleDisplayMode(.inline)
        .task { prepare() }
        .onChange(of: range) { _, _ in prepare() }
    }

    private func prepare() {
        let filtered: [DayRecord]
        if let days = range.days {
            let start = calendar.date(
                byAdding: .day,
                value: -(days - 1),
                to: calendar.startOfDay(for: .now)
            ) ?? .now
            filtered = records.filter { $0.date >= start }
        } else {
            filtered = records
        }
        do {
            jsonURL = try DSProgressExport.writeFile(days: filtered, format: .json, calendar: calendar)
            csvURL = try DSProgressExport.writeFile(days: filtered, format: .csv, calendar: calendar)
            errorText = nil
        } catch {
            jsonURL = nil
            csvURL = nil
            errorText = error.localizedDescription
        }
    }
}
