package com.tuya.ai

/**
 * AI 配置：模型分槽 + 思考档位。
 * 预置 DeepSeek 官方接口（实测：模型 id 为 deepseek-flash，对应 DeepSeek-V4.1-Flash）。
 *
 * 思考档位实测结论（2026-11-30）：
 *  - 不传该参数 → 服务端默认 high，先吐一大段 reasoning_content，正文可能被 max_tokens 截断为空；
 *  - reasoning_effort = "none" → 直接给正文，同样任务 0.5 秒返回。
 *  因此"关"档位必须显式发送 none，而不是省略字段。
 */
data class AiConfig(
    // ── 极速槽：说明框翻译、日常指令 ──
    val fastBaseUrl: String = DeepSeek.BASE_URL,
    val fastModel: String = DeepSeek.DEFAULT_FAST_MODEL,
    val fastThinking: ThinkingMode = ThinkingMode.LOW,

    // ── 精准槽：早晨唠叨解析（一天一次，允许稍慢） ──
    val preciseBaseUrl: String = DeepSeek.BASE_URL,
    val preciseModel: String = DeepSeek.DEFAULT_FAST_MODEL,
    val preciseThinking: ThinkingMode = ThinkingMode.LOW,

    val apiKey: String = "",
    val autoApply: Boolean = true,
) {
    object DeepSeek {
        const val BASE_URL = "https://api.deepseek.com"
        const val CHAT_PATH = "/chat/completions"
        const val DEFAULT_FAST_MODEL = "deepseek-flash"   // DeepSeek-V4.1-Flash
        const val DEFAULT_PRO_MODEL = "deepseek-v4-pro"
        const val CONSOLE = "https://platform.deepseek.com/api_keys"
    }

    /**
     * 思考档位：服务端支持 low / high / max，none 表示完全关闭。
     * 推荐 low —— 比关闭更准（尤其涉及相对时间、多任务拆分的判断），延迟只多一点。
     * 注意：部分厂商/模型不接受该参数，LlmClient 会自动去掉参数重试一次。
     */
    enum class ThinkingMode(val label: String, val param: String) {
        OFF("关（最快，准确率略低）", "none"),
        LOW("低 low（推荐，更准）", "low"),
        MEDIUM("中 high（慢）", "high"),
        HIGH("高 max（最慢）", "max");

        companion object {
            fun parse(s: String): ThinkingMode? = when (s.trim()) {
                "关", "off", "none", "0" -> OFF
                "low", "低" -> LOW
                "high", "中", "medium" -> MEDIUM
                "max", "高" -> HIGH
                else -> null
            }
        }
    }

    fun summary(): String = """
        ── 模型设置 ──
        极速槽：$fastModel @ $fastBaseUrl ｜ 思考：${fastThinking.label}
        精准槽：$preciseModel @ $preciseBaseUrl ｜ 思考：${preciseThinking.label}
        API Key：${if (apiKey.isBlank()) "未配置（走内置模拟解析）" else "已配置（${apiKey.take(8)}…）"}
        分级自动应用：${if (autoApply) "开（低风险直接生效+撤销条兜底）" else "关（每次弹 diff 确认）"}
        提示：思考档位默认 high，会先输出一大段推理，日常排程请保持"关"。
        Key 申请：${DeepSeek.CONSOLE}
    """.trimIndent()
}
