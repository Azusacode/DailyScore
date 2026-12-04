// DailyScore/Views/MorningConfirmView.swift
import SwiftData
import SwiftUI

/// 早间确认：逐项开关、添加/编辑/删除项目、实时权重提示，锁定后只读。
struct MorningConfirmView: View {
    let day: DayRecord
    let suggestedWeight: Double

    var onLock: () -> Void
    var calendar: Calendar = .current

    @Environment(\.modelContext) private var context
    @State private var editorMode: DSEditorMode?
    @State private var errorText: String?

    private var ordered: [PlannedItem] { DayLifecycle.orderedItems(day) }
    private var isLocked: Bool { day.planLockedAt != nil }

    private var selectedWeight: Double {
        ordered
            .filter { $0.kind != .notice && $0.included }
            .reduce(0) { $0 + $1.weight }
    }

    private var ratio: Double {
        suggestedWeight > 0 ? selectedWeight / suggestedWeight : 1
    }

    private var isLow: Bool { ratio < ScoringRules.default.minPlanRatio }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Button {
                        editorMode = .add
                    } label: {
                        Label("添加项目", systemImage: "plus.circle.fill")
                    }
                }

                Section {
                    ForEach(ordered) { item in
                        projectRow(item)
                    }
                } header: {
                    Text("今日项目")
                } footer: {
                    Text("关掉今天不做的项目。被关掉的项目不计分，计划权重低于建议的 80% 会拿不到早间分。")
                }
            }
            .navigationTitle("早间确认")
            .navigationBarTitleDisplayMode(.inline)
            .safeAreaInset(edge: .bottom) {
                summaryBar
            }
            .sheet(item: $editorMode) { mode in
                ItemEditorView(mode: mode, record: day, calendar: calendar, onDone: {
                    editorMode = nil
                })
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
    }

    // MARK: 行

    private func projectRow(_ item: PlannedItem) -> some View {
        HStack(spacing: DSTheme.Spacing.sm) {
            VStack(alignment: .leading, spacing: 3) {
                Text(item.title)
                    .strikethrough(!item.included, color: .secondary)
                HStack(spacing: 6) {
                    Text(DSFormat.range(start: item.start, end: item.end, calendar: calendar))
                    if item.kind == .studyTask {
                        Text(DSTrack.title(item.track))
                    }
                    Text("权重 \(DSFormat.points(item.weight))")
                }
                .font(.caption)
                .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .contentShape(Rectangle())
            .onTapGesture {
                if canEdit(item) {
                    editorMode = .edit(item)
                }
            }

            Toggle("", isOn: Binding(
                get: { item.included },
                set: { item.included = $0 }
            ))
            .labelsHidden()
            .disabled(isLocked)
            .accessibilityLabel("计入今天：\(item.title)")
        }
        .swipeActions(edge: .trailing, allowsFullSwipe: false) {
            if canDelete(item) {
                Button(role: .destructive) {
                    delete(item)
                } label: {
                    Label(
                        DayLifecycle.isCustom(item) ? "删除" : "不计入",
                        systemImage: "trash"
                    )
                }
            }
        }
    }

    // MARK: 底部

    private var summaryBar: some View {
        VStack(alignment: .leading, spacing: DSTheme.Spacing.xs) {
            HStack(alignment: .firstTextBaseline) {
                Text("已选权重 \(DSFormat.points(selectedWeight))")
                    .font(.subheadline.weight(.semibold))
                Text("/ 建议 \(DSFormat.points(suggestedWeight))")
                    .font(.subheadline)
                    .foregroundStyle(.secondary)
                Spacer()
                Text("\(Int((ratio * 100).rounded()))%")
                    .font(.subheadline.weight(.semibold).monospacedDigit())
                    .foregroundStyle(isLow ? Color.red : Color.green)
            }

            ProgressView(value: min(max(ratio, 0), 1))
                .tint(isLow ? .red : .green)

            if isLow {
                Label("低于 80%：拿不到早间分，且满分上限会降低",
                      systemImage: "exclamationmark.triangle.fill")
                    .font(.footnote)
                    .foregroundStyle(.red)
            }

            if isLocked {
                Label(
                    "已于 \(day.planLockedAt.map { DSFormat.time($0, calendar: calendar) } ?? "") 锁定，计划只读",
                    systemImage: "lock.fill"
                )
                .font(.footnote)
                .foregroundStyle(.secondary)
            } else {
                Button {
                    onLock()
                } label: {
                    Text("锁定今日计划")
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.large)
            }
        }
        .padding(DSTheme.Spacing.md)
        .background(.bar)
    }

    // MARK: 操作与判断

    private func canEdit(_ item: PlannedItem) -> Bool {
        DayLifecycle.canEdit(item, in: day, now: .now)
    }

    private func canDelete(_ item: PlannedItem) -> Bool {
        DayLifecycle.canDelete(item, in: day)
    }

    private func delete(_ item: PlannedItem) {
        do {
            try DayLifecycle.deleteItem(item, from: day, context: context, calendar: calendar)
        } catch {
            errorText = error.localizedDescription
        }
    }
}

// MARK: - 预览

#Preview("早间确认") {
    MorningConfirmPreview(locked: false)
}

#Preview("早间确认 · 已锁定 · 深色") {
    MorningConfirmPreview(locked: true)
        .preferredColorScheme(.dark)
}

private struct MorningConfirmPreview: View {
    let locked: Bool

    var body: some View {
        let source = PreviewData.day
        let day = DSConfirmPreviewData.copy(of: source, locked: locked)
        MorningConfirmView(
            day: day,
            suggestedWeight: source.suggestedWeight,
            onLock: {},
            calendar: PreviewData.calendar
        )
    }
}

@MainActor
private enum DSConfirmPreviewData {
    static func copy(of source: DayRecord, locked: Bool) -> DayRecord {
        let record = DayRecord(
            date: source.date,
            planLockedAt: locked ? source.planLockedAt : nil,
            suggestedWeight: source.suggestedWeight
        )
        record.items = DayLifecycle.orderedItems(source).map { item in
            PlannedItem(
                itemId: item.itemId,
                title: item.title,
                kindRaw: item.kindRaw,
                placeRaw: item.placeRaw,
                start: item.start,
                end: item.end,
                weight: item.weight,
                estMinutes: item.estMinutes,
                track: item.track,
                strongAlert: item.strongAlert,
                included: item.included,
                statusRaw: item.statusRaw,
                completedAt: item.completedAt,
                locationMatchRaw: item.locationMatchRaw,
                focusSeconds: item.focusSeconds,
                focusStartedAt: item.focusStartedAt
            )
        }
        return record
    }
}
