// DailyScore/Views/TodayView.swift
import SwiftData
import SwiftUI

// MARK: - 共用显示辅助

/// 学习任务的 track 颜色与名称。颜色统一来自 `DSTheme`。
enum DSTrack {
    static let order = ["jt", "dk", "ip", "iw", "my"]

    static func color(_ track: String?) -> Color {
        DSTheme.trackColor(track)
    }

    static func title(_ track: String?) -> String {
        switch track {
        case "jt": return "考试A"
        case "dk": return "考试B"
        case "ip": return "英语练习"
        case "iw": return "英语单词"
        case "my": return "自定义"
        default: return "学习任务"
        }
    }
}

/// 时间与分数的显示格式，全部走传入的 Calendar。
enum DSFormat {
    static func time(_ date: Date, calendar: Calendar) -> String {
        let parts = calendar.dateComponents([.hour, .minute], from: date)
        return String(format: "%02d:%02d", parts.hour ?? 0, parts.minute ?? 0)
    }

    static func range(start: Date?, end: Date?, calendar: Calendar) -> String {
        switch (start, end) {
        case let (start?, end?):
            return "\(time(start, calendar: calendar))–\(time(end, calendar: calendar))"
        case let (start?, nil):
            return time(start, calendar: calendar)
        case (nil, _):
            return "随时"
        }
    }

    static func points(_ value: Double) -> String {
        String(format: "%.1f", value)
    }

    /// 秒数 → 分钟。
    static func minutes(_ seconds: Int) -> Int {
        seconds / 60
    }

    static func duration(_ seconds: Int) -> String {
        let total = max(0, seconds)
        let hours = total / 3600
        let minutes = (total % 3600) / 60
        let remain = total % 60
        if hours > 0 {
            return String(format: "%d:%02d:%02d", hours, minutes, remain)
        }
        return String(format: "%02d:%02d", minutes, remain)
    }

    /// 图表坐标轴的「月/日」。
    static func monthDay(_ date: Date, calendar: Calendar) -> String {
        let parts = calendar.dateComponents([.month, .day], from: date)
        return "\(parts.month ?? 0)/\(parts.day ?? 0)"
    }

    /// 「yyyy-MM-dd」。
    static func date(_ date: Date, calendar: Calendar) -> String {
        let parts = calendar.dateComponents([.year, .month, .day], from: date)
        return String(format: "%04d-%02d-%02d", parts.year ?? 0, parts.month ?? 0, parts.day ?? 0)
    }
}

/// 等级配色，统一来自 `DSTheme`。
enum DSGradeStyle {
    static func color(for grade: String) -> Color {
        DSTheme.gradeColor(grade)
    }
}

/// 项目类型图标。
enum DSItemIcon {
    static func name(_ kind: ItemKind) -> String {
        switch kind {
        case .classSession: return "graduationcap.fill"
        case .exam: return "doc.text.fill"
        case .gym: return "figure.run"
        case .studySlot: return "book.closed.fill"
        case .studyTask: return "book.fill"
        case .wordsTask: return "textformat.abc"
        case .weekly: return "calendar.badge.clock"
        case .notice: return "exclamationmark.bubble.fill"
        }
    }
}

// MARK: - 今日

struct TodayView: View {
    let day: DayRecord
    let score: DayScore
    let now: Date

    var onCheckIn: (PlannedItem) -> Void
    var onStartFocus: (PlannedItem) -> Void
    var onStopFocus: (PlannedItem) -> Void
    var onComplete: (PlannedItem) -> Void
    var onOpenMorning: () -> Void

    var calendar: Calendar = .current

    @Environment(\.modelContext) private var context
    @Environment(\.colorScheme) private var colorScheme
    @Environment(DSTutorialCoach.self) private var coach: DSTutorialCoach?

    @State private var noticesExpanded = false
    @State private var editorMode: DSEditorMode?
    @State private var giveUpTarget: PlannedItem?
    @State private var errorText: String?
    @State private var checkInFeedback = 0
    @State private var giveUpFeedback = 0
    @State private var showCompactHeader = false
    @State private var healthRefresh = 0
    @State private var copyTarget: PlannedItem?
    @State private var aiSheet: DSAISheetRequest?
    @State private var tutorialGuide = DSTutorialGuide()
    @State private var calendarButtonFrame: CGRect = .zero
    @State private var ieltsProgress: DSIeltsProgress?
    @State private var ieltsHasPlan = false
    @AppStorage("ds.todayMode") private var todayMode = "day"

    var body: some View {
        let ordered = DayLifecycle.orderedItems(day)
        let entries = scoreEntries(for: ordered)
        let notices = ordered.filter { $0.kind == .notice }
        let scheduled = ordered.filter { $0.kind != .notice && $0.start != nil }
        let anytime = ordered.filter { $0.kind != .notice && $0.start == nil }

        ZStack(alignment: .topTrailing) {
        ScrollViewReader { proxy in
            ScrollView {
                // 今天的卡片只有十几张：用普通 VStack，卡片只创建一次。
                // 之前用 LazyVStack，卡片滑出屏幕就销毁、滑回来再重建，作息卡片每次重建都重新查「健康」，
                // 查完变高、整页重算，往回滑时会顿住。
                VStack(alignment: .leading, spacing: DSTheme.Spacing.md) {
                    ScoreHeaderView(
                        score: score,
                        isPlanLocked: isLocked,
                        completedCount: doneCount(in: ordered),
                        totalCount: scoredCount(in: ordered),
                        calendar: calendar
                    )

                    DSQuietBanner(now: now, calendar: calendar)

                    HealthCardView(record: day, calendar: calendar, refreshToken: healthRefresh)

                    if ieltsHasPlan, let ieltsProgress {
                        ieltsCard(ieltsProgress, ordered: ordered, proxy: proxy)
                    }

                    if !isLocked {
                        confirmButton
                    }

                    if !notices.isEmpty {
                        noticeBanner(notices)
                    }

                    DSQuickAddBar(record: day, calendar: calendar)

                    if !scheduled.isEmpty {
                        timelineSection(title: "时间轴", items: scheduled, ordered: ordered, entries: entries)
                    }

                    if !anytime.isEmpty {
                        timelineSection(title: "随时", items: anytime, ordered: ordered, entries: entries)
                    }

                    if scheduled.isEmpty && anytime.isEmpty {
                        ContentUnavailableView(
                            "今天没有计分项目",
                            systemImage: "checkmark.seal",
                            description: Text("点右上角的 + 添加一个，或检查计划数据")
                        )
                        .padding(.top, DSTheme.Spacing.lg)
                    }

                    AIReviewCard(record: day, calendar: calendar)
                }
                .padding(.horizontal, DSTheme.Spacing.md)
                .padding(.vertical, DSTheme.Spacing.sm)
            }
            .background(DSTheme.pageFill)
            .scrollDismissesKeyboard(.immediately)
            .onScrollGeometryChange(for: CGFloat.self) { geometry in
                geometry.contentOffset.y
            } action: { _, newValue in
                // 留一段回差：在临界位置附近来回滚动时不会反复出现、消失
                let compact = showCompactHeader ? newValue > 8 : newValue > 40
                if compact != showCompactHeader {
                    withAnimation(.snappy(duration: 0.2)) {
                        showCompactHeader = compact
                    }
                }
            }
            // 浮在内容上面，不改内容的边距（之前用 safeAreaInset，出现时整页内容会被往下推一下）
            .overlay(alignment: .top) {
                if showCompactHeader {
                    DSCompactScoreBar(score: score)
                        .transition(.move(edge: .top).combined(with: .opacity))
                }
            }
            .refreshable {
                await DayLifecycle.refreshHealth(day, context: context, calendar: calendar)
                healthRefresh += 1
            }
            .onAppear { scrollToCurrent(proxy, ordered: ordered, scheduled: scheduled) }
            .task(id: coach?.step) {
                // 导引第 4、5 步：把新加的导引卡片滚到屏幕中间（随时类卡片排在时间轴最后，常在屏幕外）。
                // 等编辑页收起后再滚，并现取最新列表（刚保存的项目要在里面）。
                guard let step = coach?.step, step == .card || step == .delete else { return }
                try? await Task.sleep(for: .milliseconds(450))
                guard let guide = DayLifecycle.orderedItems(day).first(where: DayLifecycle.isTutorial) else { return }
                proxy.scrollTo("section.\(guide.start == nil ? "随时" : "时间轴")", anchor: .center)
                try? await Task.sleep(for: .milliseconds(150))
                withAnimation { proxy.scrollTo(guide.itemId, anchor: .center) }
            }
            .onChange(of: currentItemId(ordered)) { _, _ in
                scrollToCurrent(proxy, ordered: ordered, scheduled: scheduled)
            }
            .onChange(of: tutorialGuide.extraIndex) { _, _ in
                scrollToTutorialIELTS(proxy, coach: coach)
            }
        }

            floatingButtons
        }
        .overlayPreferenceValue(DSTutorialAnchorKey.self) { anchors in
            if let coach, coach.isActive, coach.step != .editForm {
                GeometryReader { proxy in
                    let page = tutorialGuide.page(for: coach.step, hasIelts: ieltsHasPlan)
                    TutorialOverlay(
                        page: page,
                        pageIndex: tutorialGuide.pageIndex(of: page, hasIelts: ieltsHasPlan),
                        totalPages: tutorialGuide.totalPages(hasIelts: ieltsHasPlan),
                        highlight: highlightRect(anchors: anchors, proxy: proxy, page: page),
                        onStart: { coach.welcomeAcknowledged() },
                        onNext: { advanceTutorial(coach) },
                        onFinish: { coach.finish() },
                        onSkip: { coach.skip() }
                    )
                }
            }
        }
        .sheet(item: $editorMode, onDismiss: {
            // 导引中下滑关闭编辑页（没点保存/取消）：回到「点 ＋」，否则导引会卡住
            if let coach, coach.isActive, coach.step == .editForm { coach.formCancelled() }
        }) { mode in
            let inTutorial = coach?.isActive == true && coach?.step == .editForm && mode.item == nil
            ItemEditorView(mode: mode, record: day, calendar: calendar, onDone: {
                editorMode = nil
                if inTutorial { coach?.formSaved() }
            }, tutorial: inTutorial, onTutorialCancel: {
                coach?.formCancelled()
            })
        }
        .confirmationDialog(
            "放弃这一项？",
            isPresented: Binding(
                get: { giveUpTarget != nil },
                set: { if !$0 { giveUpTarget = nil } }
            ),
            titleVisibility: .visible,
            presenting: giveUpTarget
        ) { item in
            Button("放弃（计 0 分）", role: .destructive) {
                Task {
                    await DayLifecycle.giveUp(item, in: day, context: context)
                    giveUpFeedback += 1
                }
            }
            Button("取消", role: .cancel) {}
        } message: { item in
            Text("「\(item.title)」会记 0 分，并且不再提醒。")
        }
        .alert("操作失败", isPresented: Binding(
            get: { errorText != nil },
            set: { if !$0 { errorText = nil } }
        )) {
            Button("好", role: .cancel) {}
        } message: {
            Text(errorText ?? "")
        }
        .toolbar {
            ToolbarItem(placement: .topBarLeading) {
                Button {
                    todayMode = todayMode == "week" ? "day" : "week"
                } label: {
                    Image(systemName: todayMode == "week" ? "list.bullet" : "calendar")
                }
                .accessibilityLabel(todayMode == "week" ? "切回日视图" : "切到周视图")
                .onGeometryChange(for: CGRect.self) { proxy in
                    proxy.frame(in: .global)
                } action: { frame in
                    calendarButtonFrame = frame
                }
                .overlay {
                    // 导引的日历页：导航栏在遮罩之上，脉冲圈会被挡住，这里再画一圈。
                    if isCalendarTutorialPage {
                        Circle()
                            .strokeBorder(DSTheme.accent, lineWidth: 3)
                            .padding(-7)
                            .allowsHitTesting(false)
                            .accessibilityHidden(true)
                    }
                }
            }
            // 面试、考试时手动开免打扰：DailyScore 这段时间不响、不震
            ToolbarItem(placement: .topBarTrailing) {
                DSQuietMenu(now: now, calendar: calendar)
            }
        }
        .fullScreenCover(isPresented: Binding(
            get: { todayMode == "week" },
            set: { if !$0 { todayMode = "day" } }
        )) {
            NavigationStack {
                WeekPlanView(
                    calendar: calendar,
                    now: now,
                    onSwitchToDay: { todayMode = "day" },
                    onClose: { todayMode = "day" }
                )
            }
        }
        .sheet(item: $copyTarget) { item in
            CopyToDaysView(item: item, calendar: calendar)
        }
        .sheet(item: $aiSheet) { request in
            AIPlanSheet(
                calendar: calendar,
                now: now,
                startInAdjustMode: request.adjust,
                prefill: request.prefill
            )
        }
        .task { refreshIELTSProgress() }
        .onChange(of: todayWordsStatus) { _, _ in refreshIELTSProgress() }
        .onChange(of: coach?.step) { _, newValue in
            // 重新开始（或从别处回到前面的步骤）时，评分规则之后的翻页也回到第一页。
            if newValue != .rules { tutorialGuide.reset() }
        }
        .sensoryFeedback(.success, trigger: checkInFeedback)
        .sensoryFeedback(.warning, trigger: giveUpFeedback)
    }

    // MARK: 导引

    /// 右下角两个圆形按钮：「✨ 一句话规划」和「＋ 添加」。
    private var floatingButtons: some View {
        HStack(spacing: DSTheme.Spacing.xs) {
            Button {
                aiSheet = DSAISheetRequest(adjust: false, prefill: "")
            } label: {
                Image(systemName: "sparkles")
                    .font(.title3.weight(.semibold))
                    .foregroundStyle(DSTheme.accent)
                    .frame(width: 42, height: 42)
                    .background(Circle().fill(.regularMaterial).shadow(color: .black.opacity(0.12), radius: 8, x: 0, y: 3))
                    .overlay(Circle().strokeBorder(Color.primary.opacity(0.08), lineWidth: 1))
            }
            .buttonStyle(.plain)
            .anchorPreference(key: DSTutorialAnchorKey.self, value: .bounds) { anchor in
                [DSTutorialAnchorID.sparkleButton: anchor]
            }
            .accessibilityLabel("一句话规划")

            addButton
        }
        .padding(.trailing, DSTheme.Spacing.md)
        .padding(.top, DSTheme.Spacing.xs)
    }

    private var addButton: some View {
        Button {
            handleAddTap()
        } label: {
            Image(systemName: "plus")
                .font(.title3.weight(.semibold))
                .frame(width: 42, height: 42)
                .background(Circle().fill(.regularMaterial).shadow(color: .black.opacity(0.12), radius: 8, x: 0, y: 3))
                .overlay(Circle().strokeBorder(Color.primary.opacity(0.08), lineWidth: 1))
        }
        .buttonStyle(.plain)
        .anchorPreference(key: DSTutorialAnchorKey.self, value: .bounds) { anchor in
            [DSTutorialAnchorID.addButton: anchor]
        }
        .accessibilityLabel("添加项目")
    }

    private func handleAddTap() {
        if let coach, coach.isActive, coach.step == .tapAdd {
            coach.tapAddButton()
        }
        editorMode = .add
    }

    private func advanceTutorial(_ coach: DSTutorialCoach) {
        switch coach.step {
        case .welcome:
            coach.welcomeAcknowledged()
        case .card:
            coach.cardAcknowledged()
        case .rules:
            // 评分规则之后的说明页：还有下一页就留在导引里，最后一页才收尾。
            if !tutorialGuide.advanceFromRules(hasIelts: ieltsHasPlan) {
                coach.finish()
            }
        case .tapAdd, .editForm, .delete:
            break
        }
    }

    private var isCalendarTutorialPage: Bool {
        guard let coach, coach.isActive, coach.step == .rules else { return false }
        return tutorialGuide.page(for: coach.step, hasIelts: ieltsHasPlan) == .calendar
    }

    private func highlightRect(
        anchors: [String: Anchor<CGRect>],
        proxy: GeometryProxy,
        page: DSTutorialPage
    ) -> CGRect? {
        let identifier: String?
        switch page {
        case .tapAdd: identifier = DSTutorialAnchorID.addButton
        case .card, .delete: identifier = DSTutorialAnchorID.guideCard
        case .sparkle: identifier = DSTutorialAnchorID.sparkleButton
        case .ielts: identifier = DSTutorialAnchorID.ieltsCard
        default: identifier = nil
        }
        if let identifier, let anchor = anchors[identifier] {
            // 换成屏幕坐标：遮罩铺满全屏（忽略安全区），和 TodayView 的坐标原点不同
            let origin = proxy.frame(in: .global).origin
            return proxy[anchor].offsetBy(dx: origin.x, dy: origin.y)
        }
        // 导航栏里的日历按钮收不到 anchorPreference，用 onGeometryChange 的屏幕坐标。
        if page == .calendar, calendarButtonFrame.width > 0 {
            return calendarButtonFrame
        }
        return nil
    }

    // MARK: 英语单词

    private var todayWordsStatus: String? {
        DayLifecycle.orderedItems(day)
            .first { $0.itemId.hasPrefix("t:iw:") }?
            .statusRaw
    }

    private func refreshIELTSProgress() {
        let hasPlan = DSIeltsWords.hasPlan
        if ieltsHasPlan != hasPlan { ieltsHasPlan = hasPlan }
        guard hasPlan else {
            if ieltsProgress != nil { ieltsProgress = nil }
            return
        }
        let progress = DSIeltsWords.progress(context: context, calendar: calendar)
        if ieltsProgress != progress { ieltsProgress = progress }
    }

    private func ieltsCard(
        _ progress: DSIeltsProgress,
        ordered: [PlannedItem],
        proxy: ScrollViewProxy
    ) -> some View {
        let done = ordered.first { $0.itemId.hasPrefix("t:iw:") }?.status == .done
        return Button {
            scrollToIELTS(proxy)
        } label: {
            VStack(alignment: .leading, spacing: DSTheme.Spacing.xs) {
                HStack(spacing: DSTheme.Spacing.xs) {
                    Label("英语单词", systemImage: "textformat.abc")
                        .font(.subheadline.weight(.semibold))
                        .foregroundStyle(.primary)
                    Spacer(minLength: 0)
                    if done {
                        Text("今天已完成 ✓")
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(DSTheme.monthClasses)
                    }
                }
                Text("第 \(progress.currentDay) 天 / 共 \(progress.totalDays) 天 · 今天 \(progress.dailyWords) 词 · 还剩 \(progress.remainingDays) 天")
                    .font(.footnote)
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
                ProgressView(value: progress.fraction)
                    .tint(DSTheme.trackColor("iw"))
                Text("已背 \(progress.learnedWords) / \(progress.totalWords) 词")
                    .font(.caption)
                    .foregroundStyle(.secondary)
            }
            .padding(DSTheme.Spacing.md)
            .frame(maxWidth: .infinity, alignment: .leading)
            .dsCard(colorScheme)
        }
        .buttonStyle(.plain)
        .accessibilityElement(children: .combine)
        .accessibilityHint("滚动到今天要背的单词任务")
        .id("ielts.card")
        .anchorPreference(key: DSTutorialAnchorKey.self, value: .bounds) { anchor in
            [DSTutorialAnchorID.ieltsCard: anchor]
        }
    }

    private func scrollToIELTS(_ proxy: ScrollViewProxy) {
        guard let item = DayLifecycle.orderedItems(day).first(where: { $0.itemId.hasPrefix("t:iw:") }) else {
            return
        }
        let section = "section.\(item.start == nil ? "随时" : "时间轴")"
        proxy.scrollTo(section, anchor: .center)
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(150))
            withAnimation { proxy.scrollTo(item.itemId, anchor: .center) }
        }
    }

    private func scrollToTutorialIELTS(_ proxy: ScrollViewProxy, coach: DSTutorialCoach?) {
        guard let coach, coach.isActive, coach.step == .rules,
              tutorialGuide.page(for: coach.step, hasIelts: ieltsHasPlan) == .ielts else { return }
        Task { @MainActor in
            try? await Task.sleep(for: .milliseconds(250))
            withAnimation { proxy.scrollTo("ielts.card", anchor: .center) }
        }
    }

    // MARK: 顶部

    private var isLocked: Bool { day.planLockedAt != nil }

    private var isMorningLate: Bool {
        let cutoff = calendar.date(bySettingHour: 9, minute: 0, second: 0, of: day.date) ?? day.date
        return now >= cutoff
    }

    private var confirmButton: some View {
        Button(action: onOpenMorning) {
            HStack(spacing: DSTheme.Spacing.sm) {
                Image(systemName: "sunrise.fill")
                    .font(.title3)
                VStack(alignment: .leading, spacing: 2) {
                    Text(isMorningLate ? "确认今日计划（早间分已过时）" : "确认今日计划")
                        .font(.headline)
                    Text(isMorningLate ? "现在确认可以拿到任务分，但早间分已经是 0" : "8:30 前锁定才能拿满 10 分早间分")
                        .font(.caption)
                        .opacity(0.85)
                }
                Spacer(minLength: 0)
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
            }
            .padding(.horizontal, DSTheme.Spacing.md)
            .padding(.vertical, 14)
            .foregroundStyle(isMorningLate ? Color.primary : Color.white)
            .background {
                if isMorningLate {
                    Capsule().fill(DSTheme.cardFill)
                } else {
                    Capsule().fill(
                        LinearGradient(
                            colors: [DSTheme.accent, DSTheme.accent.opacity(0.72)],
                            startPoint: .leading,
                            endPoint: .trailing
                        )
                    )
                    .shadow(color: DSTheme.accent.opacity(colorScheme == .dark ? 0 : 0.25),
                            radius: 10, x: 0, y: 4)
                }
            }
        }
        .buttonStyle(.plain)
    }

    private func noticeBanner(_ notices: [PlannedItem]) -> some View {
        DisclosureGroup(isExpanded: $noticesExpanded) {
            VStack(alignment: .leading, spacing: DSTheme.Spacing.xs) {
                ForEach(notices) { notice in
                    VStack(alignment: .leading, spacing: 2) {
                        Text(notice.title)
                            .font(.callout)
                        if notice.start != nil {
                            Text(DSFormat.range(start: notice.start, end: notice.end, calendar: calendar))
                                .font(.caption)
                                .foregroundStyle(.secondary)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            .padding(.top, DSTheme.Spacing.xs)
        } label: {
            Label("提示 \(notices.count) 条", systemImage: "exclamationmark.bubble.fill")
                .font(.callout.weight(.medium))
                .foregroundStyle(.orange)
        }
        .padding(DSTheme.Spacing.sm)
        .background(Color.orange.opacity(0.12), in: RoundedRectangle(cornerRadius: 14))
    }

    // MARK: 列表

    private func timelineSection(
        title: String,
        items: [PlannedItem],
        ordered: [PlannedItem],
        entries: [String: ItemScore]
    ) -> some View {
        VStack(alignment: .leading, spacing: DSTheme.Spacing.xs) {
            Text(title)
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.secondary)
                .padding(.leading, 2)
            ForEach(items) { item in
                row(for: item, in: ordered, entries: entries)
            }
        }
        // 分区的 id：导引先滚到分区再滚到卡片
        .id("section.\(title)")
    }

    private func row(
        for item: PlannedItem,
        in ordered: [PlannedItem],
        entries: [String: ItemScore]
    ) -> some View {
        let actions = swipeActions(for: item)
        return ItemRowView(
            item: item,
            entry: entries[item.itemId],
            now: now,
            calendar: calendar,
            indent: isIndented(item, in: ordered),
            onCheckIn: { value in
                checkInFeedback += 1
                onCheckIn(value)
            },
            onStartFocus: { value in
                Task { await DSFocusActivity.start(item: value) }
                onStartFocus(value)
            },
            onStopFocus: { value in
                Task { await DSFocusActivity.end(item: value) }
                onStopFocus(value)
            },
            onComplete: { value in
                checkInFeedback += 1
                Task { await DSFocusActivity.end(item: value) }
                onComplete(value)
            },
            onOpenEditor: {
                guard canEdit(item) else { return }
                editorMode = .edit(item)
            }
        )
        .dsSwipeActions(
            // 左滑：能删就直接删掉；锁定后网页排的项目不能删，左滑是「放弃」（会先确认）
            deleteTitle: actions.contains(.delete) ? "删除" : "放弃",
            onEdit: actions.contains(.edit) ? { editorMode = .edit(item) } : nil,
            onDelete: actions.contains(.delete) ? { delete(item) }
                : actions.contains(.giveUp) ? { giveUpTarget = item } : nil
        )
        .id(item.itemId)
        // 只有导引卡片需要报告位置；挂在每张卡片上，滚动时每一帧都要重算一遍
        .modifier(DSGuideCardAnchor(enabled: DayLifecycle.isTutorial(item)))
        .contextMenu {
            contextMenu(for: item)
        }
    }

    @ViewBuilder
    private func contextMenu(for item: PlannedItem) -> some View {
        let actions = DSItemMenu.actions(for: item, in: day, now: now)
        if actions.contains(.edit) {
            Button {
                editorMode = .edit(item)
            } label: {
                Label("编辑", systemImage: "pencil")
            }
        }
        if item.kind != .notice, !DayLifecycle.isTutorial(item) {
            Button {
                aiSheet = DSAISheetRequest(adjust: true, prefill: "把「\(item.title)」")
            } label: {
                Label("用 AI 调整…", systemImage: "sparkles")
            }
        }
        if actions.contains(.delete) {
            Button(role: .destructive) {
                delete(item)
            } label: {
                Label(
                    "删除",
                    systemImage: "trash"
                )
            }
        }
        if item.kind != .notice, !DayLifecycle.isTutorial(item) {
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
        if actions.contains(.giveUp) {
            Button(role: .destructive) {
                giveUpTarget = item
            } label: {
                Label("放弃", systemImage: "flag.slash")
            }
        }
    }

    // MARK: 操作

    /// 左滑 / 右滑能做什么：和长按菜单的「编辑」「删除」一致
    private func swipeActions(for item: PlannedItem) -> [DSEditMenuAction] {
        DSItemMenu.actions(for: item, in: day, now: now)
    }

    private func canEdit(_ item: PlannedItem) -> Bool {
        DayLifecycle.canEdit(item, in: day, now: now)
    }

    private func delete(_ item: PlannedItem) {
        do {
            let wasGuide = DayLifecycle.isTutorial(item)   // 删除前先记下：已删除的 SwiftData 对象不能再读属性
            try DayLifecycle.deleteItem(item, from: day, context: context, calendar: calendar)
            if wasGuide, let coach {
                // 兜底：还没到「左滑删除」这一步就删掉了，直接推进到评分规则。
                if coach.step == .card { coach.cardAcknowledged() }
                coach.didDeleteGuideItem()
            }
        } catch {
            errorText = error.localizedDescription
        }
    }

    // MARK: 计算

    private func scoreEntries(for ordered: [PlannedItem]) -> [String: ItemScore] {
        var entries: [String: ItemScore] = [:]
        entries.reserveCapacity(ordered.count)
        for (index, item) in ordered.enumerated() where index < score.breakdown.count {
            entries[item.itemId] = score.breakdown[index]
        }
        return entries
    }

    private func scoredCount(in ordered: [PlannedItem]) -> Int {
        ordered.filter { $0.isScored && $0.included }.count
    }

    private func doneCount(in ordered: [PlannedItem]) -> Int {
        ordered.filter { $0.isScored && $0.included && $0.status == .done }.count
    }

    private func isIndented(_ item: PlannedItem, in ordered: [PlannedItem]) -> Bool {
        guard item.kind == .studyTask, let start = item.start, let end = item.end else { return false }
        return ordered.contains { slot in
            guard slot.kind == .studySlot, let slotStart = slot.start, let slotEnd = slot.end else {
                return false
            }
            return slotStart <= start && end <= slotEnd
        }
    }

    private func currentItemId(_ ordered: [PlannedItem]) -> String? {
        ordered.first { item in
            guard item.kind != .notice, let start = item.start, let end = item.end else { return false }
            return start <= now && now <= end
        }?.itemId
    }

    private func scrollToCurrent(
        _ proxy: ScrollViewProxy,
        ordered: [PlannedItem],
        scheduled: [PlannedItem]
    ) {
        let target = currentItemId(ordered)
            ?? scheduled.first { ($0.start ?? .distantPast) > now }?.itemId
        guard let target else { return }
        // 当前就是第一项时不滚动，避免把顶部分数卡顶出屏幕。
        guard target != scheduled.first?.itemId else { return }
        proxy.scrollTo(target, anchor: .center)
    }
}

// MARK: - 滚动后的紧凑得分条

private struct DSCompactScoreBar: View {
    let score: DayScore

    var body: some View {
        HStack(spacing: DSTheme.Spacing.sm) {
            Text("\(score.total)")
                .font(.system(.title3, design: .rounded, weight: .bold))
                .monospacedDigit()
                .foregroundStyle(DSTheme.gradeColor(score.grade))
            Text(score.grade)
                .font(.caption.weight(.bold))
                .foregroundStyle(.white)
                .padding(.horizontal, 7)
                .padding(.vertical, 2)
                .background(DSTheme.gradeColor(score.grade), in: Capsule())
            ProgressView(value: min(max(Double(score.total) / 100, 0), 1))
                .tint(DSTheme.gradeColor(score.grade))
            Text("\(score.total) / 100")
                .font(.caption.monospacedDigit())
                .foregroundStyle(.secondary)
        }
        .padding(.horizontal, DSTheme.Spacing.md)
        .padding(.vertical, DSTheme.Spacing.xs)
        .background(.bar)
        .accessibilityElement(children: .combine)
    }
}

// MARK: - 一句话调整入口

private struct DSAISheetRequest: Identifiable {
    let id = UUID()
    var adjust: Bool
    var prefill: String
}

// MARK: - 预览

#Preview("今日 · 已锁定") {
    TodayPreview(locked: true)
}

#Preview("今日 · 未锁定 · 深色") {
    TodayPreview(locked: false)
        .preferredColorScheme(.dark)
}

private struct TodayPreview: View {
    let locked: Bool

    var body: some View {
        let calendar = PreviewData.calendar
        let day = DSTodayPreviewData.day(locked: locked)
        let result = DayLifecycle.score(day, calendar: calendar)
        NavigationStack {
            TodayView(
                day: day,
                score: result.score,
                now: Date.now,
                onCheckIn: { _ in },
                onStartFocus: { _ in },
                onStopFocus: { _ in },
                onComplete: { _ in },
                onOpenMorning: {},
                calendar: calendar
            )
            .navigationTitle("今日")
            .navigationBarTitleDisplayMode(.inline)
        }
        .modelContainer(PreviewData.container)
    }
}

@MainActor
private enum DSTodayPreviewData {
    static func day(locked: Bool) -> DayRecord {
        let source = PreviewData.day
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

/// 只给导引卡片挂位置追踪（其他卡片不挂，滚动时不用每帧重算）
private struct DSGuideCardAnchor: ViewModifier {
    let enabled: Bool
    func body(content: Content) -> some View {
        if enabled {
            content.anchorPreference(key: DSTutorialAnchorKey.self, value: .bounds) { anchor in
                [DSTutorialAnchorID.guideCard: anchor]
            }
        } else {
            content
        }
    }
}
