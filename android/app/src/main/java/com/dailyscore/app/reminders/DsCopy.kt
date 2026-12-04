// app/src/main/java/com/dailyscore/app/reminders/DsCopy.kt
// 移植 iOS Services/Copy.swift：通知与强提醒的中文文案。
// 每个函数从 4～5 个候选里随机取一条；正文控制在 40 字以内，语气严格但不唠叨。
package com.dailyscore.app.reminders

/** 一条提醒文案：标题 + 正文。对应 iOS 里的 (title: String, body: String) 元组。 */
data class DsCopyText(val title: String, val body: String)

object DsCopy {
    /** 通知正文上限：iOS 按 40 字设计，超长时截断兜底。 */
    private const val MAX_BODY = 40

    // MARK: - 早上

    /** 08:00 催促确认今日计划。 */
    fun morningConfirm(): DsCopyText = text(
        listOf("早间确认", "先看一眼今天的计划", "计划还没锁定", "确认今日计划"),
        listOf(
            "花一分钟确认今天的安排，8:30 前锁定才能拿满 10 分。",
            "今天的计划还没确认，现在锁定还来得及，别拖到 9 点。",
            "先确认今天要做什么，删掉不做的，剩下的按时开始。",
            "早间确认只花一分钟，晚于 8:30 就只剩 6 分了。",
            "计划先锁定，今天按表走，晚上看分也踏实。",
        ),
    )

    // MARK: - 开始前后

    /** 开始前预告。 */
    fun preStart(item: String, minutes: Int): DsCopyText {
        val name = short(item)
        return text(
            listOf("即将开始", "提前准备一下", "还有 ${minutes} 分钟", "马上开始"),
            listOf(
                "「${name}」还有 ${minutes} 分钟开始，先把东西准备好。",
                "「${name}」${minutes} 分钟后开始，提前两分钟到位置。",
                "别等铃响才动，「${name}」还有 ${minutes} 分钟。",
                "「${name}」快开始了，手头的事先收个尾。",
            ),
        )
    }

    /** 开始时刻。 */
    fun start(item: String, place: String): DsCopyText {
        val name = short(item)
        return text(
            listOf("开始了", "到点", "现在开始", "该开始了"),
            listOf(
                "「${name}」开始了，在${place}的话先去签到。",
                "到点了，「${name}」开始，别迟到。",
                "「${name}」现在开始，先打卡再坐下。",
                "${place}的「${name}」开始了，动作快一点。",
            ),
        )
    }

    // MARK: - 催促

    /** 课程 / 自习时段还没签到，语气随次数加重。 */
    fun checkInNag(item: String, times: Int): DsCopyText {
        val name = short(item)
        val bodies = when (times) {
            1 -> listOf(
                "「${name}」还没签到，现在打还来得及。",
                "先给「${name}」打个卡，别坐下来就忘了。",
                "「${name}」的签到还没点，花五秒处理一下。",
                "「${name}」还没签到，点一下只要几秒，别拖到下课。",
            )
            2 -> listOf(
                "「${name}」还没签到，再过 5 分钟就算迟到，只拿一半分。",
                "「${name}」还没签，开始 15 分钟后签到这项只剩一半。",
                "最后 5 分钟准时签到窗口，「${name}」现在签还是满分。",
                "「${name}」的准时签到窗口只剩 5 分钟，现在签还是满分。",
            )
            else -> listOf(
                "「${name}」已算迟到，现在签只拿一半，结束前不签就是 0 分。",
                "「${name}」过了准时线，别连一半分也丢掉，马上签。",
                "「${name}」还没签到，结束前补签拿一半，再拖就白来了。",
                "「${name}」已经迟到，先补签保住一半，别等到结束变成 0。",
            )
        }
        return text(listOf("还没签到", "签到提醒", "最后一次提醒", "补个签到"), bodies)
    }

    /** 学习任务还没开始计时。 */
    fun focusNag(item: String, times: Int): DsCopyText {
        val name = short(item)
        val bodies = when (times) {
            1 -> listOf(
                "「${name}」还没开始计时，先按下开始再进入状态。",
                "「${name}」的计时没开，不然后面只能算一半完成度。",
                "打开计时器，「${name}」做多少算多少。",
                "「${name}」还没开始计时，先打开计时器再动手。",
            )
            2 -> listOf(
                "「${name}」还没计时，再不开这项只能拿一半分。",
                "「${name}」拖到现在还没按开始，先计时再说。",
                "计时没开就等于白做，「${name}」现在补上。",
                "「${name}」的计时一直没开，现在补上还来得及。",
            )
            else -> listOf(
                "「${name}」还没计时，这项基本等于放弃了，快开。",
                "「${name}」再不计时，今晚这分就没了。",
                "最后提醒一次，「${name}」马上开始计时。",
                "「${name}」还没有计时记录，再拖下去这项就归零了。",
            )
        }
        return text(listOf("还没计时", "计时提醒", "最后一次提醒", "打开计时器"), bodies)
    }

    /** 快到宽限截止。 */
    fun deadline(item: String, minutesLeft: Int): DsCopyText {
        val name = short(item)
        return text(
            listOf("快到截止", "还有 ${minutesLeft} 分钟", "别卡点", "快收尾"),
            listOf(
                "「${name}」还有 ${minutesLeft} 分钟到宽限，再拖就拿不到满分。",
                "「${name}」快到点了，${minutesLeft} 分钟内收尾。",
                "还有 ${minutesLeft} 分钟，「${name}」先完成再休息。",
                "「${name}」的宽限只剩 ${minutesLeft} 分钟，别磨。",
            ),
        )
    }

    /** 21:30 夜间提醒，列出还没完成的项目。 */
    fun nightWarning(pending: List<String>): DsCopyText {
        if (pending.isEmpty()) {
            return DsCopyText("今天收工", "今天的项目都完成了，早点休息。")
        }
        // iOS 里限 8 字、这里收紧到 6 字，保证正文不超过 40 字
        val names = pending.take(2).map { short(it, limit = 6) }
        val listed = names.joinToString("、")
        val extra = if (pending.size > 2) "等 ${pending.size} 项" else ""
        return text(
            listOf("今天还差一点", "睡前收个尾", "22 点前的提醒", "别忘了打勾"),
            listOf(
                "还有「${listed}」${extra}没完成。22 点后做只算 60%。",
                "「${listed}」${extra}还空着，趁现在补，过 22 点打六折。",
                "别留到明天：「${listed}」${extra}还没打勾。",
                "今天还剩「${listed}」${extra}，22 点后完成只给 60%。",
            ),
        )
    }

    // MARK: - 日报

    /** 23:00 日报：按等级换语气，带上连胜天数。 */
    fun dailyReport(score: Int, grade: String, streak: Int): DsCopyText {
        val streakText = if (streak > 1) "连胜 ${streak} 天。" else ""
        val bodies = when (grade) {
            "S" -> listOf(
                "${score} 分，S。今天的状态很稳，${streakText}明天保持。",
                "满分线上，${score} 分 S。${streakText}这份节奏别断。",
                "${score} 分，S 级。该做的都做了，${streakText}早点睡。",
                "${score} 分，S 级。今天没掉链子，${streakText}明天照这个节奏。",
            )
            "A" -> listOf(
                "${score} 分，A。差一点就 S，${streakText}明天补上。",
                "${score} 分，A 级。整体不错，${streakText}别松劲。",
                "${score} 分，A。今天完成得踏实，${streakText}继续。",
                "${score} 分，A 级。稳住了大部分，${streakText}明天冲 S。",
            )
            "B" -> listOf(
                "${score} 分，B。该做的做了一半多，明天把缺的补回来。",
                "${score} 分，B 级。${streakText}还有提升空间，先看哪项掉了。",
                "${score} 分，B。不算差，但离稳还差一截，${streakText}明天见。",
                "${score} 分，B。完成过半，${streakText}明天把掉的那几项捡回来。",
            )
            "C" -> listOf(
                "${score} 分，C。今天掉得有点多，${streakText}明天先把早间确认做上。",
                "${score} 分，C 级。计划完成度偏低，${streakText}先抓出勤和计时。",
                "${score} 分，C。${streakText}今天的问题在完成率，明天别重复。",
                "${score} 分，C 级。今天完成度不够，${streakText}明天先把出勤补上。",
            )
            else -> listOf(
                "${score} 分，D。今天基本没动，${streakText}明天从第一项开始。",
                "${score} 分，D 级。${streakText}这个分数得正视，明天先锁定计划。",
                "${score} 分，D。${streakText}今天过去了，明天别再这样。",
                "${score} 分，D。今天的计划基本没执行，${streakText}明天从第一件事开始。",
            )
        }
        return text(listOf("今日得分 ${score}", "今天收工", "日报", "今天结束了"), bodies)
    }

    // MARK: - 考试

    /** 早上顺带提醒考试倒计时。 */
    fun examCountdown(name: String, days: Int): DsCopyText {
        val exam = short(name, limit = 14)
        return text(
            listOf("考试倒计时", "离 ${exam} 还有 ${days} 天", "别断复习", "复习别停"),
            listOf(
                "距离「${exam}」还有 ${days} 天，今天先过一遍错题。",
                "「${exam}」还有 ${days} 天，别把复习都堆到最后一周。",
                "${days} 天后就是「${exam}」，今天抽 30 分钟碰一下。",
                "还有 ${days} 天考「${exam}」，按计划走比突击稳。",
            ),
        )
    }

    // MARK: - 工具

    private fun text(titleOptions: List<String>, bodyOptions: List<String>): DsCopyText =
        DsCopyText(pick(titleOptions), fit(pick(bodyOptions)))

    private fun pick(options: List<String>): String = options.random()

    private fun fit(text: String): String {
        val trimmed = text.trim()
        return if (trimmed.length <= MAX_BODY) trimmed else trimmed.take(MAX_BODY - 1) + "…"
    }

    /** 项目名太长时截断，保证正文不超过 40 字（与 iOS Copy.short 一致）。 */
    private fun short(text: String, limit: Int = 10): String {
        val trimmed = text.trim()
        if (trimmed.length <= limit) return trimmed
        return trimmed.take(limit - 1) + "…"
    }
}
