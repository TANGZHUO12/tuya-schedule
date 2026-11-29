package com.tuya.ai

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * OpenAI 兼容 LLM 客户端（OkHttp）。
 * 思考档位映射：OFF 不发送思考字段（flash 级默认非思考）；low/medium/high → reasoning_effort。
 * 若厂商字段名变化，只改 [chat] 里的思考参数一处。
 */
class LlmClient(private val config: AiConfig) {

    private val json = Json { ignoreUnknownKeys = true }
    private val client = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    data class Reply(val content: String, val elapsedMs: Long)

    fun chat(
        baseUrl: String, model: String, thinking: AiConfig.ThinkingMode,
        system: String, user: String, maxTokens: Int = 800,
    ): Reply {
        return try {
            call(baseUrl, model, thinking, system, user, maxTokens, includeEffort = true)
        } catch (e: Exception) {
            val msg = e.message.orEmpty()
            val rejected = msg.contains("HTTP 400") || msg.contains("HTTP 422") || msg.contains("HTTP 404")
            when {
                // 选了档位但该模型不接受这个字段 → 去掉参数重试，模型用自身默认档
                rejected && thinking != AiConfig.ThinkingMode.OFF ->
                    call(baseUrl, model, thinking, system, user, maxTokens, includeEffort = false)
                // 用户要求"关"，不能偷偷变成开：直接如实报错
                rejected && thinking == AiConfig.ThinkingMode.OFF ->
                    throw IllegalStateException(
                        "该模型不支持关闭思考（reasoning_effort=none 被拒）；请在设置里改成 low 档。原始错误：${msg.take(120)}"
                    )
                else -> throw e
            }
        }
    }

    private fun call(
        baseUrl: String, model: String, thinking: AiConfig.ThinkingMode,
        system: String, user: String, maxTokens: Int, includeEffort: Boolean,
    ): Reply {
        val body = buildJsonObject {
            put("model", model)
            put("temperature", 0.2)              // 结构化输出要稳
            put("max_tokens", maxTokens)
            put("messages", buildJsonArray {
                add(buildJsonObject { put("role", "system"); put("content", system) })
                add(buildJsonObject { put("role", "user"); put("content", user) })
            })
            // 思考档位：推荐 low（更准）；none 表示显式关闭（省略会走服务端默认 high）
            if (includeEffort) put("reasoning_effort", thinking.param)
        }

        val request = Request.Builder()
            .url(baseUrl.trimEnd('/') + AiConfig.DeepSeek.CHAT_PATH)
            .header("Authorization", "Bearer ${config.apiKey}")
            .header("Content-Type", "application/json")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()

        val t0 = System.currentTimeMillis()
        client.newCall(request).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw IllegalStateException("HTTP ${resp.code}: ${text.take(200)}")
            val content = json.parseToJsonElement(text).jsonObject
                .jsonArray("choices")  // 见下方扩展
                .let { it.first().jsonObject.getValue("message").jsonObject.getValue("content").jsonPrimitive.content }
            return Reply(content, System.currentTimeMillis() - t0)
        }
    }

    private fun kotlinx.serialization.json.JsonElement.jsonArray(name: String) =
        (this as kotlinx.serialization.json.JsonObject)[name]!!.jsonArray

    companion object {
        /** 连通性测试：REPL / 设置页的「测试连接」。 */
        fun ping(config: AiConfig): String = try {
            val r = LlmClient(config).chat(
                config.fastBaseUrl, config.fastModel, config.fastThinking,
                system = "你是连通性测试员，只回复四个字：测试通过",
                user = "ping", maxTokens = 16,
            )
            "连通 OK（${r.elapsedMs} ms）：${r.content.trim()}"
        } catch (e: Exception) {
            "连通失败：${e.message?.take(300)}"
        }
    }
}
