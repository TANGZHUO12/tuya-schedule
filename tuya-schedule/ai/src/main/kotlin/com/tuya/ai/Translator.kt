package com.tuya.ai

import com.tuya.scheduler.EditCommand
import com.tuya.scheduler.TaskStore
import com.tuya.scheduler.Urgency
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.time.LocalDateTime
import java.time.LocalTime

private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull ?: ""
private fun JsonObject.dbl(k: String, d: Double) = this[k]?.jsonPrimitive?.contentOrNull?.toDoubleOrNull() ?: d

/**
 * 翻译官：说明框里的人话 → 指令 diff（AI 只翻译不执行，执行权在 EditExecutor）。
 * 第一层：本地快路径（秒回）；第二层：AI（极速槽、思考默认关闭）。
 */
class CommandTranslator(private val config: AiConfig, private val client: LlmClient?) {

    data class Translation(
        val commands: List<EditCommand>,
        val viaFastPath: Boolean,     // true = 本地规则 0 秒
        val elapsedMs: Long = 0,
        val warn: String? = null,
    )

    fun translate(
        input: String, taskId: String, store: TaskStore, now: LocalDateTime,
        workStart: LocalTime = LocalTime.of(9, 0), workEnd: LocalTime = LocalTime.of(18, 0),
        currentStart: LocalTime? = null,
    ): Translation {
        // 说明框一律走 AI：自然语言里的"加长20分钟""往后推一点"这类语义，
        // 规则匹配容易理解错，交给模型判断。快路径只在没配 Key / AI 失败时兜底。
        if (config.apiKey.isNotBlank() && client != null) {
            return translateByAi(input, taskId, store, now, workStart, workEnd, currentStart)
        }
        FastPath.parse(input, taskId, now, workEnd)?.let {
            return Translation(it, viaFastPath = true, warn = "未配置 API Key，已用本地规则兜底")
        }
        return Translation(emptyList(), viaFastPath = false,
            warn = "未配置 API Key，本地规则也没听懂。示例：「改成20分钟」「调到下午3点」「明天再说」「加急」「不做了」")
    }

    private fun translateByAi(
        input: String, taskId: String, store: TaskStore, now: LocalDateTime,
        workStart: LocalTime, workEnd: LocalTime, currentStart: LocalTime?,
    ): Translation {
        val system = """
            你是排程应用的"翻译官"。把用户对单个任务的一句话要求，翻译成修改指令 JSON 数组。
            铁律：
            1. 只输出 JSON 数组；每条指令：{"action":"move|resize|recolor|drop|defer|annotate", ...参数, "reason":"一句话理由", "confidence":0到1的小数}
            2. move 参数 newStart："HH:MM"；resize 参数 minutes：整数；recolor 参数 urgency："红|橙|黄|绿|蓝"；defer 参数 noDate：true/false；annotate 参数 text
            3. 当前时间 $now；用户上班时间 $workStart 到 $workEnd。相对时间必须换算成绝对时刻并在 reason 里注明。
            4. 钟点消歧：只说"两点"这类不带上下午的，按上班时段理解（9-18 上班时"两点"=14:00，不是 02:00）。
            5. 时间段要拆成两条指令："下午两点到2:20" → move 到 14:00 + resize 20 分钟。
            6. 增减时长要按当前时长计算（用户会给出"当前时长"）：
               "加长/延长 20 分钟" → resize 为 当前时长+20；"缩短 20 分钟" → 当前时长-20；
               "拉长到两小时" → resize 120。不要把它理解成"改成 20 分钟"。
            4. 只允许操作目标这一个任务，禁止发明或顺手改别的任务。
        """.trimIndent()
        return try {
            val t = store.task(taskId)
            val userMsg = buildString {
                appendLine("任务：${t?.title ?: ""}")
                appendLine("当前时长：${t?.durationMinutes ?: 0} 分钟")
                if (currentStart != null) appendLine("当前开始时刻：$currentStart")
                appendLine("当前紧急度：${t?.urgency?.label ?: ""}")
                appendLine("用户要求：$input")
            }
            val reply = LlmClient(config).chat(
                config.fastBaseUrl, config.fastModel, config.fastThinking,
                system = system, user = userMsg, maxTokens = 400,
            )
            val arr = Regex("""\[.*]""", RegexOption.DOT_MATCHES_ALL).find(reply.content)?.value
                ?: throw IllegalStateException("无 JSON")
            val cmds = mutableListOf<EditCommand>()
            for (el in Json.decodeFromString<JsonArray>(arr)) {
                val o = el as? JsonObject ?: continue
                val reason = o.str("reason"); val conf = o.dbl("confidence", 0.85)
                when (o.str("action")) {
                    "move" -> {
                        val t = o.str("newStart").split(":")
                        val st = LocalDateTime.of(now.toLocalDate(), LocalTime.of(t[0].trim().toInt(), t.getOrElse(1) { "0" }.trim().toInt()))
                        cmds += EditCommand.Move(taskId, st, reason, conf,
                            toOvertime = st.toLocalTime().isAfter(workEnd))
                    }
                    "resize" -> cmds += EditCommand.Resize(taskId, o.str("minutes").toIntOrNull() ?: 30, reason, conf)
                    "recolor" -> cmds += EditCommand.Recolor(taskId,
                        Urgency.entries.find { it.label == o.str("urgency") } ?: Urgency.YELLOW, reason, conf)
                    "drop" -> cmds += EditCommand.Drop(taskId, reason, conf)
                    "defer" -> cmds += EditCommand.Defer(taskId, noDate = o.str("noDate").contains("true"), reason, conf)
                    "annotate" -> cmds += EditCommand.Annotate(taskId, o.str("text"), reason, conf)
                }
            }
            Translation(cmds, viaFastPath = false, elapsedMs = reply.elapsedMs)
        } catch (e: Exception) {
            Translation(emptyList(), viaFastPath = false, warn = "AI 翻译失败（${e.message?.take(120)}），可改用手动编辑")
        }
    }
}
