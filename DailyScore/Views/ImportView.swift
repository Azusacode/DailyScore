// DailyScore/Views/ImportView.swift
import Foundation
import SwiftUI
import UniformTypeIdentifiers

/// 导入周计划备份：选文件 → 校验 → 写入快照。真正做什么由 `onImport` 决定。
struct ImportView: View {
    var onImport: (Data) throws -> String

    @State private var isPicking = false
    @State private var status: DSImportStatus = .idle

    var body: some View {
        List {
            Section {
                step(1, "在 iPhone 的 Safari 打开周时间安排表")
                step(2, "点「备份数据」")
                step(3, "存到「文件」")
                step(4, "回到这里选择那个 JSON 文件")
            } header: {
                Text("操作步骤")
            }

            Section {
                Button {
                    isPicking = true
                } label: {
                    Label("选择 JSON 文件", systemImage: "doc.badge.plus")
                }

                switch status {
                case .idle:
                    Text("还没有导入文件")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                case .success(let summary):
                    Label(summary, systemImage: "checkmark.circle.fill")
                        .font(.footnote)
                        .foregroundStyle(.green)
                case .failure(let message):
                    Label(message, systemImage: "xmark.octagon.fill")
                        .font(.footnote)
                        .foregroundStyle(.red)
                }
            } header: {
                Text("导入")
            } footer: {
                Text("只接受从网页导出的第 4 版快照；导入后新数据用于生成之后的计划。")
            }
        }
        .navigationTitle("计划数据")
        .navigationBarTitleDisplayMode(.inline)
        .fileImporter(
            isPresented: $isPicking,
            allowedContentTypes: [.json]
        ) { result in
            switch result {
            case .success(let url):
                handle(url)
            case .failure(let error):
                status = .failure(error.localizedDescription)
            }
        }
    }

    private func step(_ index: Int, _ text: String) -> some View {
        HStack(alignment: .firstTextBaseline, spacing: 10) {
            Text("\(index)")
                .font(.caption.weight(.bold))
                .foregroundStyle(.white)
                .frame(width: 20, height: 20)
                .background(Color.accentColor, in: Circle())
                .accessibilityHidden(true)
            Text(text)
                .font(.callout)
        }
    }

    private func handle(_ url: URL) {
        let scoped = url.startAccessingSecurityScopedResource()
        defer {
            if scoped { url.stopAccessingSecurityScopedResource() }
        }
        do {
            let data = try Data(contentsOf: url)
            let summary = try onImport(data)
            status = .success(summary)
        } catch {
            status = .failure(error.localizedDescription)
        }
    }
}

// MARK: - 导入状态与默认实现

private enum DSImportStatus {
    case idle
    case success(String)
    case failure(String)
}

enum DSImportError: LocalizedError {
    case invalid([String])

    var errorDescription: String? {
        switch self {
        case .invalid(let issues):
            let head = issues.prefix(5).joined(separator: "\n")
            let tail = issues.count > 5 ? "\n…共 \(issues.count) 处问题" : ""
            return "数据有问题：\n\(head)\(tail)"
        }
    }
}

/// 默认导入：校验快照后写入 Application Support，供 PlannerBridge 下次生成使用。
enum DSImportService {
    static func importSnapshot(_ data: Data) throws -> String {
        let snapshot = try PlannerSnapshot.load(from: data)
        let issues = snapshot.validate()
        guard issues.isEmpty else { throw DSImportError.invalid(issues) }

        let url = PlannerBridge.importedSnapshotURL
        try FileManager.default.createDirectory(
            at: url.deletingLastPathComponent(),
            withIntermediateDirectories: true
        )
        try data.write(to: url, options: .atomic)

        return "已导入 \(snapshot.weeks.count) 周 · \(snapshot.rules.count) 条规则 · \(snapshot.customTasks.count) 个任务"
    }
}

// MARK: - 预览

#Preview("导入") {
    NavigationStack {
        ImportView { data in
            "已读取 \(data.count) 字节"
        }
    }
}
