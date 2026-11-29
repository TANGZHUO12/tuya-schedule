package com.tuya.ai

import com.tuya.scheduler.EditCommand
import com.tuya.scheduler.Urgency
import java.time.LocalDateTime
import java.time.LocalTime

/**
 * 本地快路径：高频短指令的规则解析，0 网络 0 AI，秒回。
 * 「改成20分钟」「下午两点到2:20」「拉长到两小时」「调到下午四点」「明天再说」「不做了」……
 * 匹配不到才降级走 AI 翻译官 —— 速度优先的第一层。
 *
 * 顺序很重要：先"时间区间"（含起止），再"时长"，再"单个时刻"，最后才是顺延/弹性。
 */
object FastPath {

    private val CN_DIGIT = mapOf(
        '零' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
        '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9,
    )

    private const val CN = "[0-9]{1,2}|[一二两三四五六七八九十]{1,3}"
    private const val PERIOD = "(?:上午|下午|中午|晚上|早上|凌晨)"

    /** 中文数字 → Int（支持 一~九十九，以及阿拉伯数字） */
    private fun num(s: String): Int? {
        s.toIntOrNull()?.let { return it }
        if (s.isEmpty()) return null
        return when {
            s.length == 1 -> CN_DIGIT[s[0]]
            s.length == 2 && s[0] == '十' -> 10 + (CN_DIGIT[s[1]] ?: return null)
            s.length == 2 && s[1] == '十' -> (CN_DIGIT[s[0]] ?: return null) * 10
            s.length == 3 && s[1] == '十' ->
                (CN_DIGIT[s[0]] ?: return null) * 10 + (CN_DIGIT[s[2]] ?: return null)
            else -> null
        }
    }

    private fun hour24(period: String, h: Int): Int = when (period) {
        "下午", "晚上" -> if (h < 12) h + 12 else h
        "中午" -> if (h < 12) 12 else h
        else -> h
    }

    private fun minute(m: String): Int = when (m) {
        "", "分", "整" -> 0
        "半" -> 30
        else -> num(m) ?: 0
    }

    /** 返回 null = 快路径不认识这句话，交给 AI。 */
    fun parse(input: String, taskId: String, now: LocalDateTime, workEnd: LocalTime): List<EditCommand>? {
        val s = input.trim()

        // 1) 不做了 / 删了 / 取消
        if (s.contains("不做了") || s.contains("删了") || s.contains("取消")) {
            return listOf(EditCommand.Drop(taskId, reason = "用户说：$s", confidence = 0.9))
        }

        // 2) 时间段：两点到2:20 / 下午两点到下午三点（→ 改开始时间 + 改时长）
        Regex(
            """$PERIOD?\s*($CN)\s*[点:：时]\s*(半|[0-9]{1,2}|[一二三四五六七八九十]{1,2})?\s*
               (?:到|至|-|~|—|——)\s*$PERIOD?\s*($CN)\s*[点:：时]\s*(半|[0-9]{1,2}|[一二三四五六七八九十]{1,2})?"""
                .trimIndent().replace("\n", "").replace(" ", ""),
        ).find(s)?.let { m ->
            val p1 = Regex("""(上午|下午|中午|晚上|早上|凌晨)""").findAll(s).map { it.value }.toList()
            val h1 = hour24(p1.getOrElse(0) { "" }, num(m.groupValues[1]) ?: return@let)
            val mi1 = minute(m.groupValues[2])
            val h2 = hour24(p1.getOrElse(1) { p1.getOrElse(0) { "" } }, num(m.groupValues[3]) ?: return@let)
            val mi2 = minute(m.groupValues[4])
            val startMin = h1 * 60 + mi1
            var duration = h2 * 60 + mi2 - startMin
            if (duration <= 0) duration += 24 * 60
            val start = LocalDateTime.of(now.toLocalDate(), LocalTime.of(h1 % 24, mi1))
            return listOf(
                EditCommand.Move(
                    taskId, start,
                    reason = "用户指定 ${"%02d:%02d".format(h1, mi1)} 开始",
                    confidence = 0.95, toOvertime = start.toLocalTime().isAfter(workEnd),
                ),
                EditCommand.Resize(taskId, duration, reason = "用户指定 ${duration} 分钟", confidence = 0.95),
            )
        }

        // 3) 时长：改成/拉长到 X 小时
        Regex("""(?:改成|改|拉长到?|延长到?|缩到|压到|做成|设为)?\s*($CN)\s*个?小时""").find(s)?.let { m ->
            val h = num(m.groupValues[1]) ?: return@let
            if (h in 1..8) {
                return listOf(EditCommand.Resize(taskId, h * 60, reason = "用户指定 ${h} 小时", confidence = 0.95))
            }
        }
        // 4) 时长：改成 N 分钟
        Regex("""(?:改成|改|缩到|延长到|压到|花|用)\s*($CN)\s*分钟""").find(s)?.let { m ->
            num(m.groupValues[1])?.let {
                return listOf(EditCommand.Resize(taskId, it, reason = "用户指定时长", confidence = 0.98))
            }
        }
        Regex("""([0-9]{1,3})\s*分钟""").find(s)?.let {
            return listOf(EditCommand.Resize(taskId, it.groupValues[1].toInt(), reason = "用户指定时长", confidence = 0.9))
        }

        // 5) 单个时刻：改到早上10点半 / 调到下午四点
        Regex("""$PERIOD?\s*($CN)\s*[点:：时]\s*(半|[0-9]{1,2}|[一二三四五六七八九十]{1,2})?\s*分?""")
            .findAll(s)
            .lastOrNull { it.groupValues[1].isNotBlank() && (s.contains("点") || s.contains(":") || s.contains("：")) }
            ?.let { m ->
                val hasIntent = listOf("调", "挪", "改", "放", "移", "排", "定", "到").any { s.contains(it) }
                val period = Regex("""(上午|下午|中午|晚上|早上|凌晨)""").find(s)?.value ?: ""
                val h0 = num(m.groupValues[1]) ?: return@let
                if (hasIntent && h0 in 0..23) {
                    val h = hour24(period, h0)
                    val mi = minute(m.groupValues[2])
                    val start = LocalDateTime.of(now.toLocalDate(), LocalTime.of(h.coerceIn(0, 23), mi.coerceIn(0, 59)))
                    return listOf(
                        EditCommand.Move(
                            taskId, start,
                            reason = "用户指定开始时间 %02d:%02d（结束 = 开始 + 时长）".format(h, mi),
                            confidence = 0.95, toOvertime = start.toLocalTime().isAfter(workEnd),
                        )
                    )
                }
            }

        // 6) 顺延
        if (s.contains("明天") && (s.contains("再说") || s.contains("做") || s.trim() == "明天")) {
            return listOf(EditCommand.Defer(taskId, noDate = false, reason = "顺延到明天（草稿池）", confidence = 0.95))
        }
        if (s.contains("以后再说") || s.contains("以后再做") || s.contains("不急") ||
            s.contains("什么时候做都行") || s.trim() == "以后"
        ) {
            return listOf(EditCommand.Recolor(taskId, Urgency.BLUE, reason = "不急 → 转蓝色弹性任务", confidence = 0.9))
        }

        // 7) 紧急程度（按五色属性判断）
        val urgentRed = listOf("加急", "最优先", "很急", "特别急", "非常急", "马上", "立刻", "十万火急")
        val urgentOrange = listOf("比较急", "有点急", "赶", "尽快", "抓紧")
        val urgentGreen = listOf("不太急", "有空再说", "不着急", "慢慢来")
        if (urgentRed.any { s.contains(it) }) {
            return listOf(EditCommand.Recolor(taskId, Urgency.RED, reason = "用户说很急 → 红色（抢占高能时段）", confidence = 0.95))
        }
        if (urgentOrange.any { s.contains(it) }) {
            return listOf(EditCommand.Recolor(taskId, Urgency.ORANGE, reason = "用户说比较急 → 橙色（今天必须完成）", confidence = 0.9))
        }
        if (urgentGreen.any { s.contains(it) }) {
            return listOf(EditCommand.Recolor(taskId, Urgency.GREEN, reason = "用户说不急 → 绿色（填缝的活儿）", confidence = 0.9))
        }

        // 8) 下午（无具体钟点）
        if (s.contains("下午")) {
            return listOf(
                EditCommand.Move(
                    taskId, LocalDateTime.of(now.toLocalDate(), LocalTime.of(14, 30)),
                    reason = "\"下午\"锚定为 14:30（现在 ${now.toLocalTime()}）", confidence = 0.85,
                )
            )
        }
        return null
    }
}
