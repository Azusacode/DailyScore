// DailyScore/Views/DSStatsCategories.swift
// 统计页「学习任务完成率」的学习线分类：
// - 内置分类来自 tracks.json（只显示存在的）+ 自定义 my；
// - 可以新建自定义分类（名称 + 标题关键词 + 颜色），删除、重排；
// - 保存在 UserDefaults："ds.stats.categories"（Codable JSON）、"ds.stats.hiddenTracks"。
// 归类与比例都是纯函数，方便测试。
import Foundation
import SwiftUI
import UIKit

struct DSStatsCategory: Identifiable, Codable, Equatable, Hashable, Sendable {
    var id: String
    var name: String
    var keywords: [String]
    var colorHex: String

    /// 内置分类的 id 是 tracks.json 的 track 或 my；自定义分类用 "c:" 前缀。
    var isCustom: Bool { id.hasPrefix(DSStatsCategoryStore.customPrefix) }

    var color: Color {
        DSColorHex.color(from: colorHex) ?? .gray
    }
}

// MARK: - 存取

enum DSStatsCategoryStore {
    static let customPrefix = "c:"
    static let categoriesKey = "ds.stats.categories"
    static let hiddenTracksKey = "ds.stats.hiddenTracks"

    /// 内置学习线的顺序：只保留 tracks.json 里存在的，外加 my。
    static let builtInOrder = ["dk", "ip", "iw", "my"]

    static func trackIDs(from data: Data) -> [String] {
        guard let root = (try? JSONSerialization.jsonObject(with: data)) as? [String: Any],
              let tracks = root["tracks"] as? [[String: Any]] else { return [] }
        return tracks.compactMap { $0["id"] as? String }
    }

    static func availableBuiltInTrackIDs(bundle: Bundle = .main) -> [String] {
        let present: [String]
        if let url = bundle.url(forResource: "tracks", withExtension: "json"),
           let data = try? Data(contentsOf: url) {
            present = trackIDs(from: data)
        } else {
            present = []
        }
        return builtInOrder.filter { id in
            id == "my" || present.contains(id)
        }
    }

    @MainActor
    static func builtInCategories(bundle: Bundle = .main) -> [DSStatsCategory] {
        availableBuiltInTrackIDs(bundle: bundle).map { id in
            DSStatsCategory(
                id: id,
                name: DSTrack.title(id),
                keywords: [],
                colorHex: DSColorHex.hex(for: DSTheme.trackColor(id))
            )
        }
    }

    static func loadCustom(defaults: UserDefaults = .standard) -> [DSStatsCategory] {
        guard let data = defaults.data(forKey: categoriesKey),
              let saved = try? JSONDecoder().decode([DSStatsCategory].self, from: data) else {
            return []
        }
        return saved.filter(\.isCustom)
    }

    static func saveCustom(_ categories: [DSStatsCategory], defaults: UserDefaults = .standard) {
        let custom = categories.filter(\.isCustom)
        guard let data = try? JSONEncoder().encode(custom) else { return }
        defaults.set(data, forKey: categoriesKey)
    }

    /// 内置分类 + 已保存的自定义分类。
    @MainActor
    static func categories(bundle: Bundle = .main, defaults: UserDefaults = .standard) -> [DSStatsCategory] {
        builtInCategories(bundle: bundle) + loadCustom(defaults: defaults)
    }

    static func loadHiddenIDs(defaults: UserDefaults = .standard) -> Set<String> {
        guard let data = defaults.data(forKey: hiddenTracksKey),
              let saved = try? JSONDecoder().decode([String].self, from: data) else {
            return []
        }
        return Set(saved)
    }

    static func saveHiddenIDs(_ ids: Set<String>, defaults: UserDefaults = .standard) {
        guard let data = try? JSONEncoder().encode(ids.sorted()) else { return }
        defaults.set(data, forKey: hiddenTracksKey)
    }
}

// MARK: - 颜色

enum DSColorHex {
    static func color(from hex: String) -> Color? {
        var text = hex.trimmingCharacters(in: .whitespacesAndNewlines)
        if text.hasPrefix("#") { text.removeFirst() }
        guard text.count == 6, let value = UInt32(text, radix: 16) else { return nil }
        return Color(
            red: Double((value >> 16) & 0xFF) / 255,
            green: Double((value >> 8) & 0xFF) / 255,
            blue: Double(value & 0xFF) / 255
        )
    }

    /// 内置颜色转 #RRGGBB（浅色模式下的值）。
    @MainActor
    static func hex(for color: Color) -> String {
        let ui = UIColor(color)
        var red: CGFloat = 0
        var green: CGFloat = 0
        var blue: CGFloat = 0
        var alpha: CGFloat = 0
        if ui.getRed(&red, green: &green, blue: &blue, alpha: &alpha) {
            return String(format: "#%02X%02X%02X",
                          Int((red * 255).rounded()),
                          Int((green * 255).rounded()),
                          Int((blue * 255).rounded()))
        }
        var white: CGFloat = 0
        if ui.getWhite(&white, alpha: &alpha) {
            let value = Int((white * 255).rounded())
            return String(format: "#%02X%02X%02X", value, value, value)
        }
        return "#3D4FC4"
    }
}

// MARK: - 纯计算

/// 统计只看这些字段：标题、学习线、是否计分、是否完成。
struct DSStatsCategoryItem: Equatable, Sendable {
    var title: String
    var track: String?
    var isScored: Bool
    var isDone: Bool
}

enum DSStatsCategoryMath {
    /// 「数学 微积分,线代」→ ["数学", "微积分", "线代"]
    static func keywords(from text: String) -> [String] {
        var result: [String] = []
        for part in text.split(whereSeparator: { $0.isWhitespace || $0 == "," || $0 == "，" }) {
            let keyword = String(part).trimmingCharacters(in: .whitespacesAndNewlines)
            guard !keyword.isEmpty, !result.contains(keyword) else { continue }
            result.append(keyword)
        }
        return result
    }

    /// 自定义分类按标题包含任一关键词归类；内置分类按学习线归类。
    static func matches(_ item: DSStatsCategoryItem, _ category: DSStatsCategory) -> Bool {
        guard item.isScored else { return false }
        if category.isCustom {
            let keywords = category.keywords.filter { !$0.isEmpty }
            guard !keywords.isEmpty else { return false }
            return keywords.contains { item.title.localizedCaseInsensitiveContains($0) }
        }
        return item.track == category.id
    }

    /// 完成比例；分类里没有项目时返回 nil（界面显示「—」）。
    static func rate(items: [DSStatsCategoryItem], category: DSStatsCategory) -> Double? {
        let matched = items.filter { matches($0, category) }
        guard !matched.isEmpty else { return nil }
        return Double(matched.filter(\.isDone).count) / Double(matched.count)
    }

    static func count(items: [DSStatsCategoryItem], category: DSStatsCategory) -> (done: Int, total: Int) {
        let matched = items.filter { matches($0, category) }
        return (matched.filter(\.isDone).count, matched.count)
    }
}

// MARK: - 编辑

/// 勾选显示哪些学习线；自定义分类可以添加、删除、拖动排序。
struct DSStatsCategoryEditor: View {
    let builtIns: [DSStatsCategory]
    let initialCustoms: [DSStatsCategory]
    let initialHidden: Set<String>
    let onChange: ([DSStatsCategory], Set<String>) -> Void

    @Environment(\.dismiss) private var dismiss
    @State private var customs: [DSStatsCategory]
    @State private var hidden: Set<String>
    @State private var showingAdd = false

    init(
        builtIns: [DSStatsCategory],
        initialCustoms: [DSStatsCategory],
        initialHidden: Set<String>,
        onChange: @escaping ([DSStatsCategory], Set<String>) -> Void
    ) {
        self.builtIns = builtIns
        self.initialCustoms = initialCustoms
        self.initialHidden = initialHidden
        self.onChange = onChange
        _customs = State(initialValue: initialCustoms)
        _hidden = State(initialValue: initialHidden)
    }

    var body: some View {
        List {
            Section {
                ForEach(builtIns + customs) { category in
                    Toggle(isOn: visibleBinding(category)) {
                        HStack(spacing: 8) {
                            Circle()
                                .fill(category.color)
                                .frame(width: 10, height: 10)
                            Text(category.name)
                        }
                    }
                }
            } header: {
                Text("显示")
            } footer: {
                Text("关掉的学习线不会出现在完成率里。")
            }

            Section {
                ForEach(customs) { category in
                    VStack(alignment: .leading, spacing: 2) {
                        HStack(spacing: 8) {
                            Circle()
                                .fill(category.color)
                                .frame(width: 10, height: 10)
                            Text(category.name)
                                .font(.body)
                        }
                        Text(category.keywords.joined(separator: " · "))
                            .font(.caption)
                            .foregroundStyle(.secondary)
                    }
                    .padding(.vertical, 2)
                }
                .onDelete(perform: delete)
                .onMove(perform: move)

                Button {
                    showingAdd = true
                } label: {
                    Label("添加分类", systemImage: "plus")
                }
            } header: {
                Text("自定义分类")
            } footer: {
                Text("统计时项目标题包含任一关键词就算进这个分类；同一项可以进多个分类。左滑删除，点右上角「编辑」拖动排序。")
            }
        }
        .navigationTitle("学习任务完成率")
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .cancellationAction) {
                Button("关闭") { dismiss() }
            }
            ToolbarItem(placement: .topBarTrailing) {
                EditButton()
            }
        }
        .sheet(isPresented: $showingAdd) {
            DSStatsCategoryForm { category in
                customs.append(category)
                commit()
            }
        }
    }

    private func visibleBinding(_ category: DSStatsCategory) -> Binding<Bool> {
        Binding(
            get: { !hidden.contains(category.id) },
            set: { visible in
                if visible {
                    hidden.remove(category.id)
                } else {
                    hidden.insert(category.id)
                }
                commit()
            }
        )
    }

    private func delete(at offsets: IndexSet) {
        customs.remove(atOffsets: offsets)
        commit()
    }

    private func move(from source: IndexSet, to destination: Int) {
        customs.move(fromOffsets: source, toOffset: destination)
        commit()
    }

    private func commit() {
        onChange(customs, hidden)
    }
}

private struct DSStatsCategoryForm: View {
    @Environment(\.dismiss) private var dismiss

    let onSave: (DSStatsCategory) -> Void

    @State private var name = ""
    @State private var keywordText = ""
    @State private var color: Color = DSTheme.accent

    var body: some View {
        NavigationStack {
            Form {
                Section("名称") {
                    TextField("例如：数学", text: $name)
                }

                Section {
                    TextField("例如：数学 微积分 线代", text: $keywordText)
                } header: {
                    Text("关键词")
                } footer: {
                    Text("多个关键词用空格分隔；项目标题包含任意一个就算进这个分类。")
                }

                Section("颜色") {
                    ColorPicker("分类颜色", selection: $color, supportsOpacity: false)
                }
            }
            .navigationTitle("添加分类")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("取消") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("保存") { save() }
                        .disabled(!canSave)
                }
            }
        }
    }

    private var trimmedName: String {
        name.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    private var canSave: Bool {
        !trimmedName.isEmpty && !DSStatsCategoryMath.keywords(from: keywordText).isEmpty
    }

    private func save() {
        let keywords = DSStatsCategoryMath.keywords(from: keywordText)
        guard !trimmedName.isEmpty, !keywords.isEmpty else { return }
        onSave(DSStatsCategory(
            id: DSStatsCategoryStore.customPrefix + UUID().uuidString,
            name: trimmedName,
            keywords: keywords,
            colorHex: DSColorHex.hex(for: color)
        ))
        dismiss()
    }
}
