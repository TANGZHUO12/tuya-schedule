package com.tuya.ai

import com.tuya.scheduler.Task
import com.tuya.scheduler.TaskType
import com.tuya.scheduler.Urgency
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.DayOfWeek
import java.time.LocalDateTime
import java.time.LocalTime

private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull ?: ""
private fun JsonObject.int(k: String, d: Int) = this[k]?.jsonPrimitive?.contentOrNull?.toIntOrNull() ?: d

/**
 * 解析官：早晨唠叨 → 任务草稿。
 * 无 Key 走内置模拟解析（规则+词表，够 demo）；有 Key 走真 AI（JSON 输出 + 校验 + clamp）。
 * 输出全部进"解析确认页"，确认前不落地 —— AI 理解不准的修正成本 = 点一下。
 */
class TaskParser(private val config: AiConfig, private val client: LlmClient?) {

    data class Parsed(val tasks: List<Task>, val viaAi: Boolean, val elapsedMs: Long = 0, val warn: String? = null)

    fun parse(
        raw: String, now: LocalDateTime,
        workStart: LocalTime = LocalTime.of(9, 0), workEnd: LocalTime = LocalTime.of(18, 0),
        nextId: () -> String,
    ): Parsed {
        return if (config.apiKey.isNotBlank() && client != null) parseByAi(raw, now, workStart, workEnd, nextId)
        else parseBySimulation(raw, now, nextId)
    }

    // ── 模拟模式：词表规则，覆盖演示场景 ──
    private val CN_NUM = mapOf(
        '零' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
        '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9,
    )
    private fun toInt(s: String): Int? {
        s.toIntOrNull()?.let { return it }
        return when {
            s.length == 1 -> CN_NUM[s[0]]
            s.length == 2 && s[0] == '十' -> 10 + (CN_NUM[s[1]] ?: return null)
            else -> null
        }
    }
    /** 从一句话里抓"9点半到10点半" / "下午两点到三点" */
    private fun parseRange(line: String): Pair<LocalTime, Int>? {
        val m = Regex(
            """(上午|下午|中午|晚上|早上)?\s*(\d{1,2}|[一二两三四五六七八九十]{1,3})\s*[点:：]\s*(半|\d{1,2})?\s*
               (?:到|至|-|~|—)\s*(上午|下午|中午|晚上|早上)?\s*(\d{1,2}|[一二两三四五六七八九十]{1,3})\s*[点:：]\s*(半|\d{1,2})?"""
                .trimIndent().replace("\n", "").replace(" ", ""),
        ).find(line) ?: return null
        val period = m.groupValues[1].ifBlank { m.groupValues[4] }
        var h1 = toInt(m.groupValues[2]) ?: return null
        var h2 = toInt(m.groupValues[5]) ?: return null
        fun mins(x: String) = when (x) { "半" -> 30; "", "整" -> 0; else -> toInt(x) ?: 0 }
        if (period.contains("下午") || period.contains("晚上")) { if (h1 < 12) h1 += 12; if (h2 < 12) h2 += 12 }
        if (period.contains("中午")) { if (h1 < 12) h1 = 12; if (h2 < 12) h2 = 12 }
        val startMin = h1 * 60 + mins(m.groupValues[3])
        var dur = (h2 * 60 + mins(m.groupValues[6])) - startMin
        if (dur <= 0) dur += 24 * 60
        return LocalTime.of(h1 % 24, mins(m.groupValues[3])) to dur
    }

    private fun parseBySimulation(raw: String, now: LocalDateTime, nextId: () -> String): Parsed {
        val lines = splitSegments(raw)
        val owners = listOf("张总", "老李", "王姐", "李姐", "老板", "领导", "同事", "客户", "经理")
        val tasks = lines.map { line ->
            val owner = owners.find { line.contains(it) } ?: ""
            val urgency = when {
                line.contains("急") || line.contains("加急") -> Urgency.RED
                line.contains("尽量") -> Urgency.YELLOW
                line.contains("不急") || line.contains("随便") -> Urgency.BLUE
                else -> Urgency.YELLOW
            }
            val type = when {
                line.contains("报告") || line.contains("写") || line.contains("整理") || line.contains("框架") -> TaskType.FOCUS
                line.contains("回") || line.contains("讲") || line.contains("发") || line.contains("电话") -> TaskType.COMM
                else -> TaskType.ERRAND
            }
            val duration = Regex("""(\d{1,3})\s*分钟""").find(line)?.groupValues?.get(1)?.toInt() ?: when (type) {
                TaskType.FOCUS -> 45
                TaskType.COMM -> 15
                TaskType.ERRAND -> 20
            }
            val deadline = when {
                line.contains("今天") -> now.toLocalDate()
                line.contains("明天") -> now.toLocalDate().plusDays(1)
                line.contains("周五") -> now.toLocalDate().with(DayOfWeek.FRIDAY)
                    .let { if (it.isBefore(now.toLocalDate())) it.plusWeeks(1) else it }
                else -> null
            }
            val title = line.replace(Regex("""^.*?让我|^.*?叫"""), "").take(18)
            val range = parseRange(line)
            Task(nextId(), title, owner = owner,
                durationMinutes = range?.second ?: duration, urgency = urgency,
                type = type, deadline = deadline,
                preferredStart = range?.first,
                note = "模拟解析（未配 Key）" + (range?.let { "｜指定 ${it.first}-…" } ?: ""))
        }
        return Parsed(tasks, viaAi = false)
    }

    /**
     * 一段话里可能吩咐好几件事，按这些边界拆成多条任务：
     *  1) 换行、分号、句号
     *  2) "另外 / 还有 / 然后 / 接着" 这类转折词
     *  3) 新的吩咐人出现处（"张总让我…，老李让我…"）
     */
    private fun splitSegments(raw: String): List<String> {
        val ownerPattern = "张总|老李|王姐|李姐|老板|领导|同事|客户|经理"
        return raw
            .replace(Regex("""[，,]?\s*(?:另外|还有|然后|接着|再有)[，,]?"""), "；")
            .split("\n", "；", ";", "。")
            .flatMap { seg -> seg.split(Regex("""[，,]\s*(?=(?:$ownerPattern))""")) }
            .map { it.trim().trim('，', ',', ' ', '、') }
            .filter { it.isNotBlank() }
    }

    // ── 真实 AI：schema 约束 + 失败降级 ──
    private fun parseByAi(
        raw: String, now: LocalDateTime, workStart: LocalTime, workEnd: LocalTime,
        nextId: () -> String,
    ): Parsed {
        val system = """
            你是排程应用的"解析官"。把用户的口语碎片解析成任务 JSON 数组。
            铁律：
            1. 只输出 JSON 数组，不要任何多余文字。
            2. 字段：title(不超过18字), owner(吩咐人，没有则空串), durationMinutes(整数,5-240),
               startTime(用户明确说了开始时刻才填，格式"HH:MM"，否则空串), endTime(明确说了结束时刻才填，否则空串),
               urgency("红"|"橙"|"黄"|"绿"|"蓝"，蓝=不急/弹性), type("专注"|"杂务"|"沟通"), deadlineNote(相对时间换算说明，没有则空串)
            3. 禁止发明任务，只能拆解用户原话；一次说多件事就拆成多个任务。
            4. 当前时间：${now}；用户上班时间：${workStart} 到 ${workEnd}。
            5. 钟点消歧（重要）：用户只说"两点"这类不带上下午的时刻，一律按上班时段理解为 ${if (workStart.hour < 12) "下午" else ""}，例如上班 9-18 时说"两点"就是 14:00，绝不是 02:00；只有 0 点到 6 点或用户明说凌晨/半夜时才理解为凌晨。
            6. 相对时间词（一会儿/下午/周五）必须在 deadlineNote 里写明换算依据。
        """.trimIndent()
        return try {
            val reply = client!!.chat(
                config.preciseBaseUrl, config.preciseModel, config.preciseThinking,
                system = system, user = raw, maxTokens = 1500,
            )
            val arr = Regex("""\[.*]""", RegexOption.DOT_MATCHES_ALL).find(reply.content)?.value
                ?: throw IllegalStateException("AI 未返回 JSON 数组")
            val items = Json.decodeFromString<JsonArray>(arr)
            val segments = splitSegments(raw)
            val tasks = items.mapIndexedNotNull { idx, el ->
                val o = el as? JsonObject ?: return@mapIndexedNotNull null
                Task(
                    nextId(),
                    title = o.str("title").ifBlank { "未命名任务" },
                    owner = o.str("owner"),
                    durationMinutes = run {
                        val st = o.str("startTime"); val et = o.str("endTime")
                        val parsed = runCatching {
                            if (st.matches(Regex("""\d{1,2}:\d{1,2}""")) && et.matches(Regex("""\d{1,2}:\d{1,2}"""))) {
                                val a = st.split(":"); val b = et.split(":")
                                val mins = (b[0].toInt() * 60 + b[1].toInt()) - (a[0].toInt() * 60 + a[1].toInt())
                                if (mins > 0) mins else null
                            } else null
                        }.getOrNull()
                        parsed ?: o.int("durationMinutes", 30)
                    }.coerceIn(5, 240),
                    urgency = Urgency.entries.find { it.label == o.str("urgency") } ?: Urgency.YELLOW,
                    type = TaskType.entries.find { it.label == o.str("type") } ?: TaskType.ERRAND,
                    preferredStart = o.str("startTime")
                        .takeIf { it.matches(Regex("""\d{1,2}:\d{1,2}""")) }
                        ?.split(":")
                        ?.let { runCatching { LocalTime.of(it[0].toInt(), it[1].toInt()) }.getOrNull() },
                    note = "AI解析 ${reply.elapsedMs}ms ｜ ${o.str("deadlineNote")}",
                ).let { t ->
                    // 兜底：AI 没给开始时刻时，用本地规则从原始那句话里抓时间段
                    if (t.preferredStart != null) t else {
                        val r = segments.getOrNull(idx)?.let { parseRange(it) }
                        if (r == null) t else t.copy(preferredStart = r.first, durationMinutes = r.second.coerceIn(5, 240))
                    }
                }
            }
            Parsed(tasks, viaAi = true, elapsedMs = reply.elapsedMs)
        } catch (e: Exception) {
            // 降级：解析失败不影响可用性 —— 回退模拟解析并提示
            val sim = parseBySimulation(raw, now, nextId)
            sim.copy(warn = "AI 解析失败（${e.message?.take(120)}），已降级为模拟解析", viaAi = false)
        }
    }
}
