// DailyScore/Views/AISettingsView.swift
import SwiftUI

/// AI 设置：总开关、API Key、模型名、连接测试、隐私说明。
struct AISettingsView: View {
    @State private var enabled = DeepSeekService.isEnabled
    @State private var model = DeepSeekService.model
    @State private var hasKey = DeepSeekService.hasKey
    @State private var keyInput = ""
    @State private var statusMessage: String?
    @State private var errorText: String?
    @State private var testing = false
    @State private var task: Task<Void, Never>?

    var body: some View {
        Form {
            Section {
                Toggle("启用 AI 功能", isOn: $enabled)
                    .onChange(of: enabled) { _, newValue in
                        DeepSeekService.isEnabled = newValue
                    }
            } footer: {
                Text("关掉后不会向 DeepSeek 发送任何数据。")
            }

            Section {
                if hasKey {
                    LabeledContent("API Key", value: "已保存 ••••")
                    Button("删除 Key", role: .destructive) {
                        DeepSeekService.deleteKey()
                        hasKey = false
                        statusMessage = nil
                    }
                } else {
                    SecureField("sk-…", text: $keyInput)
                        .textContentType(.password)
                        .autocorrectionDisabled()
                    Button("保存") {
                        saveKey()
                    }
                    .disabled(keyInput.trimmingCharacters(in: .whitespaces).isEmpty)
                }
            } header: {
                Text("API Key")
            } footer: {
                Text("Key 只保存在本机钥匙串，不会上传。可以在 platform.deepseek.com 创建。")
            }

            Section {
                TextField("deepseek-flash", text: $model)
                    .autocorrectionDisabled()
                    .textInputAutocapitalization(.never)
                    .onChange(of: model) { _, newValue in
                        let trimmed = newValue.trimmingCharacters(in: .whitespaces)
                        DeepSeekService.model = trimmed.isEmpty ? "deepseek-flash" : trimmed
                    }
                Text("默认 deepseek-flash，最便宜；需要更强可填 deepseek-v4-pro")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                Button {
                    test()
                } label: {
                    Label("测试连接", systemImage: "antenna.radiowaves.left.and.right")
                }
                .disabled(testing || !hasKey)

                if testing {
                    HStack(spacing: DSTheme.Spacing.xs) {
                        ProgressView()
                        Text("正在测试…")
                            .font(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
                if let statusMessage {
                    Label(statusMessage, systemImage: "checkmark.circle.fill")
                        .font(.footnote)
                        .foregroundStyle(.green)
                }
                if let errorText {
                    Text(errorText)
                        .font(.footnote)
                        .foregroundStyle(.red)
                }
            } header: {
                Text("模型")
            } footer: {
                Text("DeepSeek 更新模型名时在这里改。")
            }

            Section {
                VStack(alignment: .leading, spacing: DSTheme.Spacing.xs) {
                    Label("会发送", systemImage: "paperplane")
                        .font(.subheadline.weight(.semibold))
                    Text("当天项目的标题、时间、完成情况和分数。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                    Label("不会发送", systemImage: "hand.raised")
                        .font(.subheadline.weight(.semibold))
                    Text("定位、坐标、地点名称，以及网页原始数据。")
                        .font(.footnote)
                        .foregroundStyle(.secondary)
                }
                .padding(.vertical, 2)
            } header: {
                Text("隐私")
            } footer: {
                Text("关闭总开关后不会发送任何数据；一句话添加也只在你点「识别」时发送那句话。")
            }
        }
        .navigationTitle("AI")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            if model.trimmingCharacters(in: .whitespaces).isEmpty {
                model = "deepseek-flash"
                DeepSeekService.model = model
            }
        }
        .onDisappear {
            task?.cancel()
        }
    }

    private func saveKey() {
        do {
            try DeepSeekService.saveKey(keyInput)
            keyInput = ""
            hasKey = true
            errorText = nil
            statusMessage = "已保存"
        } catch {
            errorText = error.localizedDescription
        }
    }

    private func test() {
        task?.cancel()
        testing = true
        statusMessage = nil
        errorText = nil
        task = Task {
            do {
                let reply = try await DeepSeekService.testConnection()
                guard !Task.isCancelled else { return }
                statusMessage = reply.isEmpty ? "连接成功" : reply
            } catch {
                if !Task.isCancelled {
                    errorText = error.localizedDescription
                }
            }
            testing = false
        }
    }
}

// MARK: - 预览

#Preview("AI 设置") {
    NavigationStack {
        AISettingsView()
    }
}

#Preview("AI 设置 · 深色") {
    NavigationStack {
        AISettingsView()
    }
    .preferredColorScheme(.dark)
}
