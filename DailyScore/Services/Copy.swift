// DailyScore/Services/Copy.swift
// 通知与提醒的中文文案：每条 4～6 个候选，随机取一条；语气严格但不唠叨。
import Foundation

enum DSCopy {
    // MARK: - 早上

    /// 08:00 催促确认今日计划。
    static func morningConfirm() -> (title: String, body: String) {
        let titles = ["早间确认", "先看一眼今天的计划", "计划还没锁定"]
        let bodies = [
            "花一分钟确认今天的安排，8:30 前锁定才能拿满 10 分。",
            "今天的计划还没确认，现在锁定还来得及，别拖到 9 点。",
            "先确认今天要做什么，删掉不做的，剩下的按时开始。",
            "早间确认只花一分钟，晚于 8:30 就只剩 6 分了。",
            "计划先锁定，今天按表走，晚上看分也踏实。",
        ]
        return (pick(titles), pick(bodies))
    }

    // MARK: - 开始前后

    /// 开始前预告。
    static func preStart(item: String, minutes: Int) -> (title: String, body: String) {
        let name = short(item)
        let titles = ["即将开始", "提前准备一下", "还有 \(minutes) 分钟"]
        let bodies = [
            "「\(name)」还有 \(minutes) 分钟开始，先把东西准备好。",
            "「\(name)」\(minutes) 分钟后开始，提前两分钟到位置。",
            "别等铃响才动，「\(name)」还有 \(minutes) 分钟。",
            "「\(name)」快开始了，手头的事先收个尾。",
        ]
        return (pick(titles), pick(bodies))
    }

    /// 开始时刻。
    static func start(item: String, place: String) -> (title: String, body: String) {
        let name = short(item)
        let titles = ["开始了", "到点", "现在开始"]
        let bodies = [
            "「\(name)」开始了，在\(place)的话先去签到。",
            "到点了，「\(name)」开始，别迟到。",
            "「\(name)」现在开始，先打卡再坐下。",
            "\(place)的「\(name)」开始了，动作快一点。",
        ]
        return (pick(titles), pick(bodies))
    }

    // MARK: - 催促

    /// 课程 / 自习时段还没签到，语气随次数加重。
    static func checkInNag(item: String, times: Int) -> (title: String, body: String) {
        let name = short(item)
        let titles = ["还没签到", "签到提醒", "最后一次提醒"]
        let bodies: [String]
        switch times {
        case 1:
            bodies = [
                "「\(name)」还没签到，现在打还来得及。",
                "先给「\(name)」打个卡，别坐下来就忘了。",
                "「\(name)」的签到还没点，花五秒处理一下。",
            ]
        case 2:
            bodies = [
                "「\(name)」还没签到，再过 5 分钟就算迟到，只拿一半分。",
                "「\(name)」还没签，开始 15 分钟后签到这项只剩一半。",
                "最后 5 分钟准时签到窗口，「\(name)」现在签还是满分。",
            ]
        default:
            bodies = [
                "「\(name)」已算迟到，现在签只拿一半，结束前不签就是 0 分。",
                "「\(name)」过了准时线，别连一半分也丢掉，马上签。",
                "「\(name)」还没签到，结束前补签拿一半，再拖就白来了。",
            ]
        }
        return (pick(titles), pick(bodies))
    }

    /// 学习任务还没开始计时。
    static func focusNag(item: String, times: Int) -> (title: String, body: String) {
        let name = short(item)
        let titles = ["还没计时", "计时提醒", "最后一次提醒"]
        let bodies: [String]
        switch times {
        case 1:
            bodies = [
                "「\(name)」还没开始计时，先按下开始再进入状态。",
                "「\(name)」的计时没开，不然后面只能算一半完成度。",
                "打开计时器，「\(name)」做多少算多少。",
            ]
        case 2:
            bodies = [
                "「\(name)」还没计时，再不开这项只能拿一半分。",
                "「\(name)」拖到现在还没按开始，先计时再说。",
                "计时没开就等于白做，「\(name)」现在补上。",
            ]
        default:
            bodies = [
                "「\(name)」还没计时，这项基本等于放弃了，快开。",
                "「\(name)」再不计时，今晚这分就没了。",
                "最后提醒一次，「\(name)」马上开始计时。",
            ]
        }
        return (pick(titles), pick(bodies))
    }

    /// 快到宽限截止。
    static func deadline(item: String, minutesLeft: Int) -> (title: String, body: String) {
        let name = short(item)
        let titles = ["快到截止", "还有 \(minutesLeft) 分钟", "别卡点"]
        let bodies = [
            "「\(name)」还有 \(minutesLeft) 分钟到宽限，再拖就拿不到满分。",
            "「\(name)」快到点了，\(minutesLeft) 分钟内收尾。",
            "还有 \(minutesLeft) 分钟，「\(name)」先完成再休息。",
            "「\(name)」的宽限只剩 \(minutesLeft) 分钟，别磨。",
        ]
        return (pick(titles), pick(bodies))
    }

    /// 21:30 夜间提醒。
    static func nightWarning(pending: [String]) -> (title: String, body: String) {
        let names = pending.prefix(2).map { short($0, limit: 8) }
        let listed = names.joined(separator: "、")
        let extra = pending.count > 2 ? "等 \(pending.count) 项" : ""
        let titles = ["今天还差一点", "睡前收个尾", "22 点前的提醒"]
        let bodies = [
            "还有「\(listed)」\(extra)没完成。22 点后做只算 60%。",
            "「\(listed)」\(extra)还空着，趁现在补，过 22 点打六折。",
            "别留到明天：「\(listed)」\(extra)还没打勾。",
            "今天还剩「\(listed)」\(extra)，22 点后完成只给 60%。",
        ]
        return (pick(titles), pick(bodies))
    }

    // MARK: - 日报

    /// 23:00 日报：按等级换语气，带上连胜天数。
    static func dailyReport(score: Int, grade: String, streak: Int) -> (title: String, body: String) {
        let titles = ["今日得分 \(score)", "今天收工", "日报"]
        let streakText = streak > 1 ? "连胜 \(streak) 天。" : ""
        let bodies: [String]
        switch grade {
        case "S":
            bodies = [
                "\(score) 分，S。今天的状态很稳，\(streakText)明天保持。",
                "满分线上，\(score) 分 S。\(streakText)这份节奏别断。",
                "\(score) 分，S 级。该做的都做了，\(streakText)早点睡。",
            ]
        case "A":
            bodies = [
                "\(score) 分，A。差一点就 S，\(streakText)明天补上。",
                "\(score) 分，A 级。整体不错，\(streakText)别松劲。",
                "\(score) 分，A。今天完成得踏实，\(streakText)继续。",
            ]
        case "B":
            bodies = [
                "\(score) 分，B。该做的做了一半多，明天把缺的补回来。",
                "\(score) 分，B 级。\(streakText)还有提升空间，先看哪项掉了。",
                "\(score) 分，B。不算差，但离稳还差一截，\(streakText)明天见。",
            ]
        case "C":
            bodies = [
                "\(score) 分，C。今天掉得有点多，\(streakText)明天先把早间确认做上。",
                "\(score) 分，C 级。计划完成度偏低，\(streakText)先抓出勤和计时。",
                "\(score) 分，C。\(streakText)今天的问题在完成率，明天别重复。",
            ]
        default:
            bodies = [
                "\(score) 分，D。今天基本没动，\(streakText)明天从第一项开始。",
                "\(score) 分，D 级。\(streakText)这个分数得正视，明天先锁定计划。",
                "\(score) 分，D。\(streakText)今天过去了，明天别再这样。",
            ]
        }
        return (pick(titles), pick(bodies))
    }

    // MARK: - 考试

    /// 早上顺带提醒考试倒计时。
    static func examCountdown(name: String, days: Int) -> (title: String, body: String) {
        let exam = short(name, limit: 14)
        let titles = ["考试倒计时", "离 \(exam) 还有 \(days) 天"]
        let bodies = [
            "距离「\(exam)」还有 \(days) 天，今天先过一遍错题。",
            "「\(exam)」还有 \(days) 天，别把复习都堆到最后一周。",
            "\(days) 天后就是「\(exam)」，今天抽 30 分钟碰一下。",
            "还有 \(days) 天考「\(exam)」，按计划走比突击稳。",
        ]
        return (pick(titles), pick(bodies))
    }
}

// MARK: - 工具

private extension DSCopy {
    static func pick(_ options: [String]) -> String {
        options.randomElement() ?? ""
    }

    /// 项目名太长时截断，保证 body 不超过 40 字。
    static func short(_ text: String, limit: Int = 10) -> String {
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard trimmed.count > limit else { return trimmed }
        return String(trimmed.prefix(limit - 1)) + "…"
    }
}
