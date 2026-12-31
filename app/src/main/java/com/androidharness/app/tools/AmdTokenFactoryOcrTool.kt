package com.androidharness.app.tools

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * AMD Token Factory has no standalone /ocr route. OCR runs through its
 * OpenAI-compatible multimodal VLM endpoint at:
 *   https://developer.amd.com.cn/radeon/api/v1/chat/completions
 */
class AmdTokenFactoryOcrTool(
    private val client: OkHttpClient,
    private val apiKey: () -> String?,
    private val baseUrl: () -> String = { DEFAULT_BASE_URL },
) : Tool {
    override val name = "amd_ocr_extract"
    override val description =
        "Extract text, tables, or structured key-value data from an image using AMD Token Factory multimodal VLM OCR. " +
            "Pass image_url (https:// URL or data:image/<mime>;base64,...). Optional: model (DeepSeek-V4.1-Flash default, " +
            "GLM-5.3-Flash, MiMo-V2.6-Flash, Qwen4-35B-A3B), mode (plain_text | markdown_tables | json_kv), max_tokens."
    override val parametersSchema = Schema.obj(
        mapOf(
            "image_url" to Schema.string("Image URL or base64 data URI."),
            "model" to Schema.string("AMD vision model id (default DeepSeek-V4.1-Flash)."),
            "mode" to Schema.string("Output mode: plain_text, markdown_tables, or json_kv."),
            "max_tokens" to Schema.integer("Maximum tokens to emit (default 2048, max 8192)."),
        ),
        required = listOf("image_url"),
    )
    override val isReadOnly = true

    override suspend fun execute(args: JsonObject, ctx: ToolContext): ToolResult = withContext(Dispatchers.IO) {
        val key = apiKey()?.takeIf { it.isNotBlank() }
            ?: return@withContext ToolResult(
                false,
                "AMD Token Factory OCR key is missing. Set a key under Settings → AI Tools & OCR or add a built-in AMD Token Factory provider key (chat toggle can stay OFF).",
            )

        val healed = SelfHealingToolArgs.repairAmdOcr(args)
        if (!healed.ok) return@withContext ToolResult(false, healed.feedback)

        val safeBase = baseUrl().trim().trimEnd('/').let {
            when {
                it.endsWith("/ocr") -> it.removeSuffix("/ocr")
                it == "https://developer.amd.com.cn" -> DEFAULT_BASE_URL
                else -> it
            }
        }
        val imageUrl = healed.args["image_url"]!!.jsonPrimitive.content
        val model = healed.args["model"]!!.jsonPrimitive.content
        val mode = healed.args["mode"]?.jsonPrimitive?.contentOrNull ?: "plain_text"
        val maxTokens = (healed.args["max_tokens"]?.jsonPrimitive?.intOrNull ?: 2048).coerceIn(128, 8192)

        val prompt = when (mode) {
            "markdown_tables" -> "Extract all text and preserve tables cleanly as GitHub-Flavored Markdown."
            "json_kv" -> "Extract visible fields and values as strict JSON only."
            else -> "Extract all text from this image verbatim, preserving reading order."
        }

        val payload = buildJsonObject {
            put("model", model)
            put("max_tokens", maxTokens)
            putJsonArray("messages") {
                add(buildJsonObject {
                    put("role", "user")
                    putJsonArray("content") {
                        add(buildJsonObject { put("type", "text"); put("text", prompt) })
                        add(buildJsonObject {
                            put("type", "image_url")
                            putJsonObject("image_url") { put("url", imageUrl) }
                        })
                    }
                })
            }
        }

        val req = Request.Builder()
            .url("$safeBase/chat/completions")
            .header("Authorization", "Bearer $key")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                return@withContext ToolResult(
                    false,
                    "AMD OCR HTTP ${resp.code}: ${body.take(400)}. ${healed.feedback}",
                )
            }
            val text = Json { ignoreUnknownKeys = true }.parseToJsonElement(body)
                .jsonObject["choices"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("message")?.jsonObject?.get("content")
                ?.jsonPrimitive?.contentOrNull.orEmpty()
            val prefix = if (healed.fixes.isNotEmpty()) "[Tool feedback: ${healed.feedback}]\n\n" else ""
            ToolResult(true, prefix + text)
        }
    }

    companion object {
        const val DEFAULT_BASE_URL = "https://developer.amd.com.cn/radeon/api/v1"
    }
}
