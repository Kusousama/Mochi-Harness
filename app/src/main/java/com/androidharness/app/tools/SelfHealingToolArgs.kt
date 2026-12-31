package com.androidharness.app.tools

import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

/** Result of repairing a model's tool arguments before the request leaves the app. */
data class HealedToolArgs(
    val ok: Boolean,
    val args: JsonObject,
    val fixes: List<String> = emptyList(),
    val feedback: String = "",
)

/**
 * Self-healing argument validator for utility tools (AMD Token Factory OCR,
 * NVIDIA NIM/Riva). A model that sends `url` instead of `image_url` or an
 * unknown output mode is repaired before the call goes out, and the fixes are
 * reported back so the next call uses the right shape.
 */
object SelfHealingToolArgs {
    private val AMD_MODELS = setOf("DeepSeek-V4.1-Flash", "GLM-5.3-Flash", "MiMo-V2.6-Flash", "Qwen4-35B-A3B")
    private val AMD_MODES = setOf("plain_text", "markdown_tables", "json_kv")
    private const val AMD_DEFAULT_MODEL = "DeepSeek-V4.1-Flash"

    fun repairAmdOcr(raw: JsonObject): HealedToolArgs {
        val fixes = mutableListOf<String>()
        val out = raw.toMutableMap()

        val source = (raw["image_url"] ?: raw["url"] ?: raw["image"] ?: raw["image_base64"] ?: raw["data_url"])
            ?.let { it as? JsonPrimitive }?.contentOrNull?.trim().orEmpty()
        val imageUrl = when {
            source.isEmpty() -> null
            source.startsWith("http://") || source.startsWith("https://") || source.startsWith("data:image/") -> source
            raw.containsKey("image_base64") || raw.containsKey("image") || raw.containsKey("data_url") ->
                "data:image/png;base64,$source"
            else -> null
        }
        if (imageUrl == null) {
            return HealedToolArgs(
                ok = false,
                args = raw,
                fixes = fixes,
                feedback = "amd_ocr_extract needs image_url: an https:// image URL or a data:image/<mime>;base64,... URI.",
            )
        }
        if ((raw["image_url"] as? JsonPrimitive)?.contentOrNull != imageUrl) {
            fixes += "normalized the image source into image_url"
        }
        out["image_url"] = JsonPrimitive(imageUrl)
        for (alias in listOf("url", "image", "image_base64", "data_url")) out.remove(alias)

        val model = (raw["model"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        when {
            model.isEmpty() -> {
                out["model"] = JsonPrimitive(AMD_DEFAULT_MODEL)
                fixes += "defaulted model to $AMD_DEFAULT_MODEL"
            }
            model !in AMD_MODELS -> {
                out["model"] = JsonPrimitive(model)
                fixes += "kept custom model \"$model\" (known: ${AMD_MODELS.joinToString(", ")})"
            }
        }

        val mode = (raw["mode"] as? JsonPrimitive)?.contentOrNull?.trim()?.lowercase().orEmpty()
        when {
            mode.isEmpty() -> out["mode"] = JsonPrimitive("plain_text")
            mode !in AMD_MODES -> {
                out["mode"] = JsonPrimitive("plain_text")
                fixes += "unknown mode \"$mode\" replaced with plain_text"
            }
            else -> out["mode"] = JsonPrimitive(mode)
        }

        val tokens = (raw["max_tokens"] as? JsonPrimitive)?.contentOrNull?.trim()?.toIntOrNull()
        if (raw.containsKey("max_tokens") && tokens == null) {
            out["max_tokens"] = JsonPrimitive(2048)
            fixes += "non-numeric max_tokens replaced with 2048"
        } else if (tokens != null) {
            val clamped = tokens.coerceIn(128, 8192)
            if (clamped != tokens) fixes += "clamped max_tokens from $tokens to $clamped"
            out["max_tokens"] = JsonPrimitive(clamped)
        }

        return HealedToolArgs(
            ok = true,
            args = JsonObject(out),
            fixes = fixes,
            feedback = if (fixes.isEmpty()) "Arguments look valid." else fixes.joinToString("; "),
        )
    }
}
