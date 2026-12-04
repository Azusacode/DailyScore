// DailyScore/Views/OnboardingView.swift
// 首次启动引导：5 页。最后点「开始使用」写入 ds.onboarded。
import SwiftData
import SwiftUI

struct OnboardingView: View {
    var onFinish: () -> Void = {}

    @AppStorage("ds.onboarded") private var onboarded = false
    @Environment(\.modelContext) private var context
    @Environment(\.colorScheme) private var colorScheme

    @State private var page = 0
    @State private var notificationStatus: String?
    @State private var alarmStatus: String?
    @State private var locationStatus: String?
    @State private var requestingLocation = false
    @State private var placeKind: PlaceKind = .school
    @State private var showPlaceEditor = false

    var body: some View {
        VStack(spacing: 0) {
            HStack {
                Spacer()
                if page < 4 {
                    Button("跳过") { finish() }
                        .font(.subheadline)
                        .foregroundStyle(.secondary)
                }
            }
            .padding(.horizontal, DSTheme.Spacing.md)
            .padding(.top, DSTheme.Spacing.xs)

            TabView(selection: $page) {
                welcome.tag(0)
                rules.tag(1)
                permissions.tag(2)
                places.tag(3)
                widgetTips.tag(4)
            }
            .tabViewStyle(.page(indexDisplayMode: .never))

            VStack(spacing: DSTheme.Spacing.md) {
                HStack(spacing: 8) {
                    ForEach(0..<5) { index in
                        Circle()
                            .fill(index == page ? DSTheme.accent : Color.secondary.opacity(0.25))
                            .frame(width: index == page ? 8 : 7, height: index == page ? 8 : 7)
                    }
                }
                .animation(.snappy(duration: 0.2), value: page)
                .accessibilityHidden(true)

                Button {
                    if page < 4 {
                        withAnimation(.snappy) { page += 1 }
                    } else {
                        finish()
                    }
                } label: {
                    Text(page < 4 ? "下一步" : "开始使用")
                        .font(.headline)
                        .frame(maxWidth: .infinity)
                }
                .buttonStyle(.borderedProminent)
                .buttonBorderShape(.capsule)
                .controlSize(.large)
            }
            .padding(.horizontal, DSTheme.Spacing.lg)
            .padding(.bottom, DSTheme.Spacing.lg)
        }
        .background(DSTheme.pageFill)
        .sheet(isPresented: $showPlaceEditor) {
            NavigationStack {
                PlaceEditorView(kind: placeKind)
            }
            .modelContainer(context.container)
        }
    }

    // MARK: 第 1 页

    private var welcome: some View {
        onboardingPage {
            Image(systemName: "sparkles")
                .font(.system(size: 56))
                .foregroundStyle(DSTheme.accent)
            Text("欢迎使用 DailyScore")
                .font(.largeTitle.weight(.bold))
                .multilineTextAlignment(.center)
            Text("每天早上确认计划，按时打卡，晚上自动得到一天的分。")
                .font(.body)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)

            VStack(alignment: .leading, spacing: DSTheme.Spacing.sm) {
                flowRow("1", "确认计划", "每天早上花一分钟勾掉不做的项目")
                flowRow("2", "打卡与计时", "课程签到、学习任务专注计时")
                flowRow("3", "自动评分", "完成情况、时间、地点一起算分")
            }
            .padding(DSTheme.Spacing.md)
            .dsCard(colorScheme)
        }
    }

    // MARK: 第 2 页

    private var rules: some View {
        onboardingPage {
            Image(systemName: "list.bullet.clipboard")
                .font(.system(size: 48))
                .foregroundStyle(DSTheme.accent)
            Text("一天 100 分怎么算")
                .font(.title.weight(.bold))
                .multilineTextAlignment(.center)

            VStack(spacing: DSTheme.Spacing.sm) {
                scoreRow("早间确认", "10 分", "8:30 前锁定拿满，9:00 前 6 分")
                Divider()
                scoreRow("作息", "10 分", "24 点前入睡与睡够 7 小时")
                Divider()
                scoreRow("任务", "80 分", "按权重分到每个项目")
            }
            .padding(DSTheme.Spacing.md)
            .dsCard(colorScheme)

            VStack(alignment: .leading, spacing: 6) {
                Label("这些会扣分", systemImage: "exclamationmark.triangle")
                    .font(.subheadline.weight(.semibold))
                    .foregroundStyle(.orange)
                Text("超时完成 ×0.8、22 点后完成 ×0.6、不在计划地点 ×0.7、计时不足按比例。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(DSTheme.Spacing.md)
            .background(Color.orange.opacity(0.10), in: RoundedRectangle(cornerRadius: DSTheme.Radius.card))
        }
    }

    // MARK: 第 3 页

    private var permissions: some View {
        onboardingPage {
            Image(systemName: "checkmark.shield")
                .font(.system(size: 48))
                .foregroundStyle(DSTheme.accent)
            Text("先开好权限")
                .font(.title.weight(.bold))
            Text("不授权也能用，只是提醒、地点判定会打折扣。")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)

            VStack(spacing: DSTheme.Spacing.sm) {
                permissionRow(
                    icon: "bell.badge",
                    title: "通知",
                    detail: "催促、日报、考试倒计时",
                    status: notificationStatus
                ) {
                    Task { notificationStatus = await ReminderLab.notificationAuthorization() }
                }
                permissionRow(
                    icon: "alarm",
                    title: "闹钟（强提醒）",
                    detail: "课程、自习、健身开始时响铃，勿扰也会响",
                    status: alarmStatus
                ) {
                    Task { alarmStatus = await ReminderLab.alarmAuthorization() }
                }
                permissionRow(
                    icon: "location",
                    title: "定位",
                    detail: "打卡时判断是否在计划地点",
                    status: locationStatus
                ) {
                    requestLocation()
                }
            }
        }
    }

    // MARK: 第 4 页

    private var places: some View {
        onboardingPage {
            Image(systemName: "mappin.and.ellipse")
                .font(.system(size: 48))
                .foregroundStyle(DSTheme.accent)
            Text("设置学校和家")
                .font(.title.weight(.bold))
                .multilineTextAlignment(.center)
            Text("打卡时用它们判断「在计划地点」。学校包含图书馆和健身房。")
                .font(.footnote)
                .foregroundStyle(.secondary)
                .multilineTextAlignment(.center)

            VStack(spacing: DSTheme.Spacing.sm) {
                placeButton(.school, icon: "building.columns", title: "设置学校")
                placeButton(.home, icon: "house", title: "设置家")
            }
        }
    }

    // MARK: 第 5 页

    private var widgetTips: some View {
        onboardingPage {
            Image(systemName: "square.grid.2x2")
                .font(.system(size: 48))
                .foregroundStyle(DSTheme.accent)
            Text("最后两件事")
                .font(.title.weight(.bold))

            VStack(alignment: .leading, spacing: DSTheme.Spacing.sm) {
                Label("添加桌面小组件", systemImage: "hand.tap")
                    .font(.subheadline.weight(.semibold))
                Text("长按桌面空白处 → 左上角「+」→ 搜 DailyScore → 选「现在 / 下一项」或「今日得分」。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)

                Divider()

                Label("让催促通知在勿扰时也能弹出", systemImage: "moon.zzz")
                    .font(.subheadline.weight(.semibold))
                Text("设置 → 专注模式 → 勿扰模式 → App → 把 DailyScore 加进允许列表，并允许「时效性通知」。")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(DSTheme.Spacing.md)
            .dsCard(colorScheme)
        }
    }

    // MARK: 组件

    private func onboardingPage<Content: View>(@ViewBuilder content: () -> Content) -> some View {
        ScrollView {
            VStack(spacing: DSTheme.Spacing.md) {
                content()
            }
            .padding(.horizontal, DSTheme.Spacing.lg)
            .padding(.top, DSTheme.Spacing.lg)
            .padding(.bottom, DSTheme.Spacing.md)
            .frame(maxWidth: .infinity)
        }
    }

    private func flowRow(_ index: String, _ title: String, _ detail: String) -> some View {
        HStack(alignment: .top, spacing: DSTheme.Spacing.sm) {
            Text(index)
                .font(.caption.weight(.bold))
                .foregroundStyle(.white)
                .frame(width: 22, height: 22)
                .background(DSTheme.accent, in: Circle())
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.subheadline.weight(.semibold))
                Text(detail).font(.caption).foregroundStyle(.secondary)
            }
            Spacer(minLength: 0)
        }
    }

    private func scoreRow(_ title: String, _ points: String, _ detail: String) -> some View {
        HStack(alignment: .firstTextBaseline) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.subheadline.weight(.medium))
                Text(detail).font(.caption).foregroundStyle(.secondary)
            }
            Spacer(minLength: 8)
            Text(points)
                .font(.system(.title3, design: .rounded, weight: .semibold))
                .monospacedDigit()
        }
    }

    private func permissionRow(
        icon: String,
        title: String,
        detail: String,
        status: String?,
        action: @escaping () -> Void
    ) -> some View {
        HStack(alignment: .top, spacing: DSTheme.Spacing.sm) {
            Image(systemName: icon)
                .font(.title3)
                .foregroundStyle(DSTheme.accent)
                .frame(width: 28)
            VStack(alignment: .leading, spacing: 2) {
                Text(title).font(.subheadline.weight(.medium))
                Text(detail).font(.caption).foregroundStyle(.secondary)
                if let status {
                    Text(status)
                        .font(.caption2)
                        .foregroundStyle(.green)
                }
            }
            Spacer(minLength: 8)
            Button("授权", action: action)
                .buttonStyle(.bordered)
                .buttonBorderShape(.capsule)
                .controlSize(.small)
        }
    }

    private func placeButton(_ kind: PlaceKind, icon: String, title: String) -> some View {
        Button {
            placeKind = kind
            showPlaceEditor = true
        } label: {
            HStack {
                Label(title, systemImage: icon)
                Spacer()
                Image(systemName: "chevron.right").font(.footnote)
            }
            .padding(DSTheme.Spacing.md)
            .background(DSTheme.cardFill, in: RoundedRectangle(cornerRadius: 14))
        }
        .buttonStyle(.plain)
    }

    // MARK: 操作

    private func requestLocation() {
        guard !requestingLocation else { return }
        requestingLocation = true
        locationStatus = "正在请求…"
        Task {
            let location = await LocationService.currentLocation()
            requestingLocation = false
            locationStatus = location == nil
                ? "没有取到位置：去 设置 → 隐私与安全性 → 定位服务 打开"
                : "已获得定位"
        }
    }

    private func finish() {
        onboarded = true
        onFinish()
    }
}

// MARK: - 预览

#Preview("引导") {
    OnboardingView()
        .modelContainer(PreviewData.container)
}

#Preview("引导 · 深色") {
    OnboardingView()
        .modelContainer(PreviewData.container)
        .preferredColorScheme(.dark)
}
