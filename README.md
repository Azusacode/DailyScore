# DailyScore

把「周计划」变成每天的任务、强提醒和自动评分（满分 100）的个人效率应用。iOS（SwiftUI）+ Android（Jetpack Compose）。

> 本仓库为去除个人信息的公开版本：不带任何课表、固定规则或学习计划，首次打开时「使用导引」会带你添加第一个项目（背单词），再教你删除它。也可以在 设置 → 导入计划数据 导入网页周计划的备份 JSON。

## 功能
- **使用导引**：首次打开带你亲手添加一个「背单词」项目，认识卡片、完成和编辑，最后教你删除它（导引项目不计分）。设置里可以重新查看。
- **每日计划**：手动添加项目，或从网页周计划的备份数据生成当天计划（课程、自习时段、健身、按权重与截止日自动排进自习时段的学习任务）。排程核心 `planner-core.js` 由 JavaScriptCore（iOS）/ Rhino（Android）运行，与网页结果一致。
- **评分**：早间确认 10 分 + 作息 10 分（入睡时间与睡眠时长，来自 Apple 健康 / Health Connect 或手动填写）+ 任务 80 分。完成度 × 时间系数（超时 0.8，22 点后 0.6）× 地点系数（不在计划地点 0.7）。锁定计划需保留建议权重的 80%，防止删任务刷分。
- **强提醒**：iOS 使用 AlarmKit 系统闹钟（勿扰与静音下也会响），Android 使用 `setAlarmClock` + 全屏提醒。
- **打卡**：签到 / 专注计时 / 完成时取一次定位，判断是否在计划地点。
- **桌面小组件**：「现在 / 下一项」2×2（进度条与倒计时自动走动）、今日得分（含锁屏）。
- **日历同步**：写入单独的「DailyScore」日历（单向）。
- **AI（可选）**：DeepSeek API 每日点评、一句话添加项目；Key 存钥匙串，只发送项目标题、时间与得分。

## 目录
| 路径 | 内容 |
|---|---|
| `DailyScore/` | iOS 应用（SwiftUI + SwiftData，iOS 26+） |
| `DailyScoreWidget/`、`Shared/` | iOS 小组件 |
| `DailyScoreTests/` | iOS 单元测试 |
| `android/` | Android 应用（Kotlin + Compose，minSdk 26） |

## 构建
- iOS：Xcode 27+，在 Signing & Capabilities 里选择自己的 Team，把 Bundle ID / App Group 中的 `com.example` 换成自己的前缀。
- Android：JDK 21 + Android SDK 36，`cd android && ./gradlew assembleDebug`。

## 兼容性
- 小米澎湃 OS / MIUI：直接安装 APK。需在「设置 → 应用 → 自启动 / 省电策略：无限制」里放行，否则提醒可能被系统杀掉。
- 华为鸿蒙 2～4：直接安装 APK。
- 华为 HarmonyOS NEXT / 5 / 6：不支持 APK，可通过「卓易通」运行（闹钟、小组件可能受限）。
