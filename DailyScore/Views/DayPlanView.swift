// DailyScore/Views/DayPlanView.swift
// 某一天的计划：可提前规划未来几天；过去只读，未来不显示打卡按钮。
// 顶部可以「前一天 / 后一天」切换，不用退回周视图。
import SwiftData
import SwiftUI

struct DayPlanView: View {
    var calendar: Calendar = .current
    var now: Date = .now

    @Environment(\.modelContext) private var context
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.dismiss) private var dismiss

    @State private var date: Date
    @State private var record: DayRecord?
    @State private var items: [PlannedItem] = []
    @State private var score: DayScore?
    @State private var loaded = false
    @State private var editorMode: DSEditorMode?
    @State private var copyTarget: PlannedItem?
    @State private var moveTarget: PlannedItem?
    @State private var showAIPlan = false
    @State private var errorText: String?

    init(date: Date, calendar: Calendar = .current, now: Date = .now) {
        self.calendar = calendar
        self.now = now
        _date = State(initialValue: calendar.startOfDay(for: date))
    }

    private var role: DSDayRole { DayLifecycle.role(of: date, now: now, calendar: calendar) }
    private var canPlan: Bool { record.map { DayLifecycle.canPlan($0, now: now, calendar: calendar) } ?? false }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: DSTheme.Spacing.md) {
                daySwitcher

                if role == .future {
                    Text("提前规划的项目到那天早上会出现在今日页，确认（锁定）后开始计分。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 2)
                } else if role == .today {
                    Text("这里是计划调整；签到、计时和完成请回「今日」页。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                        .padding(.horizontal, 2)
                }

                if let record {
                    planHeader(record)
                    if canPlan {
                        DSQuickAddBar(record: record, calendar: calendar)
                    }
                    if items.isEmpty, role == .future {
                        emptyFuture
                    } else {
                        ForEach(items, id: \.itemId) { item in
                            row(item, in: record)
                        }
                    }
                } else if loaded {
                    ContentUnavailableView(
                        "这一天没有记录",
                        systemImage: "calendar.badge.exclamationmark",
                        description: Text("过去的日子没有生成过计划")
                    )
                    .padding(.top, DSTheme.Spacing.lg)
                } else {
                    ProgressView()
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, DSTheme.Spacing.lg)
                }
            }
            .padding(.horizontal, DSTheme.Spacing.md)
            .padding(.vertical, DSTheme.Spacing.sm)
        }
        .background(DSTheme.pageFill)
        .scrollDismissesKeyboard(.immediately)
        .navigationTitle("计划")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("关闭") { dismiss() }
            }
            if canPlan, record != nil {
                ToolbarItem(placement: .topBarTrailing) {
                    Button {
                        editorMode = .add
                    } label: {
                        Image(systemName: "plus")
                    }
                    .accessibilityLabel("添加项目")
                }
            }
        }
        .task { load() }
        .onChange(of: date) { _, _ in
            record = nil
            items = []
            score = nil
            loaded = false
            load()
        }
        .sheet(item: $editorMode) { mode in
            if let record {
                ItemEditorView(mode: mode, record: record, calendar: calendar, onDone: {
                    editorMode = nil
                    load()
                })
            }
        }
        .sheet(item: $copyTarget) { item in
            CopyToDaysView(item: item, calendar: calendar)
        }
        .sheet(item: $moveTarget) { item in
            MoveToDayView(item: item, calendar: calendar, now: now, onMoved: { load() })
        }
        .sheet(isPresented: $showAIPlan) {
            AIPlanSheet(calendar: calendar, now: now, onDone: { load() })
        }
        .alert("操作失败", isPresented: Binding(
            get: { errorText != nil },
            set: { if !$0 { errorText = nil } }
        )) {
            Button("好", role: .cancel) {}
        } message: {
            Text(errorText ?? "")
        }
    }

    // MARK: 顶部切换

    private var daySwitcher: some View {
        HStack(spacing: DSTheme.Spacing.sm) {
            Button {
                step(-1)
            } label: {
                HStack(spacing: 4) {
                    Image(systemName: "chevron.left")
                    Text("前一天")
                }
            }
            .buttonStyle(.bordered)
            .controlSize(.small)
            .disabled(!canStep(-1))

            Spacer(minLength: 0)

            VStack(spacing: 1) {
                Text(title)
                    .font(.headline)
                Text(subtitle)
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }

            Spacer(minLength: 0)

            Button {
                step(1)
            } label: {
                HStack(spacing: 4) {
                    Text("后一天")
                    Image(systemName: "chevron.right")
                }
            }
            .buttonStyle(.bordered)
            .controlSize(.small)
            .disabled(!canStep(1))
        }
    }

    private func canStep(_ value: Int) -> Bool {
        guard let target = calendar.date(byAdding: .day, value: value, to: date) else { return false }
        return isInPlanningRange(target)
    }

    private func isInPlanningRange(_ target: Date) -> Bool {
        let today = calendar.startOfDay(for: now)
        let earliest = calendar.date(byAdding: .day, value: -DayLifecycle.planningPastDays, to: today) ?? today
        let latest = calendar.date(byAdding: .day, value: DayLifecycle.planningFutureDays, to: today) ?? today
        return target >= earliest && target <= latest
    }

    private func step(_ value: Int) {
        guard canStep(value),
              let target = calendar.date(byAdding: .day, value: value, to: date) else { return }
        date = calendar.startOfDay(for: target)
    }

    private var title: String {
        let parts = calendar.dateComponents([.month, .day], from: date)
        return "\(parts.month ?? 0)月\(parts.day ?? 0)日"
    }

    private var subtitle: String {
        let parts = calendar.dateComponents([.weekday], from: date)
        let names = ["日", "一", "二", "三", "四", "五", "六"]
        let weekday = max(0, min(6, (parts.weekday ?? 1) - 1))
        let roleText: String
        switch role {
        case .today: roleText = "今天"
        case .future: roleText = "未来"
        case .past: roleText = "过去"
        }
        return "周\(names[weekday]) · \(roleText)"
    }

    // MARK: 计划

    private var visibleItems: [PlannedItem] {
        items.filter { $0.kind != .notice }
    }

    private func planHeader(_ record: DayRecord) -> some View {
        HStack(alignment: .firstTextBaseline) {
            Text("计划 \(visibleItems.count) 项")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.secondary)
            Spacer(minLength: 0)
            if role == .future {
                let planned = record.items.filter { $0.kind != .notice && $0.included }
                Text("权重 \(DSFormat.points(planned.reduce(0) { $0 + $1.weight }))")
                    .font(.caption.monospacedDigit())
                    .foregroundStyle(.secondary)
            } else if let score {
                Text("\(score.total) 分 · \(score.grade)")
                    .font(.subheadline.monospacedDigit().weight(.semibold))
                    .foregroundStyle(DSTheme.gradeColor(score.grade))
            }
        }
        .padding(.horizontal, 2)
    }

    private var emptyFuture: some View {
        VStack(spacing: DSTheme.Spacing.sm) {
            Image(systemName: "calendar.badge.plus")
                .font(.system(size: 34))
                .foregroundStyle(.secondary)
            Text("还没有安排")
                .font(.headline)
            Text("给这一天加几项，或者让 AI 帮你排。")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)
            HStack(spacing: DSTheme.Spacing.sm) {
                Button {
                    editorMode = .add
                } label: {
                    Label("添加", systemImage: "plus")
                }
                .buttonStyle(.borderedProminent)

                Button {
                    showAIPlan = true
                } label: {
                    Label("一句话规划", systemImage: "sparkles")
                }
                .buttonStyle(.bordered)
            }
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, DSTheme.Spacing.lg)
        .background(DSTheme.cardFill, in: RoundedRectangle(cornerRadius: DSTheme.Radius.card))
    }

    private func row(_ item: PlannedItem, in record: DayRecord) -> some View {
        let actions = DSItemMenu.actions(for: item, in: record, now: now)
        let editable = canPlan && actions.contains(.edit)
        let deletable = canPlan && actions.contains(.delete)
        let movable = canPlan && item.kind != .notice
            && DayLifecycle.canDelete(item, in: record) && !DayLifecycle.isTutorial(item)

        return ItemRowView(
            item: item,
            entry: entry(for: item),
            now: now,
            calendar: calendar,
            allowsActions: false,
            onCheckIn: { _ in },
            onStartFocus: { _ in },
            onStopFocus: { _ in },
            onComplete: { _ in },
            onOpenEditor: editable ? { editorMode = .edit(item) } : nil
        )
        .dsSwipeActions(
            deleteTitle: "删除",
            onEdit: editable ? { editorMode = .edit(item) } : nil,
            onDelete: deletable ? { delete(item, in: record) } : nil
        )
        .contextMenu {
            if editable {
                Button {
                    editorMode = .edit(item)
                } label: {
                    Label("编辑", systemImage: "pencil")
                }
            }
            if movable {
                Button {
                    moveTarget = item
                } label: {
                    Label("移到其他天…", systemImage: "arrow.left.arrow.right")
                }
            }
            if canPlan, item.kind != .notice, !DayLifecycle.isTutorial(item) {
                Button {
                    copyTarget = item
                } label: {
                    Label("复制到其他天…", systemImage: "calendar.badge.plus")
                }
            }
            if item.kind != .notice, !DayLifecycle.isTutorial(item) {
                DSQuietItemButton(itemId: item.itemId, title: item.title, start: item.start, end: item.end,
                                  now: now, calendar: calendar)
            }
            if deletable {
                Button(role: .destructive) {
                    delete(item, in: record)
                } label: {
                    Label("删除", systemImage: "trash")
                }
            }
        }
    }

    private func entry(for item: PlannedItem) -> ItemScore? {
        guard let index = items.firstIndex(where: { $0.itemId == item.itemId }),
              let score, index < score.breakdown.count else { return nil }
        return score.breakdown[index]
    }

    // MARK: 数据

    private func load() {
        do {
            let record = try DayLifecycle.dayForPlanning(date, now: now, context: context, calendar: calendar)
            self.record = record
            if let record {
                items = DayLifecycle.orderedItems(record)
                score = DayLifecycle.score(record, calendar: calendar).score
            } else {
                items = []
                score = nil
            }
            loaded = true
        } catch {
            errorText = error.localizedDescription
            loaded = true
        }
    }

    private func delete(_ item: PlannedItem, in record: DayRecord) {
        do {
            try DayLifecycle.deleteItem(item, from: record, context: context, calendar: calendar)
            load()
        } catch {
            errorText = error.localizedDescription
        }
    }
}

// MARK: - 预览

#Preview("某天计划") {
    NavigationStack {
        DayPlanView(date: PreviewData.day.date, calendar: PreviewData.calendar)
    }
    .modelContainer(PreviewData.container)
}

#Preview("某天计划 · 深色") {
    NavigationStack {
        DayPlanView(date: PreviewData.day.date, calendar: PreviewData.calendar)
    }
    .modelContainer(PreviewData.container)
    .preferredColorScheme(.dark)
}
