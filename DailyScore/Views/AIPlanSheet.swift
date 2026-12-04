// DailyScore/Views/AIPlanSheet.swift
// 「一句话规划」：把一句话交给 DeepSeek，按日期分组预览，确认（可勾选、可修改）后添加到对应的天。
// 也可以「调整已有计划」：把 14 天内的项目交给 DeepSeek，按 添加 / 修改 / 移动 / 删除 分组预览后执行。
// 只发送这句话、今天的日期和（调整时）已有项目的标题与时间；不发送地点、位置。
import SwiftData
import SwiftUI

enum DSAIPlanMode: String, CaseIterable, Identifiable {
    case add, adjust

    var id: String { rawValue }

    var title: String {
        switch self {
        case .add: return "安排新计划"
        case .adjust: return "调整已有计划"
        }
    }
}

struct AIPlanSheet: View {
    var calendar: Calendar = .current
    var now: Date = .now
    var onDone: () -> Void = {}

    @Environment(\.modelContext) private var context
    @Environment(\.dismiss) private var dismiss

    @State private var mode: DSAIPlanMode
    @State private var text: String
    @State private var drafts: [DSPlanDraft] = []
    @State private var commands: [DSAICommand] = []
    @State private var generating = false
    @State private var requestTask: Task<Void, Never>?
    @State private var editingDraft: DSPlanDraft?
    @State private var showSettings = false
    @State private var aiReady = DeepSeekService.isEnabled && DeepSeekService.hasKey
    @State private var showAlert = false
    @State private var alertTitle = ""
    @State private var alertText = ""
    @State private var alertFinishes = false

    init(
        calendar: Calendar = .current,
        now: Date = .now,
        startInAdjustMode: Bool = false,
        prefill: String = "",
        onDone: @escaping () -> Void = {}
    ) {
        self.calendar = calendar
        self.now = now
        self.onDone = onDone
        _mode = State(initialValue: startInAdjustMode ? .adjust : .add)
        _text = State(initialValue: prefill)
    }

    private var selectedDraftCount: Int { drafts.filter(\.selected).count }
    private var selectedCommandCount: Int { commands.filter(\.selected).count }

    private var canGenerate: Bool {
        aiReady && !generating && !text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    var body: some View {
        NavigationStack {
            Form {
                modeSection
                inputSection

                if !aiReady {
                    setupSection
                }

                if generating {
                    Section {
                        HStack(spacing: DSTheme.Spacing.sm) {
                            ProgressView()
                            Text(mode == .adjust ? "正在生成调整…" : "正在生成规划…")
                                .font(.footnote)
                                .foregroundStyle(.secondary)
                            Spacer(minLength: 0)
                            Button("取消", role: .cancel) { cancelGeneration() }
                                .font(.footnote)
                        }
                    }
                }

                if mode == .add {
                    addPreview
                } else {
                    adjustPreview
                }
            }
            .navigationTitle(mode == .adjust ? "调整已有计划" : "一句话规划")
            .navigationBarTitleDisplayMode(.inline)
            .safeAreaInset(edge: .bottom) { bottomBar }
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("关闭") { dismiss() }
                }
                if mode == .add, !drafts.isEmpty {
                    ToolbarItem(placement: .confirmationAction) {
                        Button("添加 \(selectedDraftCount) 项") { addSelected() }
                            .disabled(selectedDraftCount == 0 || generating)
                    }
                }
            }
            .onAppear {
                refreshAvailability()
            }
            .onChange(of: mode) { _, _ in
                requestTask?.cancel()
                requestTask = nil
                generating = false
                drafts = []
                commands = []
            }
            .onDisappear {
                requestTask?.cancel()
            }
            .alert(alertTitle, isPresented: $showAlert) {
                Button("好", role: .cancel) {
                    if alertFinishes {
                        onDone()
                        dismiss()
                    }
                }
            } message: {
                Text(alertText)
            }
            .sheet(item: $editingDraft) { draft in
                AIPlanDraftEditor(draft: draft, calendar: calendar) { updated in
                    if let index = drafts.firstIndex(where: { $0.id == updated.id }) {
                        drafts[index] = updated
                    }
                    editingDraft = nil
                }
            }
            .sheet(isPresented: $showSettings, onDismiss: refreshAvailability) {
                NavigationStack {
                    AISettingsView()
                        .toolbar {
                            ToolbarItem(placement: .cancellationAction) {
                                Button("关闭") { showSettings = false }
                            }
                        }
                }
            }
        }
    }

    // MARK: 模式

    private var modeSection: some View {
        Section {
            Picker("模式", selection: $mode) {
                ForEach(DSAIPlanMode.allCases) { mode in
                    Text(mode.title).tag(mode)
                }
            }
            .pickerStyle(.segmented)
            .disabled(generating)
        }
    }

    private var bottomBar: some View {
        VStack(spacing: DSTheme.Spacing.xs) {
            if mode == .adjust, !commands.isEmpty {
                Button {
                    applyCommands()
                } label: {
                    Text("执行 \(selectedCommandCount) 项")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .disabled(selectedCommandCount == 0 || generating)
            }
            Text(mode == .add
                 ? "只发送这句话和今天的日期，不发送你的计划和位置。"
                 : "会发送 14 天内计划的标题和时间，不发送地点和位置；所有改动执行前都要你确认。")
                .font(.caption2)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
                .frame(maxWidth: .infinity)
        }
        .padding(.horizontal, DSTheme.Spacing.md)
        .padding(.vertical, 8)
        .background(.bar)
    }

    // MARK: 输入

    private var inputSection: some View {
        Section {
            TextField(
                mode == .adjust
                ? "例如：把明天的跑步改到 8 点；删掉周六的自习；周三的复习移到周四"
                : "例如：下周一到周五晚上 8 点背 30 分钟单词，周六下午去咖啡馆复习电磁学",
                text: $text,
                axis: .vertical
            )
            .lineLimit(3...6)
            .disabled(generating)

            Button {
                generate()
            } label: {
                Label(
                    generating
                    ? "正在生成…"
                    : (mode == .adjust ? "生成调整" : "生成规划"),
                    systemImage: "sparkles"
                )
            }
            .disabled(!canGenerate)
        } header: {
            Label(
                mode == .adjust ? "说说你想怎么调整" : "说说你想怎么安排",
                systemImage: "text.bubble"
            )
        } footer: {
            Text(mode == .adjust
                 ? "会用 AI 把这句整理成添加、修改、移动、删除；生成后逐条勾选，再执行。"
                 : "会按日期拆成一条条项目；生成后可以逐条勾选、修改，再点「添加」。")
        }
    }

    private var setupSection: some View {
        Section {
            Label("AI 还没有设置好", systemImage: "exclamationmark.triangle")
                .font(.subheadline.weight(.semibold))
            Text(DeepSeekService.isEnabled ? "还没有填写 DeepSeek API Key。" : "AI 功能还没有开启。")
                .font(.footnote)
                .foregroundStyle(.secondary)
            Button {
                showSettings = true
            } label: {
                Label("去设置", systemImage: "gearshape")
            }
        } footer: {
            Text("开启 AI 并填写 API Key 后，才能用一句话生成规划。")
        }
    }

    // MARK: 预览

    @ViewBuilder
    private var addPreview: some View {
        ForEach(groups) { group in
            Section {
                ForEach(group.drafts) { draft in
                    draftRow(draft)
                }
            } header: {
                HStack {
                    Text(dayTitle(group.day))
                    Spacer(minLength: 0)
                    Text("\(group.drafts.count) 项")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    @ViewBuilder
    private var adjustPreview: some View {
        ForEach(commandGroups) { group in
            Section {
                ForEach(group.commands) { command in
                    commandRow(command)
                }
            } header: {
                HStack {
                    Text(group.title)
                        .foregroundStyle(group.op == .delete ? Color.red : Color.secondary)
                    Spacer(minLength: 0)
                    Text("\(group.commands.count) 项")
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
        }
    }

    // MARK: 结果

    private var groups: [DSAIPlanGroup] {
        let grouped = Dictionary(grouping: drafts) { $0.date }
        return grouped.keys.sorted().map { day in
            let items = (grouped[day] ?? []).sorted {
                ($0.draft.start ?? .distantFuture, $0.draft.title)
                    < ($1.draft.start ?? .distantFuture, $1.draft.title)
            }
            return DSAIPlanGroup(day: day, drafts: items)
        }
    }

    private func draftRow(_ draft: DSPlanDraft) -> some View {
        HStack(alignment: .top, spacing: DSTheme.Spacing.sm) {
            Button {
                toggle(draft.id)
            } label: {
                Image(systemName: draft.selected ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(draft.selected ? DSTheme.accent : Color.secondary)
            }
            .buttonStyle(.borderless)
            .accessibilityLabel(draft.selected ? "取消选择" : "选择")

            VStack(alignment: .leading, spacing: 3) {
                Text(draft.draft.title)
                    .font(.body)
                    .foregroundStyle(draft.selected ? Color.primary : Color.secondary)
                Text(metaText(draft))
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .lineLimit(2)
                if draft.date > planningLimit {
                    Text("超出 21 天规划范围，添加时会跳过")
                        .font(.caption2)
                        .foregroundStyle(.orange)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
            .onTapGesture { editingDraft = draft }

            Button {
                editingDraft = draft
            } label: {
                Image(systemName: "pencil")
                    .font(.footnote)
            }
            .buttonStyle(.borderless)
            .accessibilityLabel("修改这一项")
        }
        .padding(.vertical, 2)
    }

    private var commandGroups: [DSAICommandGroup] {
        let order: [DSAICommand.Op] = [.add, .update, .move, .delete]
        return order.compactMap { op in
            let items = commands.filter { $0.op == op }
            guard !items.isEmpty else { return nil }
            return DSAICommandGroup(op: op, commands: items)
        }
    }

    private func commandRow(_ command: DSAICommand) -> some View {
        HStack(alignment: .top, spacing: DSTheme.Spacing.sm) {
            Button {
                toggleCommand(command.id)
            } label: {
                Image(systemName: command.selected ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(command.selected ? DSTheme.accent : Color.secondary)
            }
            .buttonStyle(.borderless)
            .accessibilityLabel(command.selected ? "取消选择" : "选择")

            VStack(alignment: .leading, spacing: 3) {
                Text(command.summary)
                    .font(.body)
                    .foregroundStyle(textColor(for: command))
                    .fixedSize(horizontal: false, vertical: true)
                if let detail = commandDetail(command) {
                    Text(detail)
                        .font(.caption)
                        .foregroundStyle(command.op == .delete ? Color.red.opacity(0.8) : Color.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .padding(.vertical, 2)
        .contentShape(Rectangle())
        .onTapGesture { toggleCommand(command.id) }
    }

    private func textColor(for command: DSAICommand) -> Color {
        guard command.selected else { return .secondary }
        return command.op == .delete ? .red : .primary
    }

    /// 修改要显示改了哪些字段；移动显示从哪天到哪天。
    private func commandDetail(_ command: DSAICommand) -> String? {
        switch command.op {
        case .add:
            guard let draft = command.draft else { return nil }
            let time = DSFormat.range(start: draft.start, end: draft.end, calendar: calendar)
            return "\(time) · \(kindTitle(draft.kind)) · \(draft.place.title) · 权重 \(DSFormat.points(draft.weight))"
        case .delete:
            return command.target.map { "\(monthDay($0.date)) \(timeRange($0.start, $0.end))" }
        case .move:
            guard let target = command.target, let date = command.date else { return nil }
            return "\(monthDay(target.date)) \(timeRange(target.start, target.end)) → \(monthDay(date))"
        case .update:
            var parts: [String] = []
            let patch = command.patch
            if let title = patch.title, title != command.target?.title {
                parts.append("标题 → \(title)")
            }
            if let start = patch.start {
                parts.append("时间 → \(timeRange(start, patch.end))")
            }
            if let weight = patch.weight {
                parts.append("权重 → \(DSFormat.points(weight))")
            }
            if let place = patch.place {
                parts.append("地点 → \(place.title)")
            }
            return parts.isEmpty ? nil : parts.joined(separator: " · ")
        }
    }

    private func monthDay(_ date: Date?) -> String {
        guard let date else { return "—" }
        let parts = calendar.dateComponents([.month, .day], from: date)
        return "\(parts.month ?? 0)/\(parts.day ?? 0)"
    }

    private func timeRange(_ start: Date?, _ end: Date?) -> String {
        DSFormat.range(start: start, end: end, calendar: calendar)
    }

    private var calendarStartOfToday: Date {
        calendar.startOfDay(for: now)
    }

    private var planningLimit: Date {
        calendar.date(byAdding: .day, value: DayLifecycle.planningFutureDays, to: calendarStartOfToday)
            ?? calendarStartOfToday
    }

    private func metaText(_ draft: DSPlanDraft) -> String {
        let time = DSFormat.range(start: draft.draft.start, end: draft.draft.end, calendar: calendar)
        return "\(time) · \(kindTitle(draft.draft.kind)) · \(draft.draft.place.title) · 权重 \(DSFormat.points(draft.draft.weight))"
    }

    private func kindTitle(_ kind: ItemKind) -> String {
        switch kind {
        case .classSession: return "课程"
        case .exam: return "考试"
        case .gym: return "健身"
        case .studySlot: return "自习时段"
        case .studyTask: return "学习任务"
        case .wordsTask: return "随时任务"
        case .weekly: return "固定事项"
        case .notice: return "提示"
        }
    }

    private func dayTitle(_ day: Date) -> String {
        let parts = calendar.dateComponents([.month, .day, .weekday], from: day)
        let names = ["日", "一", "二", "三", "四", "五", "六"]
        let weekday = max(0, min(6, (parts.weekday ?? 1) - 1))
        var text = "\(parts.month ?? 0)月\(parts.day ?? 0)日 周\(names[weekday])"

        let dayStart = calendar.startOfDay(for: day)
        let today = calendarStartOfToday
        if dayStart == today {
            text += " · 今天"
        } else if let tomorrow = calendar.date(byAdding: .day, value: 1, to: today), dayStart == tomorrow {
            text += " · 明天"
        }
        return text
    }

    // MARK: 操作

    private func refreshAvailability() {
        aiReady = DeepSeekService.isEnabled && DeepSeekService.hasKey
    }

    private func toggle(_ id: UUID) {
        guard let index = drafts.firstIndex(where: { $0.id == id }) else { return }
        drafts[index].selected.toggle()
    }

    private func toggleCommand(_ id: UUID) {
        guard let index = commands.firstIndex(where: { $0.id == id }) else { return }
        commands[index].selected.toggle()
    }

    private func generate() {
        let prompt = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !prompt.isEmpty, aiReady else { return }
        requestTask?.cancel()
        drafts = []
        commands = []
        generating = true
        let today = now
        let calendar = calendar

        if mode == .adjust {
            let refs = DayLifecycle.aiItemRefs(now: today, context: context, calendar: calendar)
            guard !refs.isEmpty else {
                generating = false
                showAlert("14 天内还没有计划", "先添加一些项目，或切换到「安排新计划」。")
                return
            }
            requestTask = Task {
                do {
                    let result = try await DeepSeekService.parseCommands(
                        prompt, refs: refs, today: today, calendar: calendar
                    )
                    guard !Task.isCancelled else { return }
                    commands = result
                } catch {
                    guard !Task.isCancelled else { return }
                    showAlert("调整失败", error.localizedDescription)
                }
                generating = false
            }
            return
        }

        requestTask = Task {
            do {
                let result = try await DeepSeekService.parsePlan(prompt, today: today, calendar: calendar)
                guard !Task.isCancelled else { return }
                drafts = result
            } catch {
                guard !Task.isCancelled else { return }
                showAlert("生成失败", error.localizedDescription)
            }
            generating = false
        }
    }

    private func cancelGeneration() {
        requestTask?.cancel()
        requestTask = nil
        generating = false
    }

    private func applyCommands() {
        let chosen = commands.filter(\.selected)
        guard !chosen.isEmpty else { return }
        let result = DayLifecycle.applyAI(chosen, now: now, context: context, calendar: calendar)
        var lines: [String] = []
        if result.failures.isEmpty {
            lines.append("所有改动都已应用。")
        } else {
            lines.append(contentsOf: result.failures.map { "失败：\($0)" })
        }
        showAlert("已完成 \(result.done) 项", lines.joined(separator: "\n"), finishes: true)
    }

    private func addSelected() {
        let chosen = drafts.filter(\.selected)
        guard !chosen.isEmpty else { return }

        var added = 0
        var skipped = 0
        var failed = 0
        var days = Set<Date>()
        for draft in chosen {
            do {
                guard let record = try DayLifecycle.dayForPlanning(
                    draft.date, now: now, context: context, calendar: calendar
                ) else {
                    skipped += 1
                    continue
                }
                _ = try DayLifecycle.addItem(draft.draft, to: record, context: context, calendar: calendar)
                added += 1
                days.insert(record.date)
            } catch {
                failed += 1
            }
        }

        var parts: [String] = []
        if added > 0 { parts.append("已添加到 \(days.count) 天，共 \(added) 项") }
        if skipped > 0 { parts.append("\(skipped) 项超出 21 天规划范围，已跳过") }
        if failed > 0 { parts.append("\(failed) 项无法添加") }

        if added == 0 {
            showAlert("没有添加", parts.isEmpty ? "没有可以添加的项目。" : parts.joined(separator: "；"))
            return
        }
        showAlert("添加结果", parts.joined(separator: "；"), finishes: true)
    }

    private func showAlert(_ title: String, _ message: String, finishes: Bool = false) {
        alertTitle = title
        alertText = message
        alertFinishes = finishes
        showAlert = true
    }
}

private struct DSAIPlanGroup: Identifiable {
    let day: Date
    let drafts: [DSPlanDraft]
    var id: Date { day }
}

private struct DSAICommandGroup: Identifiable {
    let op: DSAICommand.Op
    let commands: [DSAICommand]
    var id: String { op.rawValue }

    var title: String {
        switch op {
        case .add: return "添加"
        case .update: return "修改"
        case .move: return "移动"
        case .delete: return "删除"
        }
    }
}

// MARK: - 修改一条草稿

private struct AIPlanDraftEditor: View {
    var calendar: Calendar = .current

    @Environment(\.dismiss) private var dismiss

    @State private var title: String
    @State private var kind: ItemKind
    @State private var place: PlaceKind
    @State private var weight: Double
    @State private var hasTime: Bool
    @State private var start: Date
    @State private var end: Date
    @State private var errorText: String?

    private let id: UUID
    private let date: Date
    private let selected: Bool
    private let onSave: (DSPlanDraft) -> Void

    init(draft: DSPlanDraft, calendar: Calendar = .current, onSave: @escaping (DSPlanDraft) -> Void) {
        self.calendar = calendar
        self.id = draft.id
        self.date = draft.date
        self.selected = draft.selected
        self.onSave = onSave

        let base = draft.draft.start
            ?? calendar.date(bySettingHour: 9, minute: 0, second: 0, of: draft.date)
            ?? draft.date
        _title = State(initialValue: draft.draft.title)
        _kind = State(initialValue: draft.draft.kind)
        _place = State(initialValue: draft.draft.place)
        _weight = State(initialValue: min(max(draft.draft.weight, 1), 5))
        _hasTime = State(initialValue: draft.draft.start != nil)
        _start = State(initialValue: base)
        _end = State(initialValue: draft.draft.end ?? base.addingTimeInterval(3600))
    }

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    TextField("名称", text: $title)
                    Picker("类型", selection: $kind) {
                        ForEach(DSItemDraft.allowedKinds, id: \.self) { kind in
                            Text(kindTitle(kind)).tag(kind)
                        }
                    }
                    Picker("地点", selection: $place) {
                        ForEach(PlaceKind.allCases, id: \.self) { kind in
                            Label(kind.title, systemImage: kind.icon).tag(kind)
                        }
                    }
                } header: {
                    Text("基本信息")
                }

                Section("时间") {
                    Toggle("设定时间", isOn: $hasTime)
                    if hasTime, kind != .wordsTask {
                        DatePicker("开始", selection: $start, displayedComponents: .hourAndMinute)
                        DatePicker("结束", selection: $end, displayedComponents: .hourAndMinute)
                    }
                }

                Section {
                    Stepper("权重 \(DSFormat.points(weight))", value: $weight, in: 1...5, step: 1)
                } header: {
                    Text("计分")
                } footer: {
                    Text("权重越高，这一项在那天的总分里占得越多。")
                }
            }
            .navigationTitle("修改规划")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") { save() }
                        .disabled(title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                }
            }
            .onChange(of: kind) { _, newValue in
                if newValue == .wordsTask { hasTime = false }
            }
            .alert("无法保存", isPresented: Binding(
                get: { errorText != nil },
                set: { if !$0 { errorText = nil } }
            )) {
                Button("好", role: .cancel) {}
            } message: {
                Text(errorText ?? "")
            }
        }
    }

    private func save() {
        let trimmed = title.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !trimmed.isEmpty else {
            errorText = "请填写项目名称"
            return
        }

        var startValue: Date? = hasTime && kind != .wordsTask ? start : nil
        var endValue: Date? = hasTime && kind != .wordsTask ? end : nil
        if let begin = startValue {
            if let finish = endValue, finish <= begin {
                endValue = begin.addingTimeInterval(1800)
            } else if endValue == nil {
                endValue = begin.addingTimeInterval(3600)
            }
        } else {
            startValue = nil
            endValue = nil
        }

        let draft = DSItemDraft(
            title: trimmed,
            kind: kind,
            start: startValue,
            end: endValue,
            place: place,
            weight: min(max(weight.rounded(), 1), 5),
            estMinutes: nil
        )
        onSave(DSPlanDraft(id: id, date: date, draft: draft, selected: selected))
        dismiss()
    }

    private func kindTitle(_ kind: ItemKind) -> String {
        switch kind {
        case .classSession: return "课程"
        case .exam: return "考试"
        case .gym: return "健身"
        case .studySlot: return "自习时段"
        case .studyTask: return "学习任务"
        case .wordsTask: return "随时任务"
        case .weekly: return "固定事项"
        case .notice: return "提示"
        }
    }
}

// MARK: - 预览

#Preview("一句话规划") {
    AIPlanSheet(calendar: PreviewData.calendar, now: PreviewData.day.date)
        .modelContainer(PreviewData.container)
}
