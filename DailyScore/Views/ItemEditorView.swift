// DailyScore/Views/ItemEditorView.swift
import SwiftData
import SwiftUI

/// 打开编辑器的两种方式。
enum DSEditorMode: Identifiable {
    case add
    case edit(PlannedItem)

    var id: String {
        switch self {
        case .add: return "add"
        case .edit(let item): return item.itemId
        }
    }

    var item: PlannedItem? {
        switch self {
        case .add: return nil
        case .edit(let item): return item
        }
    }
}

/// 长按菜单里可出现的操作。
enum DSEditMenuAction: Hashable {
    case edit, delete, giveUp
}

@MainActor
enum DSItemMenu {
    /// 按当前状态决定长按菜单显示哪些项。
    static func actions(for item: PlannedItem, in record: DayRecord, now: Date = .now) -> [DSEditMenuAction] {
        var result: [DSEditMenuAction] = []
        if DayLifecycle.canEdit(item, in: record, now: now) { result.append(.edit) }
        if DayLifecycle.canDelete(item, in: record) { result.append(.delete) }
        if DayLifecycle.canGiveUp(item, in: record) { result.append(.giveUp) }
        return result
    }
}

// MARK: - 编辑器

struct ItemEditorView: View {
    let mode: DSEditorMode
    let record: DayRecord
    var calendar: Calendar = .current
    var onDone: () -> Void
    /// 导引模式：预填「背单词」、隐藏权重、保存走 addTutorialItem。
    var tutorial: Bool = false
    var onTutorialCancel: (() -> Void)? = nil

    @Environment(\.modelContext) private var context
    @Environment(\.dismiss) private var dismiss
    @Environment(DSTutorialCoach.self) private var coach: DSTutorialCoach?

    @State private var title = ""
    @State private var kind: ItemKind = .weekly
    @State private var showsTime = true
    @State private var start = Date.now
    @State private var end = Date.now
    @State private var place: PlaceKind = .any
    @State private var weight: Double = 2
    @State private var estMinutes: Int = 30
    @State private var loaded = false
    @State private var errorText: String?
    @State private var showGiveUpConfirm = false
    @State private var tipPage = 0
    @State private var showCopy = false

    // 重复（只对新建保存生效）
    @State private var repeatKind: DSRepeatKind = .none
    @State private var repeatWeekdays: Set<Int> = []
    @State private var repeatEnd = Date.now

    // 一句话添加
    @State private var aiText = ""
    @State private var isParsing = false
    @State private var aiTask: Task<Void, Never>?

    var body: some View {
        NavigationStack {
            Form {
                if tutorial {
                    tutorialTipsSection
                }

                if mode.item == nil, DeepSeekService.isEnabled {
                    aiSection
                }

                Section {
                    TextField("名称", text: $title)
                        .disabled(!canEditContent)

                    if kindEditable {
                        Picker("类型", selection: $kind) {
                            ForEach(DSItemDraft.allowedKinds, id: \.self) { kind in
                                Text(kindName(kind)).tag(kind)
                            }
                        }
                    } else {
                        LabeledContent("类型", value: kindName(kind))
                    }

                    Picker("地点", selection: $place) {
                        ForEach(PlaceKind.allCases, id: \.self) { kind in
                            Label(kind.title, systemImage: kind.icon).tag(kind)
                        }
                    }
                    .disabled(!canEditContent)
                } header: {
                    Text("基本信息")
                } footer: {
                    if !kindEditable {
                        Text("网页排的项目不能改类型。")
                    }
                }

                if showsTime {
                    Section("时间") {
                        DatePicker("开始", selection: $start, displayedComponents: .hourAndMinute)
                        DatePicker("结束", selection: $end, displayedComponents: .hourAndMinute)
                    }
                    .disabled(!canEditContent)
                }

                if showsRepeatSection {
                    repeatSection
                }

                if !tutorial && !isGuideItem {
                    Section {
                        if weightEditable {
                        Stepper("权重 \(DSFormat.points(weight))", value: $weight, in: 1...5, step: 1)
                    } else {
                        LabeledContent("权重", value: DSFormat.points(originalWeight))
                    }
                        if kind == .studyTask {
                            if canEditContent {
                                Stepper("预计 \(estMinutes) 分钟", value: $estMinutes, in: 10...240, step: 5)
                            } else {
                                LabeledContent("预计分钟", value: "\(estMinutes) 分钟")
                            }
                        }
                    } header: {
                        Text("计分")
                    } footer: {
                        if weightEditable {
                            Text("权重越高，这一项在今天总分里占得越多。锁定后不能再改。")
                        } else {
                            Text(weightLockReason)
                        }
                    }
                }

                if let item = mode.item {
                    actionSection(item)
                }
            }
            .navigationTitle(tutorial ? "添加项目 · 导引" : (mode.item == nil ? "添加项目" : "编辑项目"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") {
                        onTutorialCancel?()
                        dismiss()
                    }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") { save() }
                        .disabled(!canEditContent || title.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            }
            .task { loadIfNeeded() }
            .onChange(of: kind) { _, newValue in
                if newValue == .wordsTask {
                    showsTime = false
                } else if !showsTime, editedItem == nil || editedItem?.start != nil {
                    showsTime = true
                }
            }
            .onDisappear { aiTask?.cancel() }
            .alert("操作失败", isPresented: Binding(
                get: { errorText != nil },
                set: { if !$0 { errorText = nil } }
            )) {
                Button("好", role: .cancel) {}
            } message: {
                Text(errorText ?? "")
            }
            .sheet(isPresented: $showCopy) {
                if let item = mode.item {
                    CopyToDaysView(item: item, calendar: calendar)
                }
            }
            .confirmationDialog("放弃这一项？", isPresented: $showGiveUpConfirm, titleVisibility: .visible) {
                Button("放弃（计 0 分）", role: .destructive) {
                    if let item = mode.item { giveUp(item) }
                }
                Button("取消", role: .cancel) {}
            } message: {
                Text("放弃后这项记 0 分，并且不再提醒。")
            }
        }
    }

    // MARK: 分区

    private var aiSection: some View {
        Section {
            TextField("例如：下午 3 点图书馆复习电磁学一小时", text: $aiText, axis: .vertical)
                .lineLimit(1...3)
            HStack(spacing: DSTheme.Spacing.sm) {
                Button {
                    recognize()
                } label: {
                    Label("识别", systemImage: "wand.and.stars")
                }
                .disabled(isParsing || aiText.trimmingCharacters(in: .whitespaces).isEmpty)
                if isParsing {
                    ProgressView()
                }
            }
        } header: {
            Label("一句话添加", systemImage: "sparkles")
        } footer: {
            Text("会用 AI 把这句话解析成项目，填到下面表单，检查后再保存。")
        }
    }

    @ViewBuilder
    private func actionSection(_ item: PlannedItem) -> some View {
        if item.kind != .notice, !DayLifecycle.isTutorial(item) {
            Section {
                Button {
                    showCopy = true
                } label: {
                    Label("复制到其他天…", systemImage: "calendar.badge.plus")
                }
            } footer: {
                Text("同一钟点复制到其它天；过去、导引项目和提示不会复制。")
            }
        }

        if DayLifecycle.canDelete(item, in: record) {
            Section {
                Button(role: .destructive) {
                    delete(item)
                } label: {
                    Label(
                        isRemovable(item) ? "删除这一项" : "不计入今天",
                        systemImage: "trash"
                    )
                }
            } footer: {
                Text(DayLifecycle.isTutorial(item)
                     ? "导引项目不计分，删掉也不影响今天的分数。"
                     : DayLifecycle.isCustom(item)
                     ? "自建项目会被直接删除。"
                     : "网页排的项目不会被删除，只是今天不计分。")
            }
        } else if DayLifecycle.canGiveUp(item, in: record) {
            Section {
                Button(role: .destructive) {
                    showGiveUpConfirm = true
                } label: {
                    Label("放弃这一项（计 0 分）", systemImage: "flag.slash")
                }
            } footer: {
                Text("计划已锁定，不能删除；放弃后这项记 0 分，但仍在计划里。")
            }
        }
    }

    // MARK: 导引提示

    private var tutorialTipsSection: some View {
        Section {
            TabView(selection: $tipPage) {
                tipRow(
                    "① 名称可以随意改。",
                    "比如把「背单词」改成「背 30 个单词」。"
                ).tag(0)
                tipRow(
                    "② 类型选「随时」。",
                    "当天任何时间完成都行：22:00 前完成拿满分，22 点后只能拿 6 成。"
                ).tag(1)
                tipRow(
                    "③ 有固定时间的事选「学习任务」。",
                    "比如图书馆自习，要填开始和结束时间，迟到会扣分。"
                ).tag(2)
                tipRow(
                    "④ 导引里的项目不计分。",
                    "正式项目的权重越高，这一项占的分越多；自己添加的项目权重最高 3。"
                ).tag(3)
            }
            .tabViewStyle(.page(indexDisplayMode: .always))
            .frame(height: 150)

            HStack {
                Button("上一条") { tipPage = max(0, tipPage - 1) }
                    .disabled(tipPage == 0)
                Spacer()
                Text("\(tipPage + 1) / 4")
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
                Spacer()
                Button("下一条") { tipPage = min(3, tipPage + 1) }
                    .disabled(tipPage == 3)
            }
            .font(.footnote)
        } header: {
            Label("导引", systemImage: "sparkles")
        }
    }

    private func tipRow(_ title: String, _ detail: String) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title)
                .font(.subheadline.weight(.semibold))
            Text(detail)
                .font(.footnote)
                .foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
            Spacer(minLength: 0)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.horizontal, 4)
    }

    // MARK: 重复

    private var repeatSection: some View {
        Section {
            Picker("重复方式", selection: $repeatKind) {
                ForEach(DSRepeatKind.allCases) { kind in
                    Text(kind.title).tag(kind)
                }
            }

            if repeatKind == .weekly {
                weekdayPicker
            }

            if repeatKind != .none {
                DatePicker("到哪天为止", selection: $repeatEnd, in: repeatRange, displayedComponents: .date)
            }
        } header: {
            Text("重复")
        } footer: {
            Text(repeatFooter)
        }
    }

    private var weekdayPicker: some View {
        HStack(spacing: 6) {
            ForEach(0..<7, id: \.self) { index in
                let isOn = repeatWeekdays.contains(index)
                Button {
                    if isOn {
                        repeatWeekdays.remove(index)
                    } else {
                        repeatWeekdays.insert(index)
                    }
                } label: {
                    Text(DSRepeatRule.weekdayTitles[index])
                        .font(.caption.weight(.semibold))
                        .frame(width: 32, height: 32)
                        .foregroundStyle(isOn ? Color.white : Color.primary)
                        .background(isOn ? DSTheme.accent : Color(.tertiarySystemFill), in: Circle())
                }
                .buttonStyle(.plain)
                .accessibilityLabel(DSRepeatRule.weekdayTitle(index))
                .accessibilityAddTraits(isOn ? .isSelected : [])
            }
        }
        .frame(maxWidth: .infinity)
    }

    /// 只在新建自建项目时显示（编辑已有项目不复制）
    private var showsRepeatSection: Bool {
        mode.item == nil && !tutorial
    }

    /// 重复最多只能到 21 天规划范围内的最后一天
    private var planningLimit: Date {
        let today = calendar.startOfDay(for: .now)
        return calendar.date(byAdding: .day, value: DayLifecycle.planningFutureDays, to: today) ?? today
    }

    private var repeatStartDay: Date {
        calendar.startOfDay(for: record.date)
    }

    private var repeatRange: ClosedRange<Date> {
        let lower = repeatStartDay
        let upper = max(lower, planningLimit)
        return lower...upper
    }

    private var repeatFooter: String {
        if repeatKind == .weekly, repeatWeekdays.isEmpty {
            return "每周至少要选一天。"
        }
        if repeatKind == .none {
            return "只添加到这一天。"
        }
        let parts = calendar.dateComponents([.month, .day], from: min(max(repeatEnd, repeatStartDay), repeatRange.upperBound))
        let text: String
        switch repeatKind {
        case .none:
            text = ""
        case .daily:
            text = "保存后会每天复制一次"
        case .weekdays:
            text = "保存后会每个工作日复制一次"
        case .weekly:
            let days = (0...6).filter { repeatWeekdays.contains($0) }
                .map { DSRepeatRule.weekdayTitle($0) }
                .joined(separator: "、")
            text = "保存后会每\(days)复制一次"
        }
        return "\(text)，到 \(parts.month ?? 0)月\(parts.day ?? 0)日为止。最多到 21 天规划范围内，过去和超出范围的天会跳过。"
    }

    private func defaultRepeatEnd() -> Date {
        let start = repeatStartDay
        let fourWeeks = calendar.date(byAdding: .day, value: DSRepeatRule.defaultWeeks * 7, to: start) ?? start
        return min(max(fourWeeks, start), repeatRange.upperBound)
    }

    /// 新建保存后，按重复规则复制到对应的天
    private func applyRepeat(to item: PlannedItem) throws {
        guard repeatKind != .none else { return }
        let end = min(max(repeatEnd, repeatStartDay), repeatRange.upperBound)
        let rule = DSRepeatRule(kind: repeatKind, weekdays: repeatWeekdays, endDay: end)
        let dates = rule.dates(starting: repeatStartDay, calendar: calendar)
        guard !dates.isEmpty else { return }
        _ = try DayLifecycle.copyItem(item, to: dates, context: context, calendar: calendar)
    }

    // MARK: 状态

    private var editedItem: PlannedItem? { mode.item }

    private var isLocked: Bool { record.planLockedAt != nil }

    private var isCustom: Bool {
        guard let item = editedItem else { return true }
        return DayLifecycle.isCustom(item) || DayLifecycle.isTutorial(item)   // 导引项目按自建项目处理
    }

    /// 正在编辑的是导引项目（权重固定为 0，不显示计分区）
    private var isGuideItem: Bool { editedItem.map(DayLifecycle.isTutorial) ?? false }

    private func isRemovable(_ item: PlannedItem) -> Bool {
        DayLifecycle.isCustom(item) || DayLifecycle.isTutorial(item)
    }

    private var kindEditable: Bool { isCustom }

    private var weightEditable: Bool {
        guard let item = editedItem else { return true }
        return DayLifecycle.canEditWeight(item, in: record)
    }

    private var canEditContent: Bool {
        guard let item = editedItem else { return true }
        return DayLifecycle.canEdit(item, in: record, now: .now)
    }

    private var originalWeight: Double {
        editedItem?.weight ?? weight
    }

    private var weightLockReason: String {
        if isLocked {
            return "计划已锁定，权重不能再改。"
        }
        if editedItem?.status == .done {
            return "已完成"
        }
        return "这一项不能改权重。"
    }

    private func kindName(_ kind: ItemKind) -> String {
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

    // MARK: 载入 / 保存

    private func loadIfNeeded() {
        guard !loaded else { return }
        loaded = true
        if let item = editedItem {
            let draft = DSItemDraft(from: item)
            title = draft.title
            kind = draft.kind
            place = draft.place
            weight = draft.weight
            estMinutes = draft.estMinutes ?? 30
            if let startDate = draft.start {
                start = startDate
                end = draft.end ?? startDate.addingTimeInterval(3600)
                showsTime = true
            } else {
                let base = defaultStart()
                start = base
                end = base.addingTimeInterval(3600)
                showsTime = false
            }
        } else if tutorial {
            let suggested = DSTutorial.suggestedDraft
            title = suggested.title
            kind = suggested.kind
            place = suggested.place
            showsTime = false
        } else {
            let base = defaultStart()
            start = base
            end = base.addingTimeInterval(3600)
            showsTime = true
        }

        if mode.item == nil {
            repeatWeekdays = [DSRepeatRule.mondayBasedWeekday(record.date, calendar: calendar)]
            repeatEnd = defaultRepeatEnd()
        }
    }

    private func defaultStart() -> Date {
        if calendar.isDate(record.date, inSameDayAs: .now) {
            let minutes = calendar.component(.minute, from: .now)
            let rounded = ((minutes / 5) + 1) * 5
            let base = calendar.date(bySettingHour: calendar.component(.hour, from: .now),
                                     minute: 0, second: 0, of: .now) ?? .now
            return base.addingTimeInterval(TimeInterval(rounded * 60))
        }
        return calendar.date(bySettingHour: 9, minute: 0, second: 0, of: record.date) ?? record.date
    }

    private func save() {
        let draft = DSItemDraft(
            title: title,
            kind: kind,
            start: showsTime ? start : nil,
            end: showsTime ? end : nil,
            place: place,
            weight: weightEditable ? weight : originalWeight,
            estMinutes: kind == .studyTask ? estMinutes : nil
        )
        do {
            if let item = editedItem {
                try DayLifecycle.updateItem(item, with: draft, in: record, context: context,
                                            calendar: calendar, now: .now)
            } else if tutorial {
                try DayLifecycle.addTutorialItem(draft, to: record, context: context, calendar: calendar)
            } else {
                let item = try DayLifecycle.addItem(draft, to: record, context: context, calendar: calendar)
                try applyRepeat(to: item)
            }
            finish()
        } catch {
            errorText = error.localizedDescription
        }
    }

    private func delete(_ item: PlannedItem) {
        do {
            let wasGuide = DayLifecycle.isTutorial(item)
            try DayLifecycle.deleteItem(item, from: record, context: context, calendar: calendar)
            if wasGuide, let coach {
                // 兜底：在「认识卡片」这一步就进编辑页删掉，也不要卡住导引。
                if coach.step == .card { coach.cardAcknowledged() }
                coach.didDeleteGuideItem()
            }
            finish()
        } catch {
            errorText = error.localizedDescription
        }
    }

    private func giveUp(_ item: PlannedItem) {
        Task {
            await DayLifecycle.giveUp(item, in: record, context: context)
            finish()
        }
    }

    private func finish() {
        onDone()
        dismiss()
    }

    // MARK: 一句话添加

    private func recognize() {
        aiTask?.cancel()
        isParsing = true
        let text = aiText
        aiTask = Task {
            do {
                let draft = try await DeepSeekService.parseItem(text, day: record.date, calendar: calendar)
                guard !Task.isCancelled else { return }
                apply(draft)
            } catch {
                if !Task.isCancelled { errorText = error.localizedDescription }
            }
            isParsing = false
        }
    }

    private func apply(_ draft: DSItemDraft) {
        title = draft.title
        if DSItemDraft.allowedKinds.contains(draft.kind) {
            kind = draft.kind
        }
        place = draft.place
        weight = min(max(draft.weight, 1), DSItemDraft.maxCustomWeight)
        if let startDate = draft.start {
            start = startDate
            end = draft.end ?? startDate.addingTimeInterval(TimeInterval((draft.estMinutes ?? 60) * 60))
            showsTime = true
        } else {
            showsTime = false
        }
        if let est = draft.estMinutes {
            estMinutes = min(max(est, 10), 240)
        }
    }
}

// MARK: - 预览

#Preview("添加项目") {
    ItemEditorPreview(mode: .add)
}

#Preview("编辑项目 · 深色") {
    ItemEditorPreview(mode: .edit(DSPreviewItem.firstEditable()))
        .preferredColorScheme(.dark)
}

private struct ItemEditorPreview: View {
    let mode: DSEditorMode

    var body: some View {
        ItemEditorView(mode: mode, record: PreviewData.day, calendar: PreviewData.calendar, onDone: {})
            .modelContainer(PreviewData.container)
    }
}

@MainActor
private enum DSPreviewItem {
    static func firstEditable() -> PlannedItem {
        DayLifecycle.orderedItems(PreviewData.day).first { $0.kind == .studyTask } ?? PlannedItem(itemId: "preview", title: "示例")
    }
}
