package com.androidharness.app.data.cache

import kotlinx.serialization.json.*
import java.security.MessageDigest

/**
 * Request-level prompt cache optimizer applied before sending requests to
 * Anthropic, OpenAI-compatible, DeepSeek, or Gemini providers.
 *
 * 1. Canonical JSON key + alphabetical tool sorting eliminates silent order misses.
 * 2. Places up to 4 ephemeral cache_control breakpoints (optional ttl = "1h").
 * 3. Adds OpenAI prompt_cache_retention = "24h" + sticky per-session prompt_cache_key.
 * 4. Emits volatile context blocks (env, memory, todo) only when SHA-256 hash changes.
 */
data class CacheOptimizationOptions(
    val canonicalSorting: Boolean = true,
    val extendedTtl: Boolean = true,
    val appendOnlyDeltas: Boolean = true,
    val graphifyOnDemand: Boolean = true,
)

class RequestCacheOptimizer(
    private val options: CacheOptimizationOptions = CacheOptimizationOptions(),
) {
    private val lastBlockHashes = mutableMapOf<String, String>()

    fun canonicalizeJson(element: JsonElement): JsonElement = when (element) {
        is JsonObject -> buildJsonObject {
            element.keys.sorted().forEach { key ->
                put(key, canonicalizeJson(element.getValue(key)))
            }
        }
        is JsonArray -> buildJsonArray {
            element.forEach { add(canonicalizeJson(it)) }
        }
        else -> element
    }

    fun sortToolSchemas(tools: List<JsonObject>): List<JsonObject> {
        if (!options.canonicalSorting) return tools
        return tools
            .sortedBy { it["name"]?.jsonPrimitive?.contentOrNull ?: it["function"]?.jsonObject?.get("name")?.jsonPrimitive?.contentOrNull.orEmpty() }
            .map { canonicalizeJson(it).jsonObject }
    }

    /** Returns null when unchanged and appendOnlyDeltas is enabled so no redundant tokens are sent. */
    fun emitDeltaIfChanged(slot: String, content: String): String? {
        if (!options.appendOnlyDeltas) return content
        val trimmed = content.trim()
        if (trimmed.isEmpty()) return null
        val hash = sha256(trimmed)
        if (lastBlockHashes[slot] == hash) return null
        lastBlockHashes[slot] = hash
        return trimmed
    }

    fun resetSessionDeltas() {
        lastBlockHashes.clear()
    }

    fun anthropicCacheControl(): JsonObject = buildJsonObject {
        put("type", "ephemeral")
        if (options.extendedTtl) put("ttl", "1h")
    }

    fun applyOpenAiCacheFields(body: MutableMap<String, JsonElement>, sessionId: String, lane: String) {
        body["prompt_cache_key"] = JsonPrimitive("ah:${sessionId.take(24)}:$lane")
        if (options.extendedTtl) {
            body["prompt_cache_retention"] = JsonPrimitive("24h")
        }
    }

    private fun sha256(value: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }
}
