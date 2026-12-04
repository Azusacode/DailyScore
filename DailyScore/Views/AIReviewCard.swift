// DailyScore/Views/AIReviewCard.swift
import SwiftUI

/// 今日页底部的 AI 点评：按日期缓存，未启用或没有 Key 时什么都不显示。
struct AIReviewCard: View {
    let record: DayRecord
    var calendar: Calendar = .current

    @AppStorage private var review: String
    @Environment(\.colorScheme) private var colorScheme

    @State private var available = DeepSeekService.isEnabled && DeepSeekService.hasKey
    @State private var isGenerating = false
    @State private var errorText: String?
    @State private var task: Task<Void, Never>?

    init(record: DayRecord, calendar: Calendar = .current) {
        self.record = record
        self.calendar = calendar
        _review = AppStorage(wrappedValue: "", Self.storageKey(for: record.date, calendar: calendar))
    }

    var body: some View {
        Group {
            if available {
                card
            }
        }
        .onAppear {
            available = DeepSeekService.isEnabled && DeepSeekService.hasKey
        }
        .onDisappear {
            task?.cancel()
        }
    }

    private var card: some View {
        VStack(alignment: .leading, spacing: DSTheme.Spacing.sm) {
            HStack {
                Label("AI 点评", systemImage: "sparkles")
                    .font(.headline)
                Spacer()
                if !review.isEmpty && !isGenerating {
                    Button("重新生成") { generate() }
                        .font(.footnote)
                }
            }

            if isGenerating {
                HStack(spacing: DSTheme.Spacing.xs) {
                    ProgressView()
                    Text("正在生成…")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
            } else if !review.isEmpty {
                Text(review)
                    .font(.callout)
                    .foregroundStyle(.primary)
            } else {
                Button {
                    generate()
                } label: {
                    Label("生成今日点评", systemImage: "wand.and.stars")
                }
                .buttonStyle(.borderedProminent)
                .controlSize(.regular)
            }

            if let errorText {
                VStack(alignment: .leading, spacing: 6) {
                    Text(errorText)
                        .font(.footnote)
                        .foregroundStyle(.red)
                    Button("重试") { generate() }
                        .font(.footnote)
                }
            }

            if review.isEmpty && !isGenerating && hourOfDay < 21 {
                Text("建议晚上再生成，点评更完整")
                    .font(.caption2)
                    .foregroundStyle(.secondary)
            }
        }
        .padding(DSTheme.Spacing.md)
        .frame(maxWidth: .infinity, alignment: .leading)
        .dsCard(colorScheme)
    }

    private var hourOfDay: Int {
        calendar.component(.hour, from: .now)
    }

    private func generate() {
        task?.cancel()
        isGenerating = true
        errorText = nil
        task = Task {
            do {
                let summary = DSDaySummary(record: record, calendar: calendar)
                let text = try await DeepSeekService.dailyReview(summary)
                guard !Task.isCancelled else { return }
                review = text
            } catch {
                if !Task.isCancelled {
                    errorText = error.localizedDescription
                }
            }
            isGenerating = false
        }
    }

    private static func storageKey(for date: Date, calendar: Calendar) -> String {
        let parts = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "ds.ai.review.%04d-%02d-%02d",
                      parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
    }
}

// MARK: - 预览

#Preview("AI 点评 · 未启用") {
    AIReviewPreview(seeded: false)
}

#Preview("AI 点评 · 有缓存 · 深色") {
    AIReviewPreview(seeded: true)
        .preferredColorScheme(.dark)
}

private struct AIReviewPreview: View {
    let seeded: Bool

    init(seeded: Bool) {
        self.seeded = seeded
        if seeded {
            DeepSeekService.isEnabled = true
            let calendar = PreviewData.calendar
            let parts = calendar.dateComponents([.year, .month, .day], from: PreviewData.day.date)
            let key = String(format: "ds.ai.review.%04d-%02d-%02d",
                             parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
            UserDefaults.standard.set(
                "今天课程都按时到了，学习任务的计时也够，主要失分在晚上健身没去。明天把健身排在晚饭前，先练再吃，别拖到 22 点以后。",
                forKey: key
            )
        }
    }

    var body: some View {
        VStack {
            AIReviewCard(record: PreviewData.day, calendar: PreviewData.calendar)
        }
        .padding(DSTheme.Spacing.md)
        .frame(maxHeight: .infinity)
        .background(DSTheme.pageFill)
    }
}
