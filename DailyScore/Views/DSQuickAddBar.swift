// DailyScore/Views/DSQuickAddBar.swift
// 随手记：想到一件事就写一行、回车加进这一天（今天锁定后也能加）。
// 「15:30 去邮局」会排在 15:30；不写时间就放进「随时」。加进来以后和其他项目一样能编辑、滑动删除。
import SwiftData
import SwiftUI

struct DSQuickAddBar: View {
    let record: DayRecord
    var calendar: Calendar = .current

    @Environment(\.modelContext) private var context
    @Environment(\.colorScheme) private var colorScheme
    @State private var text = ""
    @State private var added: String?
    @FocusState private var focused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: DSTheme.Spacing.sm) {
                Image(systemName: "square.and.pencil")
                    .foregroundStyle(DSTheme.accent)
                TextField("想到什么就写下来，例如「15:30 去邮局」", text: $text)
                    .focused($focused)
                    .submitLabel(.done)
                    .onSubmit(add)
                if !text.trimmingCharacters(in: .whitespaces).isEmpty {
                    Button("添加", action: add)
                        .font(.subheadline.weight(.semibold))
                }
            }
            .padding(.horizontal, DSTheme.Spacing.md)
            .padding(.vertical, 12)
            .dsCard(colorScheme)

            if let added {
                Text("已添加「\(added)」，左滑可以删除，右滑可以编辑")
                    .font(.caption)
                    .foregroundStyle(.secondary)
                    .padding(.horizontal, 4)
                    .transition(.opacity)
            }
        }
        .animation(.snappy, value: added)
    }

    private func add() {
        let line = text
        guard let item = try? DayLifecycle.quickAdd(line, to: record, context: context, calendar: calendar) else { return }
        text = ""
        focused = false           // 加完收起键盘
        added = item.title
        Task {
            try? await Task.sleep(for: .seconds(3))
            if added == item.title { added = nil }
        }
    }
}
