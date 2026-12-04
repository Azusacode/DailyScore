// DailyScore/Views/DSTheme.swift
// 设计常量：颜色、圆角、间距、卡片样式。所有视图共用。
import SwiftUI

enum DSTheme {
    // MARK: 颜色

    /// 主色就是全局 accentColor（浅色 #3D4FC4，深色 #7A8DFF）。
    static let accent = Color.accentColor

    /// 等级色：S 金、A 绿、B 蓝、C 橙、D 红。
    static func gradeColor(_ grade: String) -> Color {
        switch grade {
        case "S": return Color(red: 0.961, green: 0.718, blue: 0.0)   // #F5B700
        case "A": return Color(red: 0.204, green: 0.780, blue: 0.349) // #34C759
        case "B": return Color(red: 0.039, green: 0.518, blue: 1.0)   // #0A84FF
        case "C": return Color(red: 1.0, green: 0.624, blue: 0.039)   // #FF9F0A
        default: return Color(red: 1.0, green: 0.271, blue: 0.227)    // #FF453A
        }
    }

    /// 学习线颜色：考试A 珊瑚红、考试B 琥珀黄、英语 天蓝、自定义 薄荷绿。
    static func trackColor(_ track: String?) -> Color {
        switch track {
        case "jt": return Color(red: 1.0, green: 0.42, blue: 0.42)
        case "dk": return Color(red: 1.0, green: 0.75, blue: 0.25)
        case "ip", "iw": return Color(red: 0.27, green: 0.66, blue: 1.0)
        case "my": return Color(red: 0.22, green: 0.84, blue: 0.65)
        default: return .gray
        }
    }

    /// 过期提示：普通项目橙色，强提醒的考试/健身用红色。
    static func overdueColor(kind: ItemKind, strongAlert: Bool) -> Color {
        if kind == .exam { return .red }
        if kind == .gym && strongAlert { return .red }
        return .orange
    }

    /// 月视图的四种标记色：假日绿、课程蓝、考试红、打工橙。
    static let monthHoliday = Color(red: 0.204, green: 0.780, blue: 0.349) // #34C759
    static let monthClasses = Color(red: 0.039, green: 0.518, blue: 1.0)   // #0A84FF
    static let monthExam = Color(red: 1.0, green: 0.271, blue: 0.227)      // #FF453A
    static let monthWork = Color(red: 1.0, green: 0.624, blue: 0.039)      // #FF9F0A

    // MARK: 尺寸

    enum Radius {
        static let card: CGFloat = 18
        static let chip: CGFloat = 8
    }

    enum Spacing {
        static let xs: CGFloat = 8
        static let sm: CGFloat = 12
        static let md: CGFloat = 16
        static let lg: CGFloat = 24
    }

    // MARK: 卡片

    static let cardFill = Color(.secondarySystemGroupedBackground)
    static let pageFill = Color(.systemGroupedBackground)

    /// 卡片阴影：浅色模式很淡，深色模式不画。
    static func cardShadow(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? .clear : Color.black.opacity(0.05)
    }
}

extension View {
    /// 统一的卡片外观：18 圆角、无边框、淡阴影。
    func dsCard(_ scheme: ColorScheme) -> some View {
        // 阴影只画在背景形状上，不让整张卡片（文字、图表）参与阴影计算，滚动更顺
        background(
            RoundedRectangle(cornerRadius: DSTheme.Radius.card)
                .fill(DSTheme.cardFill)
                .shadow(color: DSTheme.cardShadow(scheme), radius: 8, x: 0, y: 3)
        )
    }
}
